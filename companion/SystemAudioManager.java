package local.audio.atmos;

import android.media.audiofx.AudioEffect;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.UUID;

/** Enforces Android Spatial Audio and bypasses ColorOS OReality while enabled inside RootEngine. */
final class SystemAudioManager implements AutoCloseable {
    private static final UUID OPPO = UUID.fromString("41f6c0f4-5d8f-11ec-bf63-0242ac130002");
    private static final long CHECK_INTERVAL_MS = 2000L;
    private static final long SPATIALIZER_BOUNCE_COOLDOWN_MS = 15000L;

    enum ORealityState { UNAVAILABLE, ALREADY_OFF, DISABLED_BY_US, FAILED }

    interface Backend {
        Boolean isSpatializerEnabled();
        boolean setSpatializerEnabled(boolean enabled);
        ORealityState disableOReality();
        boolean adoptOReality(AudioEffect effect);
        boolean isORealityDisabled();
        boolean restoreOReality(boolean reenable);
        void log(String message);
        default void pauseMs(long ms) {}
    }

    private final Backend backend;
    private boolean managing, spatializerSnapshotted, priorSpatializer, spatializerChangedByUs;
    private boolean orealitySnapshotted, priorOReality, holdingOReality;
    private Boolean pendingSpatializer;
    private long nextCheckMs, nextBounceMs;
    private String mixerTrack;
    private long mixerSince;
    private boolean stereoRefreshAttempted, atmosRefreshAttempted;

    SystemAudioManager() {
        this(new AndroidBackend());
    }

    SystemAudioManager(Backend backend) {
        this.backend = backend;
    }

    boolean isManaging() { return managing; }

    boolean isHoldingOReality() {
        return managing && holdingOReality && backend.isORealityDisabled();
    }

    void adoptOReality(AudioEffect effect) {
        if (effect == null) return;
        if (backend.adoptOReality(effect)) {
            orealitySnapshotted = true;
            priorOReality = true;
            holdingOReality = true;
        }
    }

    void sync(boolean enable) {
        sync(enable, SystemClock.elapsedRealtime());
    }

    void sync(boolean enable, long nowMs) {
        if (!enable) {
            mixerTrack = null;
            stereoRefreshAttempted = atmosRefreshAttempted = false;
            if (managing) restore();
            else retrySpatializer();
            return;
        }
        // Resume ownership of a failed off restore without toggling the output twice.
        if (!managing && Boolean.FALSE.equals(pendingSpatializer)) {
            spatializerSnapshotted = spatializerChangedByUs = true;
            priorSpatializer = false;
            pendingSpatializer = null;
        }
        // Never snapshot an interrupted bounce as the user's preference. OReality
        // may already have been handed to us and still needs independent management.
        boolean repaired = retrySpatializer();
        boolean starting = !managing;
        if (!starting && nowMs < nextCheckMs) return;
        managing = true;
        nextCheckMs = nowMs + CHECK_INTERVAL_MS;
        Boolean spat = repaired ? backend.isSpatializerEnabled() : null;
        if (spat != null) {
            if (!spatializerSnapshotted) {
                spatializerSnapshotted = true;
                priorSpatializer = spat;
            }
            if (!spat && backend.setSpatializerEnabled(true)) {
                spatializerChangedByUs = true;
            }
        }
        if (!holdingOReality || !backend.isORealityDisabled()) {
            enforceOReality();
        }
        if (starting) {
            backend.log("System audio managed (priorSpatializer="
                    + (spatializerSnapshotted ? priorSpatializer : "unknown")
                    + ", priorOReality="
                    + (orealitySnapshotted ? priorOReality : "unknown") + ")");
        }
    }

