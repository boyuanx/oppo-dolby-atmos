package local.audio.atmos;

import android.media.audiofx.AudioEffect;

final class SystemAudioTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static final class FakeBackend implements SystemAudioManager.Backend {
        Boolean spatializer;
        boolean orealityEnabled;
        boolean orealityAvailable = true;
        boolean allowSetSpatializer = true;
        int setSpatCalls, disableCalls, restoreCalls;
        Boolean lastRestoreArg;

        FakeBackend(Boolean spatializer, boolean orealityEnabled) {
            this.spatializer = spatializer;
            this.orealityEnabled = orealityEnabled;
        }

        @Override public Boolean isSpatializerEnabled() { return spatializer; }

        @Override public boolean setSpatializerEnabled(boolean enabled) {
            setSpatCalls++;
            if (!allowSetSpatializer) return false;
            spatializer = enabled;
            return true;
        }

        @Override public SystemAudioManager.ORealityState disableOReality() {
            disableCalls++;
            if (!orealityAvailable) return SystemAudioManager.ORealityState.UNAVAILABLE;
            if (!orealityEnabled) return SystemAudioManager.ORealityState.ALREADY_OFF;
            orealityEnabled = false;
            return SystemAudioManager.ORealityState.DISABLED_BY_US;
        }

        @Override public boolean adoptOReality(AudioEffect effect) { return false; }

        @Override public boolean isORealityDisabled() {
            return orealityAvailable && !orealityEnabled;
        }

        @Override public boolean restoreOReality(boolean reenable) {
            restoreCalls++;
            lastRestoreArg = reenable;
            if (reenable) orealityEnabled = true;
            return true;
        }

        @Override public void log(String message) { }
    }

    public static void main(String[] args) {
        // 1. Both initially off/on -> enforce spatializer ON & OReality OFF, re-enforce drift, restore cleanly.
        FakeBackend b = new FakeBackend(false, true);
        SystemAudioManager m = new SystemAudioManager(b);
        m.sync(true, 1000);
        check(m.isManaging() && m.isHoldingOReality(), "managing");
        check(Boolean.TRUE.equals(b.spatializer) && !b.orealityEnabled, "enforced");
        check(b.setSpatCalls == 1 && b.disableCalls == 1, "initial calls");

        // Rate-limited before 2000ms.
        b.spatializer = false;
        b.orealityEnabled = true;
        m.sync(true, 2500);
        check(!b.spatializer && b.orealityEnabled, "rate limited");

        // Re-enforces drift after 2000ms.
        m.sync(true, 3000);
        check(Boolean.TRUE.equals(b.spatializer) && !b.orealityEnabled, "drift corrected");
        check(b.setSpatCalls == 2 && b.disableCalls == 2, "drift calls");

        // Disable restores exact prior state (spatializer=false, OReality=true).
        m.sync(false, 4000);
        check(!m.isManaging() && !m.isHoldingOReality(), "stopped managing");
        check(Boolean.FALSE.equals(b.spatializer) && b.orealityEnabled, "restored prior");
        check(b.restoreCalls == 1 && Boolean.TRUE.equals(b.lastRestoreArg), "restore arg true");

        // 2. Spatializer already ON, OReality already OFF -> restore must leave them as-is.
        FakeBackend b2 = new FakeBackend(true, false);
        SystemAudioManager m2 = new SystemAudioManager(b2);
        m2.sync(true, 0);
        check(b2.setSpatCalls == 0, "no unnecessary spat write");
        check(m2.isHoldingOReality(), "holds already-off OReality");
        b2.orealityEnabled = true;
        m2.sync(true, 2500);
        check(!b2.orealityEnabled, "re-disabled drift");
        m2.close();
        check(Boolean.TRUE.equals(b2.spatializer) && !b2.orealityEnabled, "kept prior off/on");
        check(Boolean.FALSE.equals(b2.lastRestoreArg), "restore arg false");

        // 3. Unavailable spatializer / OReality does not crash and snapshots once available.
        FakeBackend b3 = new FakeBackend(null, true);
        b3.orealityAvailable = false;
        SystemAudioManager m3 = new SystemAudioManager(b3);
        m3.sync(true, 0);
        check(m3.isManaging() && !m3.isHoldingOReality(), "graceful unavailable");
        b3.spatializer = false;
        b3.orealityAvailable = true;
        m3.sync(true, 2000);
        check(Boolean.TRUE.equals(b3.spatializer) && !b3.orealityEnabled && m3.isHoldingOReality(), "late enforce");
        m3.close();
        check(Boolean.FALSE.equals(b3.spatializer) && b3.orealityEnabled, "late restore");

        // 4. Failed setSpatializerEnabled(true) must NOT later force spatializer OFF on restore.
        FakeBackend b4 = new FakeBackend(false, false);
        b4.allowSetSpatializer = false;
        SystemAudioManager m4 = new SystemAudioManager(b4);
        m4.sync(true, 0);
        check(b4.setSpatCalls == 1 && Boolean.FALSE.equals(b4.spatializer), "initial failed write");
        b4.spatializer = true; // User manually enabled it externally.
        m4.close();
        check(b4.setSpatCalls == 1 && Boolean.TRUE.equals(b4.spatializer), "did not override manual enable");

        // 5. Stale spatializer bounce cycles true -> false -> true with 15s cooldown.
        FakeBackend b5 = new FakeBackend(true, false);
        SystemAudioManager m5 = new SystemAudioManager(b5);
        m5.sync(true, 0);
        check(m5.recoverStaleSpatializer(1000), "bounce succeeds when enabled");
        check(b5.setSpatCalls == 2 && Boolean.TRUE.equals(b5.spatializer), "bounced off then on");
        check(!m5.recoverStaleSpatializer(5000), "cooldown suppresses rapid bounce");
        check(b5.setSpatCalls == 2, "no extra calls during cooldown");
        check(m5.recoverStaleSpatializer(16000), "bounce allowed after cooldown");
        check(b5.setSpatCalls == 4 && Boolean.TRUE.equals(b5.spatializer), "bounced again after cooldown");
        m5.close();
        check(Boolean.TRUE.equals(b5.spatializer), "priorSpatializer preserved on close");

        // 6. Do not bounce when spatializer is off or unavailable.
        FakeBackend b6 = new FakeBackend(false, false);
        SystemAudioManager m6 = new SystemAudioManager(b6);
        check(!m6.recoverStaleSpatializer(1000), "no bounce when disabled");
        check(b6.setSpatCalls == 0, "no calls when disabled");
        b6.spatializer = null;
        check(!m6.recoverStaleSpatializer(20000), "no bounce when unavailable");
        check(b6.setSpatCalls == 0, "no calls when unavailable");

        System.out.println("System audio tests passed");
    }
}
