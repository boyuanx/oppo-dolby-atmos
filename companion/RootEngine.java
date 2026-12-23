package local.audio.atmos;

import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;

/** app_process entry point. Owns exactly one active effect and only reads its private pipe. */
public final class RootEngine implements AutoCloseable {
    static final int VERSION = 0x45510014;
    static final int PROFILE_ONLY = 1;
    static final int OPEN_SOUND_EFFECTS = 2;
    static final int READ_METERS = 3;
    static final int READ_LIVE_EQ = 4;
    private final SpatialProfile spatial = new SpatialProfile();
    private final byte[] meterBuf = new byte[SpatialProfile.METER_BYTES];
    private final byte[] liveEqBuf = new byte[SpatialProfile.LIVE_EQ_METER_BYTES];
    private final StereoBypass bypass = new StereoBypass();
    private final SystemAudioManager systemAudio = new SystemAudioManager();
    private int session, count, bands, owner;
    private int pendingPid;
    // Survives release of a failed insert, only until this playback ends or changes.
    private int waitingUid, waitingSession;
    private final Playback.CodecPoll codec = new Playback.CodecPoll();
    private DedicatedEffect dedicated;
    private boolean retriedAttachment;
    private final ReadTolerance readTolerance = new ReadTolerance();
    // The last scan could not read playback state, as opposed to reading a different session.
    private boolean unreadable;
    private InsertIdentity activeInsert;
    private String activeTrack;
    private final PausedInsert paused = new PausedInsert();
    private int confirmedBands;
    private boolean routedStereo;
    private int bluetoothLayout;
    private int failedIeqLayout, appliedWidth, appliedBass;
    private boolean bluetooth;
    private RootCurve stereo, atmos;
    private final RootCurve flat = new RootCurve(new int[10], 0, new ChannelMix(10).encode());

