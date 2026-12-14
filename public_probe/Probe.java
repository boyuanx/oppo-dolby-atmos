package local.audio.atmosprobe;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class Probe extends Activity {
    private static final String TAG = "AtmosPublicProbe";
    private static final String JOC = "audio/eac3-joc";
    private static final String EAC3 = "audio/eac3";
    private static final String AAC = "audio/mp4a-latm";
    private static final int RATE = 48000;
    private static final int STEREO = 2;
    private static final long DEQUEUE_US = 10000;
    private static final long DECODE_TIMEOUT_MS = 60000;

    private TextView report;
    private Button runButton;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView page = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);

        report = new TextView(this);
        report.setTextSize(17);
        report.setTextIsSelectable(true);
        content.addView(report);

        runButton = new Button(this);
        runButton.setText("Run again");
        runButton.setOnClickListener(view -> startProbe());
        content.addView(runButton);
        page.addView(content);
        setContentView(page);
        startProbe();
    }

    private void startProbe() {
        runButton.setEnabled(false);
        report.setText("Checking Dolby Digital Plus with Atmos and decoding the audio samples…");
        new Thread(this::runProbe, "atmos-probe").start();
    }

    private void runProbe() {
        String run = Long.toString(SystemClock.elapsedRealtimeNanos());
        boolean clearKey = getIntent().getBooleanExtra("clearkey", false);
        JSONObject started = event(run, "started");
        put(started, "model", Build.MODEL);
        put(started, "build", Build.DISPLAY);
        put(started, "sdk", Build.VERSION.SDK_INT);
        if (clearKey) put(started, "drm_scheme", "clearkey");
        Log.i(TAG, started.toString());

        JSONObject discovery = queryDecoder(run);
        Log.i(TAG, discovery.toString());
        JSONObject direct = queryDirectPlayback(run);
        Log.i(TAG, direct.toString());
        JSONObject aac = decode(run, "aac_control", "aac.mp4", AAC, null, clearKey);
        Log.i(TAG, aac.toString());
        String stereoDecoder = discovery.isNull("decoder") ? null : discovery.optString("decoder");
        JSONObject joc = decode(run, "dolby_joc", "joc.mp4", JOC, stereoDecoder, clearKey);
        Log.i(TAG, joc.toString());

        JSONObject completed = event(run, "completed");
        put(completed, "decoder_discovery", discovery.optString("status"));
        put(completed, "direct_playback", direct.optString("status"));
        put(completed, "aac_control", aac.optString("status"));
        put(completed, "dolby_joc", joc.optString("status"));
        Log.i(TAG, completed.toString());
        // A short, busy decode can exceed the device's per-process log quota.
        if (getIntent().getBooleanExtra("save_report", false)) {
            try (java.io.OutputStream out = openFileOutput("result.jsonl", MODE_PRIVATE)) {
                for (JSONObject row : new JSONObject[]{started, discovery, direct, aac, joc, completed}) {
                    out.write((row.toString() + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                Log.e(TAG, "Cannot save the local probe report", e);
            }
        }

        String summary = "Dolby Digital Plus with Atmos\n" + Build.MODEL + " · " + Build.DISPLAY
                + "\n\nDecoder discovery (48 kHz stereo)\n" + describeDiscovery(discovery)
                + "\n\nDirect playback support (current route)\n" + describeDirect(direct)
                + "\n\nAAC-LC control decode\n" + describeDecode(aac)
                + "\n\nDolby JOC decode\n" + describeDecode(joc) + "\n";
        runOnUiThread(() -> {
            if (!isDestroyed()) {
                report.setText(summary);
                runButton.setEnabled(true);
            }
        });
    }

    private static JSONObject queryDecoder(String run) {
        JSONObject result = event(run, "decoder_discovery");
        put(result, "mime", JOC);
        put(result, "sample_rate_hz", RATE);
        put(result, "channels", STEREO);
        try {
            String decoder = findDecoder(MediaFormat.createAudioFormat(JOC, RATE, STEREO));
            put(result, "decoder", decoder);
            put(result, "status", decoder == null ? "unavailable" : "available");
        } catch (RuntimeException e) {
            recordError(result, "find_decoder", e);
        }
        return result;
    }

    @SuppressWarnings("deprecation")
    private static JSONObject queryDirectPlayback(String run) {
        JSONObject result = event(run, "direct_playback");
        put(result, "mime", JOC);
        put(result, "sample_rate_hz", RATE);
        put(result, "channels", STEREO);
        try {
            AudioFormat format = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_E_AC3_JOC)
                    .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
            AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            boolean supported = AudioTrack.isDirectPlaybackSupported(format, attributes);
            put(result, "status", supported ? "supported" : "unavailable");
            put(result, "supported", supported);
        } catch (RuntimeException e) {
            recordError(result, "query_direct_playback", e);
        }
        return result;
    }

    @SuppressWarnings("deprecation")
    private JSONObject decode(String run, String sample, String assetName, String mime, String stereoDecoder,
            boolean clearKey) {
        JSONObject result = event(run, "decode");
        put(result, "sample", sample);
        put(result, "requested_mime", mime);
        ClearPlayback playback = clearKey ? new ClearPlayback() : null;
        DecodeStats stats = new DecodeStats(playback);
        long started = SystemClock.elapsedRealtime();
        MediaExtractor extractor = null;
        MediaCodec codec = null;
        ClearKeySession drm = null;
        Boolean secureDecoderRequired = null;
        String stage = "extract_input";
        try (AssetFileDescriptor asset = getAssets().openFd(assetName)) {
            extractor = new MediaExtractor();
            extractor.setDataSource(asset.getFileDescriptor(), asset.getStartOffset(), asset.getLength());
            MediaFormat input = getInputFormat(extractor, mime);
            put(result, "source_format", formatDetails(input));
            // The build verified JOC in the compressed stream. Some extractors label the MP4 as E-AC-3.
            input.setString(MediaFormat.KEY_MIME, mime);

            stage = "find_decoder";
            String decoder = findDecoder(input);
            put(result, "source_decoder", decoder);
            if (decoder == null) {
                decoder = stereoDecoder;
            }
            if (decoder == null) {
                put(result, "status", "unavailable");
                put(result, "reason", "decoder_not_found");
                return result;
            }
            put(result, "decoder", decoder);
            put(result, "selection", result.isNull("source_decoder") ? "stereo_discovery" : "source_format");

            if (clearKey) {
                stage = "initialize_clearkey";
                drm = ClearKeySession.open();
                stage = "query_secure_decoder_requirement";
                secureDecoderRequired = drm.mediaCrypto().requiresSecureDecoderComponent(mime);
            }
            stage = "create_decoder";
            boolean byType = JOC.equals(mime) && getIntent().getBooleanExtra("by_type", false);
            put(result, "creation", byType ? "mime" : "name");
            codec = byType ? MediaCodec.createDecoderByType(mime) : MediaCodec.createByCodecName(decoder);
            put(result, "actual_name", codec.getName());
            put(result, "canonical_name", codec.getCanonicalName());
            put(result, "configured_mime", input.getString(MediaFormat.KEY_MIME));
            stage = "configure_decoder";
            codec.configure(input, null, drm == null ? null : drm.mediaCrypto(), 0);
            stage = "start_decoder";
            codec.start();
            stage = "decode_to_eos";
            drain(extractor, codec, stats, drm);
            if (stats.pcmBytes == 0) {
                throw new IOException("Decoder reached end of stream without PCM");
            }
            if (stats.outputFormat == null || !"audio/raw".equals(stats.outputFormat.optString("mime"))
                    || stats.outputFormat.optInt("sample_rate_hz") <= 0 || stats.outputFormat.optInt("channels") <= 0) {
                throw new IOException("Decoder did not report a valid PCM output format");
            }
            if (stats.nonzeroPcmBytes == 0) {
                throw new IOException(sample + " produced only zero-valued PCM bytes");
            }
            if (JOC.equals(mime)) {
                if (stats.accessUnits != Fixture.PACKETS) {
                    throw new IOException("Expected " + Fixture.PACKETS + " JOC access units");
                }
                int encoding = stats.outputFormat.optInt("pcm_encoding", AudioFormat.ENCODING_PCM_16BIT);
                int width = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4
                        : encoding == AudioFormat.ENCODING_PCM_16BIT ? 2 : 0;
                if (width > 0 && stats.outputFormat.optInt("sample_rate_hz") == RATE) {
                    int stride = width * stats.outputFormat.optInt("channels");
                    if (stats.pcmBytes % stride != 0) throw new IOException("Partial PCM frame");
                    long frames = stats.pcmBytes / stride;
                    put(result, "pcm_frames", frames);
                    put(result, "nominal_minus_output_frames", 1536L * stats.accessUnits - frames);
                }
            }
            if (playback != null) {
                if (stats.encryptedAccessUnits == 0 || stats.encryptedAccessUnits != stats.accessUnits) {
                    throw new IOException("The ClearKey run did not queue every audio access unit securely");
                }
                stage = "play_pcm";
                playback.play(stats.outputFormat, stats.pcmBytes);
            }
            put(result, "status", "success");
        } catch (IOException | RuntimeException e) {
            recordError(result, stage, e);
        } finally {
            put(result, "input_access_units", stats.accessUnits);
            if (clearKey) {
                put(result, "drm_scheme", "clearkey");
                put(result, "encrypted_access_units", stats.encryptedAccessUnits);
                put(result, "media_crypto", drm != null);
                put(result, "secure_decoder_required", secureDecoderRequired);
                JSONObject playbackResult = new JSONObject();
                playback.report(playbackResult);
                put(result, "playback", playbackResult);
            }
            put(result, "pcm_bytes", stats.pcmBytes);
            if (stats.pcmBytes > 0) put(result, "pcm_sha256", stats.finishHash());
            put(result, "nonzero_pcm_bytes", stats.nonzeroPcmBytes);
            put(result, "output_eos", stats.outputEos);
            put(result, "output_format", stats.outputFormat);
            if (codec != null) {
                try {
                    codec.release();
                } catch (RuntimeException e) {
                    put(result, "release_error", e.toString());
                }
            }
            if (drm != null) {
                try {
                    drm.close();
                } catch (RuntimeException e) {
                    put(result, "drm_release_error", e.getClass().getSimpleName());
                }
            }
            if (extractor != null) {
                extractor.release();
            }
            put(result, "elapsed_ms", SystemClock.elapsedRealtime() - started);
        }
        return result;
    }

    private static MediaFormat getInputFormat(MediaExtractor extractor, String expectedMime) throws IOException {
        if (extractor.getTrackCount() != 1) {
            throw new IOException("Expected a single audio track");
        }
        MediaFormat track = extractor.getTrackFormat(0);
        String trackMime = track.getString(MediaFormat.KEY_MIME);
        boolean validMime = expectedMime.equals(trackMime) || (JOC.equals(expectedMime) && EAC3.equals(trackMime));
        if (!validMime || track.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0) != RATE
                || track.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0) <= 0) {
            throw new IOException("Unexpected audio track format: " + track);
        }
        extractor.selectTrack(0);
        return track;
    }

    private static void drain(MediaExtractor extractor, MediaCodec codec, DecodeStats stats, ClearKeySession drm)
            throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputEos = false;
        long lastTimeUs = 0;
        long deadline = SystemClock.elapsedRealtime() + DECODE_TIMEOUT_MS;
        while (!stats.outputEos) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw new IOException("Timed out waiting for decoder end of stream");
            }
            if (!inputEos) {
                int index = codec.dequeueInputBuffer(DEQUEUE_US);
                if (index >= 0) {
                    long sampleSize = extractor.getSampleSize();
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(index, 0, 0, lastTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputEos = true;
                    } else {
                        int sampleFlags = extractor.getSampleFlags();
                        if ((sampleFlags & (MediaExtractor.SAMPLE_FLAG_ENCRYPTED | MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)) != 0) {
                            throw new IOException("Expected a complete unencrypted audio access unit");
                        }
                        ByteBuffer input = codec.getInputBuffer(index);
                        if (input == null || sampleSize > input.capacity()) {
                            throw new IOException("Decoder input buffer cannot hold the audio access unit");
                        }
                        int size = extractor.readSampleData(input, 0);
                        if (size != sampleSize) {
                            throw new IOException("Incomplete audio access unit");
                        }
                        lastTimeUs = extractor.getSampleTime();
                        if (drm == null) {
                            codec.queueInputBuffer(index, 0, size, lastTimeUs, 0);
                        } else {
                            if (size <= 0) throw new IOException("Empty audio access unit in ClearKey fixture");
                            drm.queue(codec, index, input, size, lastTimeUs);
                            stats.encryptedAccessUnits++;
                        }
                        stats.accessUnits++;
                        extractor.advance();
                    }
                }
            }
            int index = codec.dequeueOutputBuffer(info, DEQUEUE_US);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                stats.outputFormat = formatDetails(codec.getOutputFormat());
            } else if (index >= 0) {
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    stats.recordPcm(codec, index, info);
                }
                codec.releaseOutputBuffer(index, false);
                stats.outputEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            }
        }
    }

    private static final class DecodeStats {
        final MessageDigest hash;
        final ClearPlayback playback;

        DecodeStats(ClearPlayback playback) {
            this.playback = playback;
            try {
                hash = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        }

        String finishHash() {
            StringBuilder hex = new StringBuilder();
            for (byte b : hash.digest()) {
                hex.append(Character.forDigit((b & 255) >> 4, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        }

        int accessUnits;
        int encryptedAccessUnits;
        long pcmBytes;
        long nonzeroPcmBytes;
        boolean outputEos;
        JSONObject outputFormat;

        void recordPcm(MediaCodec codec, int index, MediaCodec.BufferInfo info) throws IOException {
            if (outputFormat == null) {
                outputFormat = formatDetails(codec.getOutputFormat(index));
            }
            ByteBuffer pcm = codec.getOutputBuffer(index);
            if (pcm == null) {
                throw new IOException("Decoder reported PCM but returned no output buffer");
            }
            pcm.position(info.offset);
            pcm.limit(info.offset + info.size);
            hash.update(pcm.duplicate());
            if (playback != null) playback.add(pcm.duplicate());
            while (pcm.hasRemaining()) {
                if (pcm.get() != 0) {
                    nonzeroPcmBytes++;
                }
            }
            pcmBytes += info.size;
        }
    }

    private static JSONObject formatDetails(MediaFormat format) {
        JSONObject json = new JSONObject();
        put(json, "mime", format.getString(MediaFormat.KEY_MIME));
        put(json, "sample_rate_hz", format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0));
        put(json, "channels", format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0));
        put(json, "pcm_encoding", format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : null);
        return json;
    }

    private static String findDecoder(MediaFormat format) {
        return new MediaCodecList(MediaCodecList.ALL_CODECS).findDecoderForFormat(format);
    }

    private static JSONObject event(String run, String type) {
        JSONObject json = new JSONObject();
        put(json, "run", run);
        put(json, "event", type);
        return json;
    }

    private static void recordError(JSONObject result, String stage, Exception error) {
        put(result, "status", "error");
        put(result, "stage", stage);
        if (error instanceof MediaCodec.CryptoException) {
            put(result, "error", "Secure codec input failed");
            put(result, "crypto_error_code", ((MediaCodec.CryptoException) error).getErrorCode());
        } else {
            put(result, "error", error.toString());
        }
        if (error instanceof MediaCodec.CodecException) {
            MediaCodec.CodecException codecError = (MediaCodec.CodecException) error;
            put(result, "codec_diagnostic", codecError.getDiagnosticInfo());
            put(result, "codec_error_code", codecError.getErrorCode());
        }
    }

    static void put(JSONObject json, String key, Object value) {
        try {
            json.put(key, value == null ? JSONObject.NULL : value);
        } catch (JSONException e) {
            throw new IllegalArgumentException("Invalid report field " + key, e);
        }
    }

    private static String describeDiscovery(JSONObject result) {
        switch (result.optString("status")) {
            case "available": return result.optString("decoder");
            case "unavailable": return "No decoder found";
            default: return describeError(result);
        }
    }

    private static String describeDirect(JSONObject result) {
        switch (result.optString("status")) {
            case "supported": return "Supported";
            case "unavailable": return "Unavailable";
            default: return describeError(result);
        }
    }

    private static String describeDecode(JSONObject result) {
        switch (result.optString("status")) {
            case "success":
                JSONObject format = result.optJSONObject("output_format");
                return "Decoded " + result.optLong("pcm_bytes") + " PCM bytes · "
                        + format.optInt("sample_rate_hz") + " Hz · " + format.optInt("channels") + " channels\n"
                        + describePcm(format) + "\n" + result.optString("decoder");
            case "unavailable": return "No decoder found for this sample";
            default: return describeError(result);
        }
    }

    private static String describeError(JSONObject result) {
        return "Error during " + result.optString("stage").replace('_', ' ') + "\n" + result.optString("error");
    }

    private static String describePcm(JSONObject format) {
        switch (format.optInt("pcm_encoding", AudioFormat.ENCODING_INVALID)) {
            case AudioFormat.ENCODING_PCM_8BIT: return "8-bit PCM";
            case AudioFormat.ENCODING_PCM_16BIT: return "16-bit PCM";
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: return "24-bit packed PCM";
            case AudioFormat.ENCODING_PCM_32BIT: return "32-bit PCM";
            case AudioFormat.ENCODING_PCM_FLOAT: return "32-bit floating-point PCM";
            case AudioFormat.ENCODING_INVALID: return "PCM encoding unreported";
            default: return "PCM encoding " + format.optInt("pcm_encoding");
        }
    }
}
