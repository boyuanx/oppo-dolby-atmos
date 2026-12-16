package local.audio.atmos;

import android.os.Build;
import android.os.Process;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Disposable emulator only. Attach Studio to the verified RoomLab test session. */
public final class SessionLab {
    private static String single(Pattern pattern, String... command) throws Exception {
        java.lang.Process child = new ProcessBuilder(command).start();
        String value = null;
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(child.getInputStream()))) {
            for (String line; (line = lines.readLine()) != null;) {
                Matcher match = pattern.matcher(line);
                if (!match.matches()) continue;
                if (value != null) throw new IllegalStateException("Ambiguous RoomLab selection");
                value = match.group(1);
            }
            if (child.waitFor() != 0 || value == null)
                throw new IllegalStateException("No RoomLab match");
            return value;
        } finally {
            child.destroy();
        }
    }

    public static void main(String[] args) {
        try {
            attach(args);
        } catch (Exception error) {
            System.err.println("SessionLab declined playback (" + error.getMessage() + ")");
            System.exit(1);
        }
    }

    private static void attach(String[] args) throws Exception {
        boolean edits = args.length == 1 && args[0].equals("--edits");
        if (Process.myUid() != 2000 || !Build.HARDWARE.startsWith("ranchu")
                || (args.length != 0 && !edits))
            throw new IllegalArgumentException("RoomLab shell required");
        String uid = single(Pattern.compile("package:local[.]audio[.]roomlab uid:([0-9]+)"),
                "cmd", "package", "list", "packages", "-U", "local.audio.roomlab");
        String track = single(Pattern.compile(" +[0-9]+ +yes +[0-9]+/ *([0-9]+ +[0-9]+)"
                + " +[0-9]+ +A +[^ ]+ +[^ ]+ +0002D63F +48000 .*"),
                "dumpsys", "media.audio_flinger");
        String[] fields = track.split(" +");
        if (!uid.equals(fields[0]) || Integer.parseInt(fields[1]) <= 0)
            throw new IllegalStateException("Expected the active RoomLab session");
        try (DedicatedEffect effect = new DedicatedEffect(Integer.parseInt(fields[1]), 12)) {
            int[] trims = new int[12];
            boolean[] mute = new boolean[12];
            effect.apply(new int[12][5], trims, mute, 0, 0);
            System.out.println("Studio enabled");
            if (!edits) {
                Thread.sleep(6500);
                return;
            }

            int before = effect.blocks();
            Thread.sleep(750);
            int[][] advanced = new int[12][10];
            advanced[0][3] = -300;
            effect.apply(advanced, trims, mute, 0, 0);
            Thread.sleep(750);
            int[][] pro = new int[12][31];
            pro[1][11] = -600;
            // Keep the front-left marker free of filters for the gain check.
            trims[0] = -600;
            effect.apply(pro, trims, mute, 0, 0);
            Thread.sleep(2500);
            int after = effect.blocks();
            if (after <= before) throw new IllegalStateException("Studio stalled");
            System.out.println("Studio edits processed across " + (after-before) + " blocks");
            effect.apply(new int[12][5], new int[12], mute, 0, 0);
            Thread.sleep(2500);
        }
    }
}