    public static void main(String[] args) {
        if (android.os.Process.myUid() != 0 || args.length != 0) System.exit(1);
        int exit = 0;
        try (RootEngine engine = new RootEngine()) {
            engine.serve(new DataInputStream(System.in), new DataOutputStream(System.out));
        } catch (Exception failure) {
            android.util.Log.e("AtmosRoot", "Helper stopped", failure);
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
            if (mode == -1 || mode == 0) {
                if (dedicated != null) dedicated.fadeOut();
                return;
            }
            if (mode == READ_METERS || mode == READ_LIVE_EQ) {
                RootProtocol.Meters request = new RootProtocol.Meters(in, mode);
                int capabilities = spatial.adapterCapabilities();
                boolean liveEqSupported = request.liveEq && SpatialProfile.hasLiveEq(capabilities);
                byte[] sample = liveEqSupported ? liveEqBuf : meterBuf;
                boolean ok = spatial.readMeters(capabilities, request.levels, sample);
                request.reply(out, liveEqSupported, ok ? sample : null,
                        ok && request.levels && spatial.isSoftwareVolume(request.deviceType, request.address));
                out.flush();
                continue;
            }
            if (mode == OPEN_SOUND_EFFECTS) {
                boolean ok = false;
                try {
                    Process p = new ProcessBuilder("/system/bin/am", "start", "--user", "0",
                            "-a", "oplus.intent.action.settings.SPATIAL_AUDIO_MAIN").start();
                    boolean finished = p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
                    if (!finished) p.destroyForcibly();
                    ok = finished && p.exitValue() == 0;
                } catch (Exception e) {
                    android.util.Log.w("AtmosRoot", "Could not open ColorOS sound effects", e);
                }
                out.writeBoolean(ok);
                out.flush();
                continue;
            }
            if (mode == PROFILE_ONLY) {
                RootProtocol.Profile request = new RootProtocol.Profile(in);
                waitingUid = waitingSession = 0;
                closeEffect();
                systemAudio.sync(request.manageSystem);
                out.writeByte(spatial.apply(request.profile, request.lfe));
                out.flush();
                continue;
            }
            RootProtocol.Sync request = new RootProtocol.Sync(in, mode, stereo, atmos);
            int uid = request.uid, direct = request.direct;
            int wirelessWidth = request.wirelessWidth, bass = request.bass, stereoProfile = request.stereoProfile;
            boolean manageSystem = request.manageSystem;
            stereo = request.stereo;
            atmos = request.atmos;
            if (direct != 0) spatial.releaseRenderer();
            if (direct == 0 && manageSystem) systemAudio.adoptOReality(bypass.takeHeld());
            systemAudio.sync(direct == 0 && manageSystem);
            int result, blocks = 0;
            unreadable = false;
            try {
                result = sync(uid, direct, request.width, wirelessWidth, bass, stereoProfile, request.previous);
                if (result > 0 && dedicated != null) blocks = dedicated.blocks();
            } catch (DedicatedEffect.StartTimeout e) {
                waitingUid = owner;
                waitingSession = session;
                android.util.Log.w("AtmosRoot", "Studio start timed out, checking mixer before retry");
                result = Monitor.CHECKING;
            } catch (IOException e) {
                android.util.Log.w("AtmosRoot", "Playback state unreadable: " + e.getMessage());
                unreadable = true;
                result = Players.UNAVAILABLE;
            } catch (Exception e) {
                android.util.Log.w("AtmosRoot", "EQ update failed", e);
                result = Monitor.FAILED;
            }
            // A failed dump says nothing about the player. Keep a working insert briefly.
            // Zero blocks tells the client this scan confirmed nothing, so it rescans soon.
            boolean kept = readTolerance.keep(result == Players.UNAVAILABLE && unreadable,
                    uid == owner && (direct == 0 || direct == session) && dedicated != null && dedicated.live());
            if (kept) result = session;
            boolean headphones = !kept && result > 0 && count == 2 && bluetooth && direct == 0;
            boolean needsRenderer = headphones && !routedStereo && systemAudio.isManaging()
                    && SpatialProfile.validStereo(stereoProfile)
                    && SpatialProfile.isStereoRenderer(SpatialProfile.bluetoothHint(
                            2, spatial.adapterCapabilities(), stereoProfile, wirelessWidth, bass));
            if (systemAudio.recoverStereo(needsRenderer ? activeTrack : null,
                    headphones && routedStereo, android.os.SystemClock.elapsedRealtime())) {
                result = Monitor.CHECKING;
                blocks = 0;
            }
            if (result < 0) closeEffect();
            int sent = direct == 0 ? spatial.apply(request.profile, request.lfe, bluetoothLayout) : SpatialProfile.UNSET;
            if (result > 0 && count == 2 && stereoProfile != SpatialProfile.UNSET && !SpatialProfile.isStereoRenderer(bluetoothLayout))
                sent = SpatialProfile.UNAVAILABLE;
            // Keep the manual curve on a failed renderer. Continue probing without
            // toggling the insert flat on every retry. Restore flat on confirmed recovery.
            if (result > 0 && SpatialProfile.isStereoRenderer(bluetoothLayout)
                    && SpatialProfile.stereoIeq(stereoProfile) && sent != SpatialProfile.UNSET) {
                boolean failed = sent < SpatialProfile.UNSET;
                if (failed != (failedIeqLayout != 0)) {
                    failedIeqLayout = failed ? bluetoothLayout : 0;
                    try {
                        applyCurve(failed ? stereo : flat);
                        blocks = dedicated.blocks();
                    } catch (Exception failure) {
                        closeEffect();
                        result = Monitor.FAILED;
                        sent = SpatialProfile.FAILED;
                    }
                }
            }
            // IEQ fallback or restoration may have replaced the curve during this scan.
            boolean wasConfirmed = confirmedBands == bands;
            InsertIdentity recovery = confirmInsert(result, bands, blocks, activeInsert);
            if (!wasConfirmed && confirmedBands != 0)
                android.util.Log.i("AtmosRoot", "Processing bands=" + bands + " channels=" + count + " blocks=" + blocks);
            boolean tx = dedicated != null && (dedicated.txActive()
                    || SpatialProfile.postMobileActive(bluetoothLayout, sent));
            // The spatializer belongs to the output, independent of this player's insert.
            RootProtocol.writeReply(out, new RootBridge.Reply(result, count, blocks, recovery, tx,
                    dedicated != null && dedicated.txAdjustable(),
                    bluetooth && (!routedStereo && count == 2 || bluetoothLayout != 0),
                    result > 0 ? codec.name(pendingPid, activeTrack) : "", sent));
            out.flush();
            // Codec discovery is informational and can block on a service dump. The next reply carries it.
            if (result > 0 && count == ChannelMix.CHANNELS) Playback.pollCodec(codec, pendingPid, activeTrack);
        }
    }

    /** Keeps a live insert through two unreadable scans in a row. */
    static final class ReadTolerance {
        private int misses;

