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

    static final class CodecPoll {
        private int pid;
        private String track;
        private long next;
        String name = "";

        boolean due(int process, String key, long now) {
            return process != pid || !java.util.Objects.equals(key, track) || now >= next;
        }

        void record(int process, String key, String value, long now) {
            // A new AudioTrack can briefly overlap the old decoder. Confirm before backing off.
            boolean stable = process == pid && key != null && key.equals(track)
                    && !value.isEmpty() && value.equals(name);
            pid = process;
            track = key;
            name = value;
            next = now + (stable ? 6000 : 1500);
        }

        void clear() {
            pid = 0;
            track = null;
            name = "";
            next = 0;
        }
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

    static boolean bluetooth(int effectId, boolean spatial, int uid, int session, StereoBypass.Probe probe,
                             Players.Reclaim reclaim) throws IOException {
        try {
            return mixer(lines -> Players.bluetooth(lines, effectId, spatial, uid, session, probe, reclaim));
        } catch (IOException | SecurityException failure) {
            if (probe != null && reclaim == null) throw new IOException("Cannot verify stereo bypass", failure);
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