    // ColorOS can leave a headphone track on the mixer after the audio service
    // restarts, even with Spatial enabled. Allow a normal handoff to settle first.
    boolean recoverStereo(String candidate, boolean routed, long nowMs) {
        if (routed) stereoRefreshAttempted = false;
        if (!managing || routed || candidate == null || stereoRefreshAttempted) {
            mixerTrack = null;
            return false;
        }
        if (!candidate.equals(mixerTrack)) {
            mixerTrack = candidate;
            mixerSince = nowMs;
            return false;
        }
        if (nowMs - mixerSince < CHECK_INTERVAL_MS || nowMs < nextBounceMs
                || pendingSpatializer != null) return false;
        // Consume the attempt only after the off transition. A failed query or
        // rejected write during service startup must not strand this route.
        boolean restored = bounceSpatializer(nowMs);
        stereoRefreshAttempted = restored || pendingSpatializer != null;
        return restored;
    }

    boolean recoverAtmos() {
        return recoverAtmos(SystemClock.elapsedRealtime());
    }

    // Decoded 7.1.4 is playing outside the spatializer. Try once, then leave the
    // route alone until a spatialized one shows that the output works again.
    boolean recoverAtmos(long nowMs) {
        // Repair an interrupted refresh whatever the setting. Spatial Audio must not stay off.
        if (pendingSpatializer != null) return pendingSpatializer && retrySpatializer();
        if (!managing || atmosRefreshAttempted) return false;
        boolean restored = bounceSpatializer(nowMs);
        atmosRefreshAttempted = restored || pendingSpatializer != null;
        return restored;
    }

    void spatialized() { atmosRefreshAttempted = false; }

    private boolean bounceSpatializer(long nowMs) {
        if (nowMs < nextBounceMs) return false;
        if (!Boolean.TRUE.equals(backend.isSpatializerEnabled())) return false;
        nextBounceMs = nowMs + SPATIALIZER_BOUNCE_COOLDOWN_MS;
        if (!backend.setSpatializerEnabled(false)) return false;
        pendingSpatializer = true;
        backend.pauseMs(60);
        boolean ok = retrySpatializer();
        backend.log("Bounced stale spatializer output (re-enabled=" + ok + ")");
        return ok;
    }

    private void enforceOReality() {
        ORealityState state = backend.disableOReality();
        if (state == ORealityState.DISABLED_BY_US) {
            if (!orealitySnapshotted) {
                orealitySnapshotted = true;
                priorOReality = true;
            }
            holdingOReality = true;
        } else if (state == ORealityState.ALREADY_OFF) {
            if (!orealitySnapshotted) {
                orealitySnapshotted = true;
                priorOReality = false;
            }
            holdingOReality = true;
        } else {
            holdingOReality = false;
        }
    }

    private boolean retrySpatializer() {
        if (pendingSpatializer == null) return true;
        if (!backend.setSpatializerEnabled(pendingSpatializer)) return false;
        pendingSpatializer = null;
        return true;
    }

    private void restore() {
        boolean restoreSpat = spatializerSnapshotted && !priorSpatializer && spatializerChangedByUs;
        boolean restoreOR = orealitySnapshotted && priorOReality;
        boolean orOk = backend.restoreOReality(restoreOR);
        if (restoreSpat) pendingSpatializer = false;
        Boolean target = pendingSpatializer;
        boolean spatOk = retrySpatializer();
        backend.log("System audio restored (spatializer="
                + (target == null ? "unchanged" : !spatOk ? "failed" : target ? "on" : "off")
                + ", oreality="
                + (restoreOR ? (orOk ? "on" : "failed") : "unchanged") + ")");
        managing = false;
        spatializerSnapshotted = priorSpatializer = spatializerChangedByUs = false;
        orealitySnapshotted = priorOReality = holdingOReality = false;
        nextCheckMs = 0L;
    }

    @Override public void close() {
        if (managing) restore();
        else retrySpatializer();
    }

    private static final class AndroidBackend implements Backend {
        private AudioEffect held;

