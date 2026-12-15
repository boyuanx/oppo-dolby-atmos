package local.audio.panelcaller;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;

/** Silent test fixture only. The Activity always creates its own silent session. */
public final class LabEffect extends Activity {
    private static final String TAG = "LabEffect";
    private static final UUID TYPE = UUID.fromString("779c2e00-befa-4cd6-aa01-41efab51c931");
    private static final UUID IMPL = UUID.fromString("779c2e01-befa-4cd6-aa01-41efab51c931");
    private static final int[] HZ = {20, 25, 31, 40, 50, 63, 80, 100, 125, 160, 200, 250,
            315, 400, 500, 630, 800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000,
            6300, 8000, 10000, 12500, 16000, 20000};
    private Thread worker;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setGravity(android.view.Gravity.CENTER);
        text.setText("Preparing silent session");
        setContentView(text);
        boolean surround = getIntent().getBooleanExtra("surround", false);
        worker = new Thread(() -> {
            AudioTrack track = null;
            try {
                int frames = 4800;
                short[] silent = new short[frames * (surround ? 12 : 2)];
                track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                        .setChannelMask(surround ? AudioFormat.CHANNEL_OUT_7POINT1POINT4
                                : AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(silent.length * 2).build();
                int session = track.getAudioSessionId();
                require(session > 0 && track.write(silent, 0, silent.length) == silent.length
                        && track.setLoopPoints(0, frames, -1) == AudioTrack.SUCCESS, "Silent track");
                track.play();
                String info = "Zero PCM session=" + session;
                Log.i(TAG, info);
                runOnUiThread(() -> text.setText(info));
                Thread.sleep(400);
                try {
                    String result = check(session);
                    Log.i(TAG, result);
                    runOnUiThread(() -> text.setText(result));
                } catch (ReflectiveOperationException | SecurityException e) {
                    Log.w(TAG, "Framework API unavailable or failed for " + info, e);
                    runOnUiThread(() -> text.append("\n" + e));
                    // Keep the zero buffer alive briefly for the external lab probe.
                    Thread.sleep(60000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                Log.e(TAG, "FAIL", e);
                runOnUiThread(() -> text.setText("FAIL " + e));
            } finally {
                if (track != null) track.release();
            }
        }, "SilentLab");
        worker.start();
    }

    @Override protected void onDestroy() {
        worker.interrupt();
        super.onDestroy();
    }

    // For the test shell only. Supply this fixture's active zero-PCM session.
    public static void main(String[] args) throws Exception {
        require(args.length == 1, "Expected silent session ID");
        System.out.println(check(Integer.parseInt(args[0])));
    }

    private static void require(boolean success, String step) {
        if (!success) throw new IllegalStateException(step);
    }

    private static byte[] ints(int... values) {
        ByteBuffer out = ByteBuffer.allocate(values.length * 4).order(ByteOrder.nativeOrder());
        for (int v : values) out.putInt(v);
        return out.array();
    }

    private static int[] info(AudioEffect effect, Method get) throws ReflectiveOperationException {
        byte[] answer = new byte[16];
        int size = (Integer) get.invoke(effect, ints(3), answer);
        require(size == answer.length, "GET 3 size=" + size);
        int[] data = new int[4];
        ByteBuffer.wrap(answer).order(ByteOrder.nativeOrder()).asIntBuffer().get(data);
        return data;
    }

    private static void send(AudioEffect effect, Method set, int id, boolean valid, int... args)
            throws ReflectiveOperationException {
        int status = (Integer) set.invoke(effect, ints(id), ints(args));
        require(valid ? status == AudioEffect.SUCCESS : status == AudioEffect.ERROR_BAD_VALUE,
                "SET " + id + " expected valid=" + valid + " status=" + status);
    }

    private static String check(int session) throws ReflectiveOperationException, InterruptedException {
        require(session > 0, "Expected nonzero session");
        // Do not override access checks. Report unavailable methods on restricted SDKs.
        Method get = AudioEffect.class.getMethod("getParameter", byte[].class, byte[].class);
        Method set = AudioEffect.class.getMethod("setParameter", byte[].class, byte[].class);
        AudioEffect effect = AudioEffect.class.getConstructor(UUID.class, UUID.class, int.class, int.class)
                .newInstance(TYPE, IMPL, 0, session);
        try {
            AudioEffect.Descriptor d = effect.getDescriptor();
            require(effect.hasControl() && IMPL.equals(d.uuid) && TYPE.equals(d.type)
                    && "Atmos EQ Studio".equals(d.name), "Unexpected effect");
            int[] start = info(effect, get);
            require(start[0] == 48000 && (start[1] == 3 || start[1] == 0x2d63f)
                    && start[2] == 0, "Unexpected initial config " + java.util.Arrays.toString(start));
            int count = Integer.bitCount(start[1]);
            for (int ch = 0; ch < count; ++ch) {
                for (int b = 0; b < HZ.length; ++b)
                    send(effect, set, 1, true, ch, b, HZ[b], 4300, -100, 0);
            }
            send(effect, set, 1, false, 0, 31, 1000, 4300, -100, 0);
            send(effect, set, 1, false, count, 0, 1000, 4300, -100, 0);
            send(effect, set, 2, true, count - 1, -600, 1);
            require(effect.setEnabled(true) == AudioEffect.SUCCESS && effect.getEnabled(), "Enable");
            Thread.sleep(500);
            int[] muted = info(effect, get);
            require(muted[2] == 1 && muted[3] > start[3], "No muted blocks");
            send(effect, set, 2, true, count - 1, -600, 0);
            Thread.sleep(500);
            int[] active = info(effect, get);
            require(active[2] == 1 && active[3] > muted[3], "No active blocks");
            send(effect, set, 4, false, 0, 5, 0, 0, 100);
            for (int bands : new int[]{5, 10, 31}) {
                int[] profile = new int[4 + bands];
                profile[1] = bands;
                profile[2] = -1200;
                profile[5] = profile[6] = 450;
                for (int ch = 0; ch < count; ch++) {
                    profile[0] = ch;
                    send(effect, set, 4, true, profile);
                }
                Thread.sleep(250);
                int[] next = info(effect, get);
                require(next[1] == start[1] && next[2] == 1 && next[3] > active[3], "Mode " + bands);
                active = next;
            }
            boolean tx = "Atmos EQ + Dolby Mobile".equals(d.implementor);
            if (tx) {
                send(effect, set, 7, false, 4, 0);
                if (count == 2) {
                    for (int setting = 15; setting >= 0; --setting) {
                        send(effect, set, 7, true, setting / 4, setting % 4);
                        Thread.sleep(150);
                        int[] next = info(effect, get);
                        require(next[2] == 1 && next[3] > active[3], "Dolby Mobile " + setting);
                        active = next;
                    }
                } else send(effect, set, 7, false, 2, 2);
            }
            require(effect.setEnabled(false) == AudioEffect.SUCCESS, "Disable");
            return "PASS session=" + session + " rate=" + start[0] + " mask=0x"
                    + Integer.toHexString(start[1]) + " updates=" + count * HZ.length
                    + " modes=5/10/31 tx=" + (tx ? count == 2 ? "tested" : "excluded" : "absent") + " blocks=" + start[3] + "/" + muted[3] + "/" + active[3];
        } finally {
            effect.release();
        }
    }
}
