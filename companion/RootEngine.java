package local.audio.atmos;

import java.io.*;

/** app_process entry point. Owns exactly one active effect and only reads its private pipe. */
public final class RootEngine implements AutoCloseable {
    static final int VERSION = 0x4551000d;
    static final int PROFILE_ONLY = 1;
    private final SpatialProfile spatial = new SpatialProfile();
    private final StereoBypass bypass = new StereoBypass();
    private int session, count, bands, owner;
    private int codecPid;
    // Survives release of a failed insert, only until this playback ends or changes.
    private int waitingUid, waitingSession;
    private long codecTime;
    private String codec = "";
    private DedicatedEffect dedicated;
    private String activeTrack;
    private final PausedInsert paused = new PausedInsert();
    private boolean confirmed, routedStereo;
    private int bluetoothLayout;
    private boolean bluetooth;

    public static void main(String[] args) {
        if (android.os.Process.myUid() != 0 || args.length != 0) System.exit(1);
        int exit = 0;
        try (RootEngine engine = new RootEngine()) {
            engine.serve(new DataInputStream(System.in), new DataOutputStream(System.out));
        } catch (Exception failure) {
            exit = 1;
        }
        // Playback's timeout executor must never outlive the client pipe.
        System.exit(exit);
    }

    private void serve(DataInputStream in, DataOutputStream out) throws IOException {
        out.writeInt(VERSION);
        out.flush();
        while (true) {
            int mode = in.read();
            if (mode == -1 || mode == 0) return;
            if (mode == PROFILE_ONLY) {
                waitingUid = waitingSession = 0;
                close();
                int profile = in.readByte();
                if (profile != SpatialProfile.UNSET && !SpatialProfile.valid(profile)) throw new IOException();
                out.writeByte(spatial.apply(profile, in.readBoolean()));
                out.flush();
                continue;
            }
            int uid = in.readInt(), direct = in.readInt();
            int width = in.readByte(), wirelessWidth = in.readByte(), bass = in.readByte(), profile = in.readByte();
            if (profile != SpatialProfile.UNSET && !SpatialProfile.valid(profile)) throw new IOException();
            boolean lfe = in.readBoolean();
            if (uid < 10000 || direct < 0 || !DedicatedEffect.validTx(width, bass)
                    || !DedicatedEffect.validTx(wirelessWidth, bass)) throw new IOException();
            CurveSettings stereo = readCurve(in, mode);
            CurveSettings atmos = readCurve(in, in.readUnsignedByte());
            int result, blocks = 0;
            try {
                result = sync(uid, direct, stereo, atmos, width, wirelessWidth, bass);
                if (result > 0 && dedicated != null) {
                    blocks = dedicated.blocks();
                    if (!confirmed && blocks > 0) {
                        android.util.Log.i("AtmosRoot", "Processing bands=" + bands + " channels=" + count + " blocks=" + blocks);
                        confirmed = true;
                    }
                }
            } catch (DedicatedEffect.StartTimeout e) {
                waitingUid = owner;
                waitingSession = session;
                android.util.Log.w("AtmosRoot", "Studio start timed out, checking mixer before retry");
                result = Monitor.FAILED;
            } catch (IOException e) {
                result = Players.UNAVAILABLE;
            } catch (Exception e) {
                android.util.Log.w("AtmosRoot", "EQ update failed", e);
                result = Monitor.FAILED;
            }
            if (result < 0) close();
            out.writeInt(result);
            out.writeInt(count);
            out.writeInt(blocks);
            out.writeBoolean(dedicated != null && dedicated.txActive());
            out.writeBoolean(dedicated != null && dedicated.txAdjustable());
            out.writeBoolean(bluetooth && (!routedStereo && count == 2 || bluetoothLayout != 0));
            out.writeUTF(result > 0 ? codec : "");
            // The spatializer belongs to the output, independent of this player's insert.
            out.writeByte(direct == 0 ? spatial.apply(profile, lfe, bluetoothLayout) : SpatialProfile.UNSET);
            out.flush();
        }
    }