        private Object audioService() throws ReflectiveOperationException {
            Method lookup = Class.forName("android.os.ServiceManager")
                    .getMethod("checkService", String.class);
            IBinder binder = (IBinder) lookup.invoke(null, "audio");
            if (binder == null) return null;
            return Class.forName("android.media.IAudioService$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
        }

        @Override public Boolean isSpatializerEnabled() {
            try {
                Object proxy = audioService();
                if (proxy == null) return null;
                return (Boolean) Class.forName("android.media.IAudioService")
                        .getMethod("isSpatializerEnabled").invoke(proxy);
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.w("AtmosRoot", "Could not query spatializer state", e);
                return null;
            }
        }

        @Override public boolean setSpatializerEnabled(boolean enabled) {
            try {
                Object proxy = audioService();
                if (proxy == null) return false;
                Class.forName("android.media.IAudioService")
                        .getMethod("setSpatializerEnabled", boolean.class).invoke(proxy, enabled);
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.w("AtmosRoot", "Could not set spatializer enabled=" + enabled, e);
                return false;
            }
        }

        @Override public boolean adoptOReality(AudioEffect effect) {
            if (held != null) {
                try { held.release(); } catch (RuntimeException ignored) { }
                held = null;
            }
            try {
                if (effect.hasControl() && !effect.getEnabled()) {
                    held = effect;
                    return true;
                }
            } catch (RuntimeException ignored) { }
            try { effect.release(); } catch (RuntimeException ignored) { }
            return false;
        }

        @Override public ORealityState disableOReality() {
            if (held != null) {
                try {
                    if (held.hasControl()) {
                        if (!held.getEnabled()) return ORealityState.ALREADY_OFF;
                        return held.setEnabled(false) == AudioEffect.SUCCESS
                                ? ORealityState.DISABLED_BY_US : ORealityState.FAILED;
                    }
                } catch (RuntimeException e) {
                    Log.w("AtmosRoot", "Stale OplusAudioX handle, recreating", e);
                }
                try { held.release(); } catch (RuntimeException ignored) { }
                held = null;
            }
            try {
                AudioEffect effect = AudioEffect.class
                        .getConstructor(UUID.class, UUID.class, int.class, int.class)
                        .newInstance(OPPO, OPPO, 2, 0);
                boolean keep = false;
                try {
                    AudioEffect.Descriptor d = effect.getDescriptor();
                    if (d == null || !OPPO.equals(d.type) || !OPPO.equals(d.uuid)
                            || !"OplusAudioX".equals(d.name)
                            || !"Oplus Holdings Corp.".equals(d.implementor)) {
                        return ORealityState.UNAVAILABLE;
                    }
                    if (!effect.hasControl()) return ORealityState.FAILED;
                    if (!effect.getEnabled()) {
                        keep = true;
                        return ORealityState.ALREADY_OFF;
                    }
                    if (effect.setEnabled(false) != AudioEffect.SUCCESS) return ORealityState.FAILED;
                    keep = true;
                    return ORealityState.DISABLED_BY_US;
                } finally {
                    if (keep) held = effect;
                    else {
                        try { effect.release(); } catch (RuntimeException ignored) { }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.w("AtmosRoot", "Could not bypass OplusAudioX", e);
                return ORealityState.UNAVAILABLE;
            }
        }

        @Override public boolean isORealityDisabled() {
            try {
                return held != null && held.hasControl() && !held.getEnabled();
            } catch (RuntimeException e) {
                return false;
            }
        }

        @Override public boolean restoreOReality(boolean reenable) {
            AudioEffect effect = held;
            held = null;
            if (effect == null) return !reenable;
            boolean ok = !reenable;
            try {
                if (reenable && effect.hasControl()) {
                    ok = effect.getEnabled() || effect.setEnabled(true) == AudioEffect.SUCCESS;
                    if (!ok) Log.w("AtmosRoot", "Could not restore OplusAudioX");
                }
            } catch (RuntimeException e) {
                Log.w("AtmosRoot", "OplusAudioX disconnected during restore", e);
            } finally {
                try { effect.release(); } catch (RuntimeException ignored) { }
            }
            return ok;
        }

        @Override public void log(String message) {
            Log.i("AtmosRoot", message);
        }

        @Override public void pauseMs(long ms) {
            SystemClock.sleep(ms);
        }
    }
}
