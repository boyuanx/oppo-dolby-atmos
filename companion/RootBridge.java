package local.audio.atmos;

import java.io.*;
import java.util.concurrent.*;

/** One KernelSU authorization per helper lifetime. Only the installed APK path enters the command. */
final class RootBridge implements AutoCloseable {
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final Process process;
    private final DataOutputStream out;
    private final DataInputStream in;
    private boolean liveEqSupported;
    // Worker only. EOF can precede process exit. Never reuse a partial reply,
    // and let the next monitor scan own disconnect and insert recovery.
    private IOException pipeFailure;

    static RootBridge launch(String apk) throws IOException {
        return new RootBridge(new ProcessBuilder("su", "-c", command(apk)).start());
    }

    static String command(String apk) throws IOException {
        if (!apk.startsWith("/data/app/") || !apk.endsWith("/base.apk") ||
                !apk.matches("[A-Za-z0-9_./=+~-]+") || apk.contains("..")) throw new IOException();
        return "CLASSPATH=" + apk + " exec /system/bin/app_process /system/bin local.audio.atmos.RootEngine";
    }

    RootBridge(Process child) throws IOException {
        process = child;
        out = new DataOutputStream(new BufferedOutputStream(child.getOutputStream()));
        in = new DataInputStream(child.getInputStream());
        ScheduledFuture<?> timeout = timer.schedule(this::abort, 25, TimeUnit.SECONDS);
        try {
            if (in.readInt() != RootEngine.VERSION) throw new IOException();
        } catch (IOException e) {
            abort();
            throw e;
        } finally { timeout.cancel(false); }
    }

    boolean exited() {
        return !process.isAlive();
    }

    // Only the long-lived monitor bridge is watched, after its first successful exchange.
    // Never block the serialized command worker or the watchdog executor.
    void watchExit(Executor main, Runnable onExit) {
        exitWatch.start(process, main, onExit);
    }

    private final ExitWatch exitWatch = new ExitWatch();

    static final class ExitWatch {
        private volatile boolean closed;

        void start(Process child, Executor main, Runnable onExit) {
            Thread waiter = new Thread(() -> {
                try {
                    child.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                // A simultaneous pipe failure or intentional shutdown can close
                // this bridge while the notification is queued on the main thread.
                if (!closed) main.execute(() -> {
                    if (!closed) onExit.run();
                });
            }, "StudioExit");
            waiter.setDaemon(true);
            waiter.start();
        }

        void cancel() { closed = true; }
    }

    static final class Reply {
        final int status, channels, blocks, profile;
        final String codec;
        final InsertIdentity insert;
        final boolean txActive, txAdjustable, bluetooth;
        Reply(int status, int channels, int blocks, InsertIdentity insert, boolean txActive, boolean txAdjustable, boolean bluetooth, String codec, int profile) {
            this.bluetooth = bluetooth;
            this.profile = profile;
            this.txAdjustable = txAdjustable;
            this.txActive = txActive;
            this.codec = codec;
            this.insert = insert;
            this.status = status;
            this.channels = channels;
            this.blocks = blocks;
        }
    }

    // Returns -1 if unavailable, 0 for hardware/absolute volume, 1 for software volume.
    int readMeters(int deviceType, String address, boolean meters, boolean liveEq, byte[] outBytes)
            throws IOException {
        if (pipeFailure != null) return -1;
        int expected = liveEq ? SpatialProfile.LIVE_EQ_METER_BYTES : SpatialProfile.METER_BYTES;
        if (outBytes == null || outBytes.length != expected)
            throw new IOException("Invalid meter buffer");
        ScheduledFuture<?> timeout = timer.schedule(this::abort, 2, TimeUnit.SECONDS);
        try {
            out.writeByte(liveEq ? RootEngine.READ_LIVE_EQ : RootEngine.READ_METERS);
            out.writeInt(deviceType);
            out.writeUTF(address == null ? "" : address);
            if (liveEq) out.writeBoolean(meters);
            out.flush();
            liveEqSupported = liveEq && in.readBoolean();
            if (liveEq && !liveEqSupported)
                java.util.Arrays.fill(outBytes, SpatialProfile.METER_BYTES, expected, (byte) 0);
            if (!in.readBoolean()) return -1;
            boolean sw = in.readBoolean();
            in.readFully(outBytes, 0, liveEqSupported ? expected : SpatialProfile.METER_BYTES);
            return sw ? 1 : 0;
        } catch (IOException failure) {
            pipeFailure = failure;
            throw failure;
        } finally { timeout.cancel(false); }
    }

    boolean liveEqSupported() {
        return liveEqSupported;
    }

