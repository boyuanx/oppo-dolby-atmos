package local.audio.atmosprobe;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

final class ClearPlayback {
    private final List<byte[]> pcm = new ArrayList<>();
    private long writtenFrames;
    private long startHeadFrames;
    private long finalHeadFrames;
    private long targetFrames;
    private long elapsedMs;
    private int sampleRate;
    private int channels;
    private int encoding;
    private String status = "not_run";

    void add(ByteBuffer buffer) {
        byte[] chunk = new byte[buffer.remaining()];
        buffer.get(chunk);
        pcm.add(chunk);
    }

    void play(JSONObject format, long pcmBytes) throws IOException {
        long started = SystemClock.elapsedRealtime();
        status = "error";
        AudioTrack track = null;
        try {
            sampleRate = format.optInt("sample_rate_hz");
            channels = format.optInt("channels");
            encoding = format.optInt("pcm_encoding", AudioFormat.ENCODING_PCM_16BIT);
            int channelMask = channelMask(channels);
            int frameBytes = sampleWidth(encoding) * channels;
            if (pcmBytes % frameBytes != 0) throw new IOException("Partial playback PCM frame");
            targetFrames = pcmBytes / frameBytes;
            int minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding);
            if (minBuffer <= 0) throw new IOException("AudioTrack rejected the decoded PCM format: " + minBuffer);
            AudioFormat output = new AudioFormat.Builder().setSampleRate(sampleRate).setEncoding(encoding)
                    .setChannelMask(channelMask).build();
            AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            track = new AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(output)
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(minBuffer).build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED || track.setVolume(0f) != AudioTrack.SUCCESS) {
                throw new IOException("Could not initialize a muted AudioTrack");
            }
            startHeadFrames = playbackHead(track);
            finalHeadFrames = startHeadFrames;
            long deadline = SystemClock.elapsedRealtime() + (1000L * targetFrames / sampleRate) + 15000;
            track.play();
            long writtenBytes = 0;
            for (byte[] chunk : pcm) {
                ByteBuffer buffer = ByteBuffer.wrap(chunk);
                while (buffer.hasRemaining()) {
                    checkDeadline(deadline);
                    int written = track.write(buffer, buffer.remaining(), AudioTrack.WRITE_NON_BLOCKING);
                    if (written < 0) throw new IOException("AudioTrack.write failed: " + written);
                    writtenBytes += written;
                    writtenFrames = writtenBytes / frameBytes;
                    if (written == 0) SystemClock.sleep(10);
                }
            }
            while (finalHeadFrames - startHeadFrames < targetFrames) {
                finalHeadFrames = playbackHead(track);
                if (finalHeadFrames - startHeadFrames < targetFrames) {
                    checkDeadline(deadline);
                    SystemClock.sleep(10);
                }
            }
            if (writtenFrames != targetFrames) throw new IOException("AudioTrack write count differs from PCM frames");
            status = "success";
        } finally {
            elapsedMs = SystemClock.elapsedRealtime() - started;
            pcm.clear();
            if (track != null) track.release();
        }
    }

    void report(JSONObject result) {
        Probe.put(result, "status", status);
        Probe.put(result, "sample_rate_hz", sampleRate);
        Probe.put(result, "channels", channels);
        Probe.put(result, "pcm_encoding", encoding);
        Probe.put(result, "target_frames", targetFrames);
        Probe.put(result, "written_frames", writtenFrames);
        Probe.put(result, "start_head_frames", startHeadFrames);
        Probe.put(result, "final_head_frames", finalHeadFrames);
        Probe.put(result, "elapsed_ms", elapsedMs);
    }

    private static long playbackHead(AudioTrack track) {
        return Integer.toUnsignedLong(track.getPlaybackHeadPosition());
    }

    private static void checkDeadline(long deadline) throws IOException {
        if (SystemClock.elapsedRealtime() >= deadline) {
            throw new IOException("Timed out waiting for AudioTrack playback");
        }
    }

    private static int sampleWidth(int encoding) throws IOException {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT: return 1;
            case AudioFormat.ENCODING_PCM_16BIT: return 2;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: return 3;
            case AudioFormat.ENCODING_PCM_32BIT:
            case AudioFormat.ENCODING_PCM_FLOAT: return 4;
            default: throw new IOException("Unsupported PCM playback encoding: " + encoding);
        }
    }

    private static int channelMask(int channels) throws IOException {
        switch (channels) {
            case 1: return AudioFormat.CHANNEL_OUT_MONO;
            case 2: return AudioFormat.CHANNEL_OUT_STEREO;
            case 4: return AudioFormat.CHANNEL_OUT_QUAD;
            case 6: return AudioFormat.CHANNEL_OUT_5POINT1;
            case 8: return AudioFormat.CHANNEL_OUT_7POINT1_SURROUND;
            default: throw new IOException("Unsupported PCM playback channel count: " + channels);
        }
    }
}
