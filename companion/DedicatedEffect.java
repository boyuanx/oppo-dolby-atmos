package local.audio.atmos;

import android.media.audiofx.AudioEffect;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;

/** Session-scoped controller for the Studio insert. No access exemptions or launch logic. */
final class DedicatedEffect implements AutoCloseable {
    private static final UUID TYPE = UUID.fromString("779c2e00-befa-4cd6-aa01-41efab51c931");
    private static final UUID IMPL = UUID.fromString("779c2e01-befa-4cd6-aa01-41efab51c931");

    private int channels;
    private final Method get, set;
    private AudioEffect effect;
    private int[][] levels;
    private int[] trims;
    private boolean[] muted;
    private boolean enabled, adjustable;
    private int txWidth = -1, txBass = -1;
    private static final String TX = "Atmos EQ + Dolby Mobile";

    private static boolean matches(AudioEffect.Descriptor d) {
        return d != null && TYPE.equals(d.type) && IMPL.equals(d.uuid) && "Atmos EQ Studio".equals(d.name);
    }

    static boolean available() {
        try {
            for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) if (matches(d)) return true;
        } catch (RuntimeException ignored) { }
        return false;
    }

    static String implementor() {
        try {
            for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) {
                if (matches(d)) return d.implementor;
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    static String displayImplementor(String raw) {
        if (raw == null) return null;
        if ("Atmos EQ + Dolby Mobile".equals(raw)) return "Studio + Dolby Mobile";
        if ("Atmos EQ Studio".equals(raw)) return "Studio";
        if (raw.startsWith("Atmos EQ")) return "Studio" + raw.substring(8);
        return raw;
    }

    // The observed native -38 surfaced as Java ERROR_NO_INIT (-3), which
    // can also have other causes. Unknown messages use normal backoff.
    static boolean attachmentRejected(InvocationTargetException failure) {
        Throwable cause = failure.getCause();
        return cause != null && cause.getClass() == RuntimeException.class
                && ("Cannot initialize effect engine for type: " + TYPE + " Error: -3").equals(cause.getMessage());
    }

    DedicatedEffect(int session, int channels) throws Exception {
        this(session, channels, false);
    }

    DedicatedEffect(int session, int channels, boolean routedStereo) throws Exception {
        this(session, channels, routedStereo, 0, 0);
    }

    DedicatedEffect(int session, int channels, boolean routedStereo, int expectedId, int expectedPorts)
            throws Exception {
        if (session <= 0 || (channels != 2 && channels != 12))
            throw new IllegalArgumentException("Unsupported session or layout");
        this.channels = channels;
        get = AudioEffect.class.getMethod("getParameter", byte[].class, byte[].class);
        set = AudioEffect.class.getMethod("setParameter", byte[].class, byte[].class);
        effect = AudioEffect.class.getConstructor(UUID.class, UUID.class, int.class, int.class)
                .newInstance(TYPE, IMPL, 0, session);
        try {
            if (!matches(effect.getDescriptor())) throw new IllegalStateException("Unexpected effect");
            if (expectedId > 0 && effect.getId() == expectedId && effect.getEnabled()) {
                // Leave enabled=false until ownership and fresh processing are proven.
                adopting = true;
                verify(true, routedStereo);
                if (this.channels != expectedPorts) throw new IllegalStateException("Insert layout changed");
            } else {
                verify(false, routedStereo);
            }
            boolean txSupported = channels == 2 && (this.channels == 2 || routedStereo)
                    && TX.equals(effect.getDescriptor().implementor);
            adjustable = txSupported && supportsAdjustments();
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    private static byte[] ints(int... values) {
        ByteBuffer b = ByteBuffer.allocate(values.length * 4).order(ByteOrder.nativeOrder());
        for (int v : values) b.putInt(v);
        return b.array();
    }

    int id() { return effect.getId(); }
    int effectChannels() { return channels; }

    static final class StartTimeout extends IllegalStateException {
        StartTimeout() { super("Studio insert did not start"); }
    }

    private int verify(boolean active) throws Exception {
        return verify(active, false);
    }

    private int verify(boolean active, boolean routedStereo) throws Exception {
        if (effect == null || !effect.hasControl())
            throw new IllegalStateException("Studio insert control unavailable");
        if (effect.getEnabled() != active)
            throw new IllegalStateException(active ? "Studio insert disabled" : "Studio insert already enabled");
        // AudioFlinger can acknowledge enable before the next mixer cycle starts the HAL.
        byte[] info = new byte[16];
        for (int i = 0; ; i++) {
            if ((int) get.invoke(effect, ints(3), info) != info.length)
                throw new IllegalStateException("Missing stream metadata");
            ByteBuffer b = ByteBuffer.wrap(info).order(ByteOrder.nativeOrder());
            int rate = b.getInt(), mask = b.getInt();
            if (routedStereo && channels == 2 && mask == 0x2d63f) channels = 12;
            if (rate != 48000 || mask != (channels == 2 ? 3 : 0x2d63f))
                throw new IllegalStateException("Unexpected stream configuration");
            int state = b.getInt();
            if (state == (active ? 1 : 0)) return b.getInt();
            if (!active || adopting || levels != null || state != 0)
                throw new IllegalStateException("Unexpected HAL state");
            if (i >= 20) throw new StartTimeout();
            Thread.sleep(10);
        }
    }

    // Version 3 accepts routed stereo only while the extra lanes remain silent.
    private boolean supportsAdjustments() {
        try {
            byte[] data = new byte[16];
            return (int) get.invoke(effect, ints(8), data) == data.length
                    && java.util.Arrays.equals(data, ints(channels == 2 ? 2 : 3, 0, 0, 0));
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    boolean txAdjustable() { return enabled && adjustable; }

    static boolean validTx(int width, int bass) {
        return width >= 0 && width <= 3 && bass >= 0 && bass <= 3;
    }

    boolean txActive() { return txAdjustable() && (txWidth > 0 || txBass > 0); }

    private int baseline;
    private boolean adopting;

    boolean needsAdoption() { return adopting; }

    void adopt(boolean policyEnabled) throws Exception {
        if (!adopting) throw new IllegalStateException("No insert to reclaim");
        baseline = verify(true);
        for (int i = 0; i < 6; i++) {
            Thread.sleep(10);
            int current = verify(true);
            if (current - baseline > 0) {
                // A new handle can inherit a running engine with no enable request
                // of its own. Clear the client cache before requesting enable again.
                if (!policyEnabled) {
                    if (!effect.hasControl() || effect.setEnabled(false) != AudioEffect.SUCCESS
                            || effect.setEnabled(true) != AudioEffect.SUCCESS)
                        throw new IllegalStateException("Could not restore insert policy");
                }
                enabled = true;
                adopting = false;
                // Once owned, allow the usual bounded HAL start wait after policy repair.
                baseline = policyEnabled ? current : verify(true);
                return;
            }
        }
        throw new IllegalStateException("Reclaimed insert not processing");
    }

    void pause() {
        if (!enabled || !effect.hasControl() || effect.setEnabled(false) != AudioEffect.SUCCESS)
            throw new IllegalStateException("Could not disable Studio");
        enabled = false;
    }

    boolean live() {
        try {
            return enabled && effect != null && effect.hasControl() && effect.getEnabled();
        } catch (RuntimeException disconnected) {
            return false;
        }
    }

    boolean readyToResume() {
        try {
            baseline = verify(false);
            // STOP resets DSP state. Replay settings and wait for a new HAL start.
            levels = null;
            txWidth = txBass = -1;
            return true;
        } catch (Exception stale) {
            return false;
        }
    }

    int blocks() throws Exception {
        if (!enabled) throw new IllegalStateException("Inactive controller");
        int blocks = verify(true);
        if (adjustable && channels == 12 && !supportsAdjustments()) {
            // A failed capability query is ambiguous. Clear the request even
            // if the DSP already latched bypass, or let the caller release it.
            send(9, 0, 0);
            adjustable = false;
            android.util.Log.i("AtmosRoot", "Routed stereo unavailable, using EQ only");
        }
        return blocks - baseline;
    }

    private void send(int id, int... args) throws Exception {
        if ((int) set.invoke(effect, ints(id), ints(args)) != AudioEffect.SUCCESS)
            throw new IllegalStateException("Rejected parameter " + id);
    }

    void apply(int[][] levelsMb, int[] trimsMb, boolean[] mute, int width, int bass) throws Exception {
        if (!validTx(width, bass)) throw new IllegalArgumentException("Invalid Dolby Mobile settings");
        if (levelsMb == null || trimsMb == null || mute == null || levelsMb.length != channels
                || trimsMb.length != channels || mute.length != channels || levelsMb[0] == null)
            throw new IllegalArgumentException("Channel count mismatch");
        int count = levelsMb[0].length;
        if (count != 5 && count != 10 && count != 31)
            throw new IllegalArgumentException("Unsupported band count");
        int[][] next = new int[channels][];
        int[] gain = trimsMb.clone();
        boolean[] silent = mute.clone();
        for (int ch = 0; ch < channels; ++ch) {
            if (levelsMb[ch] == null || levelsMb[ch].length != count || gain[ch] < (count == 31 ? -6000 : -18000) || gain[ch] > 0)
                throw new IllegalArgumentException("Invalid channel settings");
            next[ch] = levelsMb[ch].clone();
            for (int mb : next[ch]) {
                if (count == 31 ? mb < -1500 || mb > 1500 : mb < -3000 || mb > 3000)
                    throw new IllegalArgumentException("Band outside combined range");
            }
        }

        try {
            verify(enabled);
            for (int ch = 0; ch < channels; ++ch) {
                if (levels != null && silent[ch] == muted[ch] && gain[ch] == trims[ch]
                        && java.util.Arrays.equals(levels[ch], next[ch])) continue;
                // One command atomically replaces this channel's filters and headroom.
                int[] profile = new int[4 + count];
                profile[0] = ch;
                profile[1] = count;
                profile[2] = gain[ch];
                profile[3] = silent[ch] ? 1 : 0;
                System.arraycopy(next[ch], 0, profile, 4, count);
                send(4, profile);
            }
            if (adjustable && (txWidth != width || txBass != bass)) {
                send(channels == 2 ? 7 : 9, width, bass);
                txWidth = width;
                txBass = bass;
            }
            if (!enabled) {
                if (effect.setEnabled(true) != AudioEffect.SUCCESS)
                    throw new IllegalStateException("Could not enable dedicated EQ");
                enabled = true;
            }
            blocks();
            levels = next;
            trims = gain;
            muted = silent;
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    // On deliberate shutdown let the live EQ and TX ramps finish before
    // releasing the insert. Preserve channel mutes through the transition.
    void fadeOut() {
        if (!enabled || levels == null) return;
        try {
            if (!effect.hasControl()) return;
            apply(new int[channels][levels[0].length], new int[channels], muted, 0, 0);
            android.os.SystemClock.sleep(40);
        } catch (Exception ignored) {
            // A vanished session is already silent. close() still releases it.
        }
    }

    @Override public void close() {
        if (effect == null) return;
        try {
            if (enabled && effect.hasControl()) effect.setEnabled(false);
        } catch (RuntimeException ignored) { }
        try {
            effect.release();
        } catch (RuntimeException ignored) { }
        effect = null;
        enabled = false;
    }
}