        boolean keep(boolean unreadable, boolean live) {
            misses = unreadable && live ? misses + 1 : 0;
            if (misses <= 2) return misses > 0;
            misses = 0;
            return false;
        }
    }

    static RootCurve readCurve(DataInputStream in, int mode, RootCurve previous) throws IOException {
        if (mode != 5 && mode != 10 && mode != 31) throw new IOException("Invalid band count or request");
        int[] values = new int[mode];
        for (int i = 0; i < mode; i++) values[i] = in.readShort();
        int preamp = in.readShort();
        String record = in.readUTF();
        // An exact match has already passed all curve and mix-record validation.
        if (previous != null && previous.settings.preamp == preamp
                && Arrays.equals(previous.settings.levels, values) && previous.record.equals(record))
            return previous;
        return new RootCurve(values, preamp, record);
    }

    static final class RootCurve {
        private final CurveSettings settings;
        private final String record;
        private Integer trim;
        private ChannelMix.Effective effective;

        private RootCurve(int[] levels, int preamp, String record) {
            settings = new CurveSettings(levels, preamp, record);
            this.record = record;
        }

        int trim() {
            if (trim == null) trim = settings.trim();
            return trim;
        }

        ChannelMix.Effective effective() {
            if (effective == null) effective = settings.mix.effective(settings.levels, settings.preamp);
            return effective;
        }
    }

    private int sync(int uid, int direct, int width, int wirelessWidth, int bass, int stereoProfile, InsertIdentity previous) throws Exception {
        Players.Result player = Playback.find(uid);
        // A2DP may still be draining the old session when the player reports
        // pause. Keep its insert through the tail, then recheck for a quick skip.
        if (player.session == 0 && dedicated != null && bluetooth && uid == owner && direct == 0) {
            android.os.SystemClock.sleep(80);
            try {
                Players.Result recheck = Playback.find(uid);
                if (recheck.session != Players.UNAVAILABLE) player = recheck;
            } catch (IOException unread) {
                // The first read already confirmed the pause.
            }
        }
        int id = player.session;
        if (id > 0 && uid == waitingUid && id == waitingSession && (direct == 0 || direct == id)
                && Playback.inStandby(uid, id)) return Monitor.CHECKING;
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
        if (id < 0) {
            unreadable = id == Players.UNAVAILABLE;
            return id;
        }
        if (direct != 0 && direct != id) return Players.UNAVAILABLE;
        int n = player.nativeChannels();
        if (n == 0) {
            if (player.unspatializedAtmos && direct == 0 && systemAudio.recoverAtmos())
                return Monitor.CHECKING;
            return Monitor.FAILED;
        }
        if (player.atmos || player.routedStereo) systemAudio.spatialized();
        if (session != id || owner != uid || count != n || routedStereo != player.routedStereo) {
            clearActive();
            dedicated = paused.take(track);
            if (dedicated == null) {
                if (!DedicatedEffect.available()) return Monitor.NO_ENGINE;
                boolean reclaim = previous != null && previous.matches(player, direct);
                try {
                    dedicated = new DedicatedEffect(id, n, player.routedStereo,
                            reclaim ? previous.id : 0, reclaim ? previous.ports : 0);
                } catch (InvocationTargetException failure) {
                    // One immediate retry per replacement helper. No settings have
                    // been sent yet. Both attempts use the same guarded constructor.
                    if (!reclaim || retriedAttachment || !DedicatedEffect.attachmentRejected(failure))
                        throw failure;
                    retriedAttachment = true;
                    android.util.Log.i("AtmosRoot", "Retrying Studio attachment immediately");
                    dedicated = new DedicatedEffect(id, n, player.routedStereo, previous.id, previous.ports);
                }
            }
            routedStereo = player.routedStereo;
            session = id;
            owner = uid;
            count = n;
        }
        activeTrack = track;
        // Identify the mixer before applying settings, including on a reclaimed insert.
        boolean spatialized = routedStereo || n == 12;
        StereoBypass.Probe probe = !spatialized && !systemAudio.isManaging()
                ? bypass.probe(dedicated.id()) : null;
        Players.Reclaim reclaim = dedicated.needsAdoption() ? new Players.Reclaim(android.os.Process.myPid()) : null;
        bluetooth = direct == 0 && Playback.bluetooth(dedicated.id(), spatialized, uid, id, probe, reclaim);
        if (reclaim != null) {
            if (!bluetooth) throw new IllegalStateException("Cannot verify exclusive Studio client");
            dedicated.adopt(reclaim.policyEnabled);
        }
        if (direct != 0 && probe != null) Playback.oppoOnMixer(probe);
        int layout = bluetooth && spatialized
                ? SpatialProfile.bluetoothHint(n, spatial.adapterCapabilities(), stereoProfile, wirelessWidth, bass) : 0;
        // Select on the detected session, before applying even the first block of settings.
        RootCurve curve = n == ChannelMix.CHANNELS ? atmos
                : SpatialProfile.isStereoRenderer(layout) && SpatialProfile.stereoIeq(stereoProfile) ? flat : stereo;
        if (n == 2 && !routedStereo) {
            if (systemAudio.isManaging()) bypass.close();
            else if (probe != null) {
                try {
                    bypass.update(dedicated.id(), probe);
                } catch (IOException blocked) {
                    // OplusAudioX is already off and only its tail is draining.
                    if (bypass.holding()) throw blocked;
                    // It may still be processing. Release Studio now, unlike an unreadable dump.
                    android.util.Log.w("AtmosRoot", "Stereo bypass failed: " + blocked.getMessage());
                    return Players.UNAVAILABLE;
                }
            }
        }
        // bt12 and bt13 own Mobile even on its IEQ fallback path. Clear the upstream
        // processor before sending that lease, and release it before switching back.
        boolean postMobile = SpatialProfile.postMobile(layout);
        boolean mobile = !postMobile && n == 2
                && (stereoProfile == SpatialProfile.UNSET || stereoProfile == SpatialProfile.MOBILE_IEQ)
                && spatial.prepareMobile(layout);
        appliedWidth = mobile ? (bluetooth ? wirelessWidth : width) : 0;
        appliedBass = mobile ? bass : 0;
        if (!SpatialProfile.sameRenderer(layout, failedIeqLayout)) failedIeqLayout = 0;
        applyCurve(failedIeqLayout == 0 ? curve : stereo);
        if (reclaim != null) android.util.Log.i("AtmosRoot", "Reclaimed active insert id=" + dedicated.id());
        if (bluetoothLayout != layout || (confirmedBands != bands && bluetooth))
            android.util.Log.i("AtmosRoot", "A2DP=" + bluetooth + " source channels=" + layout
                    + " surround=" + (postMobile ? wirelessWidth : appliedWidth)
                    + " bass=" + (postMobile ? bass : appliedBass)
                    + " adjustable=" + dedicated.txAdjustable());
        bluetoothLayout = layout;
        activeInsert = direct == 0 && bluetooth && player.reclaimTrack != null && dedicated.id() > 0
                ? new InsertIdentity(dedicated.id(), dedicated.effectChannels(), player.reclaimTrack) : null;
        pendingPid = player.pid;
        return session;
    }

