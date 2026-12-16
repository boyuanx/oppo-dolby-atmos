package local.audio.atmos;

import java.io.BufferedReader;
import java.io.StringReader;

final class StereoBypassTest {
    private static void expect(int id, String dump) throws Exception {
        int actual = StereoBypass.find(new BufferedReader(new StringReader(dump)), 73);
        if (actual != id) throw new AssertionError(actual + " != " + id);
    }

    public static void main(String[] args) throws Exception {
        String mixer = "Output thread 0x0, type 0 (MIXER):\n    activeTracks:1 configEvents:0 standby:no\n";
        String studio = "\tEffect ID 73:\n\t\t- name: Atmos EQ Studio\n\tEffect ID 73 HAL dump:\n";
        String oppo = "\tEffect ID 19:\n\t\t- name: OplusAudioX\n";
        expect(19, mixer + studio + oppo);
        expect(19, mixer + oppo + studio);
        expect(-1, mixer + studio + mixer + oppo);
        expect(-1, mixer.replace("MIXER", "SPATIALIZER") + studio + oppo);
        expect(-1, mixer.replace("Tracks:1", "Tracks:0") + studio + oppo);
        expect(-1, mixer.replace("Tracks:1", "Tracks:2") + studio + oppo);
        expect(-1, mixer + studio + "  Local log:\n" + oppo);
        expect(-1, mixer + studio.replace("73", "734") + oppo);
        expect(-1, mixer + studio + oppo.replace("AudioX", "Audio"));
        System.out.println("Stereo bypass routing tests passed");
    }
}