    private static CurveSettings readCurve(DataInputStream in, int mode) throws IOException {
        if (mode != 5 && mode != 10 && mode != 31) throw new IOException();
        int[] values = new int[mode];
        for (int i = 0; i < mode; i++) values[i] = in.readShort();
        return new CurveSettings(values, in.readShort(), in.readUTF());
    }

    private int sync(int uid, int direct, CurveSettings stereo, CurveSettings atmos, int width, int wirelessWidth, int bass) throws Exception {
        Players.Result player = Playback.find(uid);
        int id = player.session;
        if (id > 0 && uid == waitingUid && id == waitingSession && (direct == 0 || direct == id)
                && Playback.inStandby(uid, id)) return Monitor.FAILED;
        waitingUid = waitingSession = 0;
        String track = direct == 0 && !player.routedStereo ? player.track : null;
        if (id == 0) {
            if (track != null && track.equals(activeTrack)) {
                dedicated.pause();
                bypass.close();
                paused.put(track, dedicated);
                dedicated = null;
            } else {
                paused.discardUnless(track);
            }
            clearActive();
            return 0;
        }
        if (id < 0) return id;
        if (direct != 0 && direct != id) return Players.UNAVAILABLE;
        int n = player.nativeChannels();
        if (n == 0) return Monitor.FAILED;
        if (session != id || owner != uid || count != n || routedStereo != player.routedStereo) {
            clearActive();
            dedicated = paused.take(track);
            if (dedicated == null) {
                if (!DedicatedEffect.available()) return Monitor.NO_ENGINE;
                dedicated = new DedicatedEffect(id, n, player.routedStereo);
            }
            routedStereo = player.routedStereo;
            session = id;
            owner = uid;
            count = n;
        }
        activeTrack = track;
        // Select on the detected session, before applying even the first block of settings.
        CurveSettings curve = n == ChannelMix.CHANNELS ? atmos : stereo;
        if (bands != curve.hz.length) {
            bands = curve.hz.length;
            confirmed = false;
        }
        int ports = dedicated.effectChannels();
        int[][] levels = new int[ports][];
        int[] trims = new int[ports];
        boolean[] mute = new boolean[ports];
        ChannelMix.Effective mix = n == 12 ? curve.mix.effective(curve.levels, curve.preamp) : null;
        for (int ch = 0; ch < ports; ch++) {
            levels[ch] = mix == null ? curve.levels : mix.levels(ch);
            trims[ch] = mix == null ? curve.trim() : mix.trim(ch);
            mute[ch] = mix != null && mix.muted(ch);
        }
        // The disabled insert already identifies our mixer. Finish the handoff before enabling it.
        if (n == 2 && !routedStereo) bypass.update(dedicated.id());
        boolean spatialized = routedStereo || n == 12;
        bluetooth = direct == 0 && Playback.bluetooth(dedicated.id(), spatialized, uid, id);
        int layout = bluetooth && spatialized && spatial.hasRenderer() ? n : 0;
        int appliedWidth = bluetooth ? (n == 2 ? wirelessWidth : 0) : width;
        dedicated.apply(levels, trims, mute, appliedWidth, bass);
        if (bluetoothLayout != layout || (!confirmed && bluetooth))
            android.util.Log.i("AtmosRoot", "A2DP=" + bluetooth + " renderer channels=" + layout
                    + " surround=" + appliedWidth);
        bluetoothLayout = layout;
        long now = android.os.SystemClock.elapsedRealtime();
        if (n != ChannelMix.CHANNELS) {
            codec = "";
            codecPid = 0;
        } else if (player.pid != codecPid || now - codecTime >= 1500) {
            codec = Playback.codec(player.pid);
            codecPid = player.pid;
            codecTime = now;
        }
        return session;
    }

    @Override public void close() {
        paused.close();
        clearActive();
    }

    private void clearActive() {
        bluetooth = false;
        bluetoothLayout = 0;
        activeTrack = null;
        if (dedicated != null) dedicated.close();
        bypass.close();
        dedicated = null;
        confirmed = false;
        session = owner = bands = count = codecPid = 0;
        codec = "";
    }
}
