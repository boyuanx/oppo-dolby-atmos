package local.audio.atmos;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.*;

final class Playback {
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    static ScheduledFuture<?> schedule(Runnable task, long delayMs) {
        return timer.schedule(task, delayMs, TimeUnit.MILLISECONDS);
    }

    static String codec(int pid) {
        if (pid <= 0) return "";
        try {
            Process p = new ProcessBuilder("/system/bin/dumpsys", "-t", "1", "media.resource_manager").start();
            ScheduledFuture<?> timeout = timer.schedule(p::destroyForcibly, 1300, TimeUnit.MILLISECONDS);
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                return Players.codec(lines, pid);
            } finally {
                timeout.cancel(false);
                p.destroy();
            }
        } catch (IOException | SecurityException ignored) {
            return "";
        }
    }

    static int oppoOnMixer(int studioId, int idleId) throws IOException {
        return mixer(lines -> StereoBypass.find(lines, studioId, idleId));
    }

    static boolean bluetooth(int effectId, boolean spatial, int uid, int session) {
        try {
            return mixer(lines -> Players.bluetooth(lines, effectId, spatial, uid, session));
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    static boolean inStandby(int uid, int session) throws IOException {
        return mixer(lines -> Players.inStandby(lines, uid, session));
    }

    private interface MixerQuery<T> {
        T read(BufferedReader lines) throws IOException;
    }

    private static <T> T mixer(MixerQuery<T> query) throws IOException {
        Process p = new ProcessBuilder("/system/bin/dumpsys", "-t", "1", "media.audio_flinger").start();
        ScheduledFuture<?> timeout = timer.schedule(p::destroyForcibly, 1300, TimeUnit.MILLISECONDS);
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            return query.read(lines);
        } finally {
            timeout.cancel(false);
            p.destroy();
        }
    }

    static Players.Result find(int uid) throws IOException {
        Process process = new ProcessBuilder("/system/bin/dumpsys", "-t", "2", "audio").start();
        ScheduledFuture<?> timeout = timer.schedule(process::destroyForcibly, 3, TimeUnit.SECONDS);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            return Players.inspect(reader, uid);
        } finally {
            timeout.cancel(false);
            process.destroy();
        }
    }
}
