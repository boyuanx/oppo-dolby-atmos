import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Process;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.UUID;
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
        if (Process.myUid() != 2000 || !Build.HARDWARE.startsWith("ranchu") || args.length != 0)
            throw new IllegalArgumentException("RoomLab shell required");
        String uid = single(Pattern.compile("package:local[.]audio[.]roomlab uid:([0-9]+)"),
                "cmd", "package", "list", "packages", "-U", "local.audio.roomlab");
        String track = single(Pattern.compile(" +[0-9]+ +yes +[0-9]+/ *([0-9]+ +[0-9]+)"
                + " +[0-9]+ +A +[^ ]+ +[^ ]+ +0002D63F +48000 .*"),
                "dumpsys", "media.audio_flinger");
        String[] fields = track.split(" +");
        if (!uid.equals(fields[0]) || Integer.parseInt(fields[1]) <= 0)
            throw new IllegalStateException("Expected the active RoomLab session");
        UUID type = UUID.fromString("779c2e00-befa-4cd6-aa01-41efab51c931");
        UUID impl = UUID.fromString("779c2e01-befa-4cd6-aa01-41efab51c931");
        AudioEffect effect = AudioEffect.class.getConstructor(UUID.class, UUID.class, int.class, int.class)
                .newInstance(type, impl, 0, Integer.parseInt(fields[1]));
        try {
            if (!effect.hasControl() || !impl.equals(effect.getDescriptor().uuid)
                    || effect.setEnabled(true) != AudioEffect.SUCCESS)
                throw new IllegalStateException("Session insert unavailable");
            System.out.println("Studio enabled");
            Thread.sleep(6500);
        } finally {
            effect.release();
        }
    }
}
