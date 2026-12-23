package local.audio.atmos;

import java.io.BufferedReader;
import java.io.StringReader;

final class StereoBypassTest {
    private static void expect(int id, String dump) throws Exception {
        expect(id, dump, -1);
    }

    private static void expect(int id, String dump, int idleId) throws Exception {
        int actual = StereoBypass.find(new BufferedReader(new StringReader(dump)), 73, idleId);
        if (actual != id) throw new AssertionError(actual + " != " + id);
    }

    public static void main(String[] args) throws Exception {
        String mixer = "Output thread 0x0, type 0 (MIXER):\n    activeTracks:1 configEvents:0 standby:no\n";
        String studio = "\tEffect ID 73:\n\t\t- name: Atmos EQ Studio\n\tEffect ID 73 HAL dump:\n";
        String oppo = "\tEffect ID 19:\n\t\t- name: OplusAudioX\n";
        String idle = oppo.replace("- name:", "00000   000   y   n   n   n\n\t\t- name:");
        expect(19, mixer + studio + idle, 19);
        expect(19, mixer + idle + studio, 19);
        expect(-1, mixer + studio + idle, 20);
        expect(-1, mixer + studio + idle.replace("   000 ", "   005 "), 19);
        expect(-1, mixer + studio + idle.replace("n   n   n", "n   y   n"), 19);
        expect(-1, mixer + studio + oppo, 19);
        expect(19, mixer + studio + oppo);
        expect(19, mixer + oppo + studio);
        expect(-1, mixer + studio + mixer + oppo);
        expect(-1, mixer.replace("MIXER", "SPATIALIZER") + studio + oppo);
        expect(-1, mixer.replace("Tracks:1", "Tracks:0") + studio + oppo);
        expect(-1, mixer.replace("Tracks:1", "Tracks:2") + studio + oppo);
        expect(-1, mixer + studio + "  Local log:\n" + oppo);
        expect(-1, mixer + studio.replace("73", "734") + oppo);
        expect(-1, mixer + studio + oppo.replace("AudioX", "Audio"));
        for (boolean disabled : new boolean[]{true, false}) {
            StereoBypass.Probe probe = new StereoBypass.Probe(73, -1);
            StereoBypass.read(new BufferedReader(new StringReader(mixer + studio
                    + (disabled ? idle : idle.replace("n   n   n", "n   y   n")))), probe);
            if (probe.result != 19 || probe.idle() != disabled) throw new AssertionError("Wrong OPPO state");
        }
        StereoBypass.Probe unknown = new StereoBypass.Probe(73, -1);
        StereoBypass.read(new BufferedReader(new StringReader(mixer + idle.replace("19", "20")
                + studio + oppo)), unknown);
        if (unknown.result != 20 || !unknown.idle()) throw new AssertionError("First OPPO insert decides");
        StereoBypass.ConfirmedOff off = new StereoBypass.ConfirmedOff();
        if (off.covers(73, 19, true, 0)) throw new AssertionError("Nothing confirmed yet");
        off.set(73, 19, 1000);
        if (!off.covers(73, 19, true, 15999)) throw new AssertionError("Recreated an effect already off");
        if (off.covers(73, 19, true, 16000) || off.covers(73, 19, false, 2000)
                || off.covers(73, 20, true, 2000) || off.covers(74, 19, true, 2000)
                || off.covers(73, -1, true, 2000)) throw new AssertionError("Missed a required recheck");
        off.clear();
        if (off.covers(73, 19, true, 2000)) throw new AssertionError("Kept a released pair");
        if (!"Studio + Dolby Mobile".equals(DedicatedEffect.displayImplementor("Atmos EQ + Dolby Mobile"))
                || !"Studio".equals(DedicatedEffect.displayImplementor("Atmos EQ Studio"))
                || DedicatedEffect.displayImplementor(null) != null)
            throw new AssertionError("Unexpected display implementor");
        System.out.println("Stereo bypass routing tests passed");
    }
}
