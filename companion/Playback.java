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

        private boolean polling;

        synchronized boolean due(int process, String key, long now) {
            return process != pid || !java.util.Objects.equals(key, track) || now >= next;
        }

        // One dump at a time, including across a clear.
        synchronized boolean begin(int process, String key, long now) {
            if (polling || !due(process, key, now)) return false;
            return polling = true;
        }

        synchronized void finish(int process, String key, String value, long now) {
            polling = false;
            record(process, key, value, now);
        }

        // A late result for an earlier track never labels the current one.
        synchronized String name(int process, String key) {
            return process == pid && java.util.Objects.equals(key, track) ? name : "";
        }

        synchronized void record(int process, String key, String value, long now) {
            // A new AudioTrack can briefly overlap the old decoder. Confirm before backing off.
            boolean stable = process == pid && key != null && key.equals(track)
                    && !value.isEmpty() && value.equals(name);
            pid = process;
            track = key;
            name = value;
            next = now + (stable ? 6000 : 1500);
        }

        synchronized void clear() {
            pid = 0;
            track = null;
            name = "";
            next = 0;
        }
    }

    // The dump can take over a second. Run it beside the request loop so edits never wait.
    static void pollCodec(CodecPoll poll, int pid, String track) {
        if (!poll.begin(pid, track, android.os.SystemClock.elapsedRealtime())) return;
        Thread reader = new Thread(() -> {
            String value = "";
            try {
                value = codec(pid);
            } finally {
                poll.finish(pid, track, value, android.os.SystemClock.elapsedRealtime());
            }
        }, "StudioCodec");
        reader.setDaemon(true);
        reader.start();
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

    static void oppoOnMixer(StereoBypass.Probe probe) throws IOException {
        mixer(lines -> {
            StereoBypass.read(lines, probe);
            return null;
        });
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