    boolean openSoundEffects() throws IOException {
        if (pipeFailure != null) return false;
        ScheduledFuture<?> timeout = timer.schedule(this::abort, 5, TimeUnit.SECONDS);
        try {
            out.writeByte(RootEngine.OPEN_SOUND_EFFECTS);
            out.flush();
            return in.readBoolean();
        } catch (IOException failure) {
            pipeFailure = failure;
            throw failure;
        } finally { timeout.cancel(false); }
    }

    Reply profileOnly(int profile, boolean lfe) throws IOException {
        return profileOnly(profile, lfe, false);
    }

    Reply profileOnly(int profile, boolean lfe, boolean manageSystem) throws IOException {
        if (pipeFailure != null) throw pipeFailure;
        if (profile != SpatialProfile.UNSET && !SpatialProfile.valid(profile)) throw new IOException("Invalid profile");
        ScheduledFuture<?> timeout = timer.schedule(this::abort, 5, TimeUnit.SECONDS);
        try {
            out.writeByte(RootEngine.PROFILE_ONLY);
            out.writeByte(profile);
            out.writeBoolean(lfe);
            out.writeBoolean(manageSystem);
            out.flush();
            return new Reply(Monitor.MISSING, 0, 0, null, false, false, false, "", in.readByte());
        } finally { timeout.cancel(false); }
    }

    Reply sync(int uid, int session, CurveSettings curve) throws IOException {
        return sync(uid, session, curve, curve, 0, 0, 0, SpatialProfile.UNSET, false, false);
    }

    Reply sync(int uid, int session, CurveSettings stereo, CurveSettings atmos, int width, int wirelessWidth, int bass, int profile, boolean lfe) throws IOException {
        return sync(uid, session, stereo, atmos, width, wirelessWidth, bass, profile, lfe, false);
    }

    Reply sync(int uid, int session, CurveSettings stereo, CurveSettings atmos, int width, int wirelessWidth, int bass, int profile, boolean lfe, boolean manageSystem) throws IOException {
        return sync(uid, session, stereo, atmos, width, wirelessWidth, bass, profile, lfe, manageSystem, SpatialProfile.UNSET);
    }

    Reply sync(int uid, int session, CurveSettings stereo, CurveSettings atmos, int width, int wirelessWidth,
               int bass, int profile, boolean lfe, boolean manageSystem, int stereoProfile) throws IOException {
        return sync(uid, session, stereo, atmos, width, wirelessWidth, bass, profile, lfe, manageSystem, stereoProfile, null);
    }

    Reply sync(int uid, int session, CurveSettings stereo, CurveSettings atmos, int width, int wirelessWidth,
               int bass, int profile, boolean lfe, boolean manageSystem, int stereoProfile, InsertIdentity previous) throws IOException {
        if (pipeFailure != null) throw pipeFailure;
        if (stereoProfile != SpatialProfile.UNSET && !SpatialProfile.validStereo(stereoProfile)) throw new IOException("Invalid stereo profile");
        if (profile != SpatialProfile.UNSET && !SpatialProfile.valid(profile)) throw new IOException("Invalid profile");
        if (!DedicatedEffect.validTx(width, bass) || !DedicatedEffect.validTx(wirelessWidth, bass)) throw new IOException("Invalid Dolby Mobile settings");
        ScheduledFuture<?> timeout = timer.schedule(() -> {
            android.util.Log.w("AtmosMonitor", "Helper sync timed out after 5 seconds");
            abort();
        }, 5, TimeUnit.SECONDS);
        try {
            out.writeByte(stereo.hz.length);
            out.writeInt(uid);
            out.writeInt(session);
            InsertIdentity.write(out, previous);
            out.writeByte(width);
            out.writeByte(wirelessWidth);
            out.writeByte(bass);
            out.writeByte(profile);
            out.writeBoolean(lfe);
            out.writeBoolean(manageSystem);
            out.writeByte(stereoProfile);
            writeCurve(stereo);
            out.writeByte(atmos.hz.length);
            writeCurve(atmos);
            out.flush();
            return new Reply(in.readInt(), in.readInt(), in.readInt(), InsertIdentity.read(in), in.readBoolean(), in.readBoolean(), in.readBoolean(), in.readUTF(), in.readByte());
        } finally { timeout.cancel(false); }
    }

    private void writeCurve(CurveSettings curve) throws IOException {
        for (int level : curve.levels) out.writeShort(level);
        out.writeShort(curve.preamp);
        out.writeUTF(curve.mix.encode());
    }

    private void abort() {
        process.destroyForcibly();
        try { out.close(); } catch (IOException ignored) { }
    }

    @Override public void close() {
        exitWatch.cancel();
        try {
            out.close();
            if (!process.waitFor(1, TimeUnit.SECONDS)) abort();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abort();
        } catch (IOException e) {
            abort();
        }
    }
}
