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
        int failedEnables;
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
            if (enabled && failedEnables > 0) {
                failedEnables--;
                return false;
            }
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

        // 5. A stuck Atmos route gets one refresh, re-armed only by a spatialized route.
        FakeBackend b5 = new FakeBackend(true, false);
        SystemAudioManager m5 = new SystemAudioManager(b5);
        m5.sync(true, 0);
        check(m5.recoverAtmos(1000), "bounce succeeds when enabled");
        check(b5.setSpatCalls == 2 && Boolean.TRUE.equals(b5.spatializer), "bounced off then on");
        for (long now = 5000; now < 200000; now += 2500) {
            m5.sync(true, now);
            check(!m5.recoverAtmos(now), "one attempt per stuck route");
        }
        check(b5.setSpatCalls == 2, "no repeated toggling");
        m5.spatialized();
        check(m5.recoverAtmos(200000), "working route re-arms recovery");
        m5.spatialized();
        check(!m5.recoverAtmos(205000), "cooldown still applies");
        check(b5.setSpatCalls == 4 && Boolean.TRUE.equals(b5.spatializer), "one refresh per stuck route");
        m5.close();
        check(Boolean.TRUE.equals(b5.spatializer), "priorSpatializer preserved on close");

        // 6. Do not bounce when spatializer is off or unavailable.
        FakeBackend b6 = new FakeBackend(false, false);
        b6.allowSetSpatializer = false;
        SystemAudioManager m6 = new SystemAudioManager(b6);
        m6.sync(true, 0);
        check(!m6.recoverAtmos(1000), "no bounce when disabled");
        b6.spatializer = null;
        check(!m6.recoverAtmos(20000), "no bounce when unavailable");
        check(b6.setSpatCalls == 1, "only the managed enable was attempted");
        // Neither those nor a rejected write uses up the attempt.
        b6.spatializer = true;
        check(!m6.recoverAtmos(21000), "disable rejected");
        b6.allowSetSpatializer = true;
        check(!m6.recoverAtmos(22000), "respect failed write cooldown");
        check(m6.recoverAtmos(37000), "retry after rejected write");

        FakeBackend untouched = new FakeBackend(true, false);
        SystemAudioManager off5 = new SystemAudioManager(untouched);
        off5.sync(false, 0);
        check(!off5.recoverAtmos(1000) && untouched.setSpatCalls == 0, "never toggle unless managing");

        // An interrupted refresh must be repaired even after management is turned off.
        FakeBackend retry = new FakeBackend(true, false);
        SystemAudioManager unmanaged = new SystemAudioManager(retry);
        unmanaged.sync(true, 0);
        retry.failedEnables = 1;
        check(!unmanaged.recoverAtmos(1000) && !retry.spatializer, "simulate interrupted bounce");
        retry.failedEnables = 1;
        unmanaged.sync(false, 2000);
        check(!retry.spatializer, "restore rejected while turning management off");
        check(unmanaged.recoverAtmos(3000) && retry.spatializer && retry.setSpatCalls == 4,
                "pending restore ignores the management gate without a second disable");
        check(!unmanaged.recoverAtmos(60000) && retry.setSpatCalls == 4, "then stay out of the way");
        unmanaged.sync(true, 61000);
        retry.failedEnables = 1;
        unmanaged.recoverAtmos(62000);
        unmanaged.sync(true, 63000);
        check(retry.spatializer, "next scan repairs an interrupted refresh");
        check(!unmanaged.recoverAtmos(90000), "interrupted refresh used the attempt");
        unmanaged.spatialized();
        retry.failedEnables = 1;
        unmanaged.recoverAtmos(91000);
        unmanaged.close();
        check(retry.spatializer, "close repairs interrupted bounce");

        FakeBackend off = new FakeBackend(false, false);
        SystemAudioManager managed = new SystemAudioManager(off);
        managed.sync(true, 0);
        off.failedEnables = 1;
        managed.recoverAtmos(1000);
        managed.sync(false, 2000);
        check(!off.spatializer, "restore original off state after failed bounce");

        // OReality management must continue even while spatializer repair keeps failing.
        FakeBackend adopted = new FakeBackend(true, true);
        SystemAudioManager handoff = new SystemAudioManager(adopted);
        handoff.sync(true, 0);
        adopted.failedEnables = 2;
        handoff.recoverAtmos(1000);
        adopted.orealityEnabled = true;
        handoff.sync(true, 3000);
        check(handoff.isHoldingOReality(), "manage OReality independently of spatializer repair");
        handoff.close();
        check(adopted.orealityEnabled && adopted.spatializer, "restore both after interrupted handoff");

        FakeBackend original = new FakeBackend(false, true);
        SystemAudioManager restoring = new SystemAudioManager(original);
        restoring.sync(true, 0);
        original.allowSetSpatializer = false;
        restoring.sync(false, 1000);
        original.allowSetSpatializer = true;
        restoring.sync(false, 2000);
        check(!original.spatializer && original.restoreCalls == 1, "retry only the failed off restore");

        restoring.sync(true, 3000);
        original.allowSetSpatializer = false;
        restoring.sync(false, 4000);
        original.allowSetSpatializer = true;
        int writes = original.setSpatCalls;
        restoring.sync(true, 5000);
        check(original.setSpatCalls == writes, "resume management without a needless toggle");
        restoring.close();
        check(!original.spatializer, "retain original off preference across failed restore");

        FakeBackend headphones = new FakeBackend(true, false);
        SystemAudioManager stereo = new SystemAudioManager(headphones);
        stereo.recoverStereo("track", false, 0);
        check(!stereo.recoverStereo("track", false, 3000), "respect unmanaged stereo");
        stereo.sync(true, 3100);
        check(!stereo.recoverStereo("track", false, 3200), "wait for headphone routing");
        check(!stereo.recoverStereo("next", false, 5500), "new track starts a fresh wait");
        check(!stereo.recoverStereo(null, false, 8000), "ineligible scan cancels wait");
        check(!stereo.recoverStereo("next", false, 8100), "require consecutive observations");
        check(!stereo.recoverStereo("next", false, 9600), "allow normal route transition");
        check(stereo.recoverStereo("next", false, 11100), "recover stuck headphone mixer");
        check(!stereo.recoverStereo("next", false, 30000)
                && !stereo.recoverStereo("another", false, 35000)
                && !stereo.recoverStereo("another", false, 38000), "no loop on unsupported output");
        check(headphones.setSpatCalls == 2 && headphones.spatializer, "one complete refresh");
        check(!stereo.recoverStereo(null, true, 39000), "never disturb working route");
        stereo.recoverStereo("later", false, 41000);
        headphones.spatializer = null;
        check(!stereo.recoverStereo("later", false, 44000), "wait for service");
        headphones.spatializer = true;
        headphones.allowSetSpatializer = false;
        check(!stereo.recoverStereo("later", false, 45000), "disable rejected");
        headphones.allowSetSpatializer = true;
        check(!stereo.recoverStereo("later", false, 48000), "respect failed write cooldown");
        check(stereo.recoverStereo("later", false, 60000), "retry after transient failure");
        stereo.close();

        System.out.println("System audio tests passed");
    }
}
