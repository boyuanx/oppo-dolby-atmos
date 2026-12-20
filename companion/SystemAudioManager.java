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
    private long nextCheckMs, nextBounceMs;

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
            if (managing) restore();
            return;
        }
        if (!managing) {
            managing = true;
            Boolean spat = backend.isSpatializerEnabled();
            if (spat != null) {
                spatializerSnapshotted = true;
                priorSpatializer = spat;
                if (!spat && backend.setSpatializerEnabled(true)) {
                    spatializerChangedByUs = true;
                }
            }
            if (!holdingOReality || !backend.isORealityDisabled()) enforceOReality();
            nextCheckMs = nowMs + CHECK_INTERVAL_MS;
            backend.log("System audio managed (priorSpatializer="
                    + (spatializerSnapshotted ? priorSpatializer : "unknown")
                    + ", priorOReality="
                    + (orealitySnapshotted ? priorOReality : "unknown") + ")");
            return;
        }
        if (nowMs < nextCheckMs) return;
        nextCheckMs = nowMs + CHECK_INTERVAL_MS;
        Boolean spat = backend.isSpatializerEnabled();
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
    }

    boolean recoverStaleSpatializer() {
        return recoverStaleSpatializer(SystemClock.elapsedRealtime());
    }

    boolean recoverStaleSpatializer(long nowMs) {
        if (nowMs < nextBounceMs) return false;
        if (!Boolean.TRUE.equals(backend.isSpatializerEnabled())) return false;
        nextBounceMs = nowMs + SPATIALIZER_BOUNCE_COOLDOWN_MS;
        if (!backend.setSpatializerEnabled(false)) return false;
        backend.pauseMs(60);
        boolean ok = backend.setSpatializerEnabled(true);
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

    private void restore() {
        boolean restoreSpat = spatializerSnapshotted && !priorSpatializer && spatializerChangedByUs;
        boolean restoreOR = orealitySnapshotted && priorOReality;
        boolean orOk = backend.restoreOReality(restoreOR);
        boolean spatOk = !restoreSpat || backend.setSpatializerEnabled(false);
        backend.log("System audio restored (spatializer="
                + (restoreSpat ? (spatOk ? "off" : "failed") : "unchanged")
                + ", oreality="
                + (restoreOR ? (orOk ? "on" : "failed") : "unchanged") + ")");
        managing = false;
        spatializerSnapshotted = priorSpatializer = spatializerChangedByUs = false;
        orealitySnapshotted = priorOReality = holdingOReality = false;
        nextCheckMs = 0L;
    }

    @Override public void close() {
        if (managing) restore();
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