    InsertIdentity confirmInsert(int result, int finalBands, int blocks, InsertIdentity insert) {
        if (result <= 0 || confirmedBands != finalBands) confirmedBands = 0;
        if (result > 0 && blocks > 0) confirmedBands = finalBands;
        return confirmedBands != 0 ? insert : null;
    }

    private void applyCurve(RootCurve curve) throws Exception {
        bands = curve.settings.hz.length;
        int ports = dedicated.effectChannels();
        int[][] levels = new int[ports][];
        int[] trims = new int[ports];
        boolean[] mute = new boolean[ports];
        ChannelMix.Effective mix = count == ChannelMix.CHANNELS ? curve.effective() : null;
        int stereoTrim = mix == null ? curve.trim() : 0;
        for (int ch = 0; ch < ports; ch++) {
            levels[ch] = mix == null ? curve.settings.levels : mix.levels(ch);
            trims[ch] = mix == null ? stereoTrim : mix.trim(ch);
            mute[ch] = mix != null && mix.muted(ch);
        }
        dedicated.apply(levels, trims, mute, appliedWidth, appliedBass);
    }

    private void closeEffect() {
        spatial.releaseRenderer();
        paused.close();
        clearActive();
    }

    @Override public void close() {
        closeEffect();
        systemAudio.close();
    }

    private void clearActive() {
        bluetooth = false;
        bluetoothLayout = failedIeqLayout = 0;
        activeTrack = null;
        if (dedicated != null) dedicated.close();
        bypass.close();
        dedicated = null;
        confirmedBands = 0;
        session = owner = bands = count = 0;
        codec.clear();
    }
}
