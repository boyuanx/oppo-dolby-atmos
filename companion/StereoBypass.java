package local.audio.atmos;

import android.media.audiofx.AudioEffect;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Temporarily control the existing OPPO output insert only while it shares Studio's mixer. */
final class StereoBypass implements AutoCloseable {
    private static final UUID OPPO = UUID.fromString("41f6c0f4-5d8f-11ec-bf63-0242ac130002");
    private static final Pattern EFFECT_ID = Pattern.compile("Effect ID [0-9]+:");
    // Session zero, IDLE, registered, external, disabled, unsuspended.
    private static final Pattern IDLE_EFFECT = Pattern.compile("00000\\s+000\\s+y\\s+n\\s+n\\s+n");
    private static final int OFF_RECHECK_MS = 15000;
    private AudioEffect held;
    private long nextCheck;
    private final ConfirmedOff off = new ConfirmedOff();

    /** The insert pair last confirmed with OplusAudioX already off, before Studio touched it. */
    static final class ConfirmedOff {
        private int studio, oppo;
        private long until;

        void set(int studioId, int oppoId, long now) {
            studio = studioId;
            oppo = oppoId;
            until = now + OFF_RECHECK_MS;
        }

        // The same mixer snapshot that found the pair must still show it idle.
        boolean covers(int studioId, int oppoId, boolean idle, long now) {
            return oppoId > 0 && idle && studioId == studio && oppoId == oppo && now < until;
        }

        void clear() { studio = oppo = 0; }
    }

    static int find(BufferedReader lines, int studioId, int idleId) throws IOException {
        Probe probe = new Probe(studioId, idleId);
        read(lines, probe);
        return probe.result;
    }

    static void read(BufferedReader lines, Probe probe) throws IOException {
        for (String line; probe.result < 0 && (line = lines.readLine()) != null;) probe.accept(line);
    }

    // Feed the route and bypass checks from the same AudioFlinger snapshot.
    static final class Probe {
        private final String studioLine;
        private final int idleId;
        private final Matcher effectId = EFFECT_ID.matcher("");
        private final Matcher idleEffect;
        private boolean mixer, single, studio, idle, oppoIdle;
        private int id = -1, oppo = -1;
        int result = -1;

        Probe(int studioId, int idleId) {
            studioLine = "Effect ID " + studioId + ":";
            this.idleId = idleId;
            idleEffect = IDLE_EFFECT.matcher("");
        }

        void accept(String line) {
            if (result >= 0) return;
            if (line.startsWith("Output thread ")) {
                mixer = line.endsWith("(MIXER):");
                single = studio = false;
                id = oppo = -1;
            }
            if (!mixer) return;
            if (Players.endsOutput(line)) {
                mixer = false;
                return;
            }
            line = line.trim();
            if (line.startsWith("activeTracks:")) single = line.startsWith("activeTracks:1 ");
            else if (line.startsWith("Effect ID ")) {
                idle = false;
                id = -1;
                if (line.equals(studioLine)) studio = true;
                else if (effectId.reset(line).matches())
                    id = Integer.parseInt(line, 10, line.length() - 1, 10);
            } else if (line.equals("- name: OplusAudioX")) {
                if (idleId < 0 || (id == idleId && idle)) {
                    oppo = id;
                    oppoIdle = idle;
                }
            } else if (id > 0 && (idleId < 0 || id == idleId) && line.startsWith("00000 ")) {
                idle = idleEffect.reset(line).matches();
            }
            if (single && studio && oppo > 0) result = oppo;
        }

        boolean idle() { return result > 0 && oppoIdle; }
    }

    Probe probe(int studioId) {
        return SystemClock.elapsedRealtime() < nextCheck ? null : new Probe(studioId, -1);
    }

    /** True once Studio has turned OplusAudioX off and still owns it. */
    boolean holding() { return held != null; }

    void update(int studioId, Probe probe) throws IOException {
        int id = probe.result;
        long now = SystemClock.elapsedRealtime();
        nextCheck = now + 1000;
        if (held == null && off.covers(studioId, id, probe.idle(), now)) return;
        off.clear();
        try {
            if (held != null && held.getId() == id && held.hasControl() && !held.getEnabled()) return;
            release();
            if (id < 0) return;
            // Session zero is the shared output mix. Never change a new or already-off effect.
            AudioEffect effect = AudioEffect.class.getConstructor(UUID.class, UUID.class, int.class, int.class)
                    .newInstance(OPPO, OPPO, 2, 0);
            try {
                AudioEffect.Descriptor d = effect.getDescriptor();
                if (effect.getId() != id || !OPPO.equals(d.type) || !OPPO.equals(d.uuid)
                        || !"OplusAudioX".equals(d.name) || !"Oplus Holdings Corp.".equals(d.implementor)
                        || !effect.hasControl()) throw new IOException("Unexpected OPPO effect or owner");
                if (effect.getEnabled()) {
                    if (effect.setEnabled(false) != AudioEffect.SUCCESS)
                        throw new IOException("Could not disable OplusAudioX");
                    held = effect;
                }
            } finally {
                if (held == null) effect.release();
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IOException("Stereo bypass unavailable", e);
        }
        // A disabled insert can still drain audio. Never start Studio during that tail.
        long deadline = SystemClock.elapsedRealtime() + 220;
        do {
            SystemClock.sleep(16);
            if (Playback.oppoOnMixer(studioId, id) == id
                    && (held == null || (held.hasControl() && !held.getEnabled()))) {
                if (held == null) off.set(studioId, id, SystemClock.elapsedRealtime());
                return;
            }
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new IOException("OplusAudioX did not become idle");
    }

    private void release() {
        AudioEffect effect = held;
        held = null;
        if (effect == null) return;
        try {
            if (effect.hasControl() && !effect.getEnabled() && effect.setEnabled(true) != AudioEffect.SUCCESS)
                Log.w("AtmosRoot", "Could not restore OplusAudioX");
        } catch (RuntimeException e) {
            Log.w("AtmosRoot", "OplusAudioX disconnected", e);
        } finally {
            try { effect.release(); } catch (RuntimeException ignored) { }
        }
    }

    AudioEffect takeHeld() {
        AudioEffect effect = held;
        held = null;
        nextCheck = 0;
        off.clear();
        return effect;
    }

    @Override public void close() {
        nextCheck = 0;
        off.clear();
        release();
    }
}
