package local.audio.atmos;

import android.media.audiofx.AudioEffect;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.UUID;

/** Temporarily control the existing OPPO output insert only while it shares Studio's mixer. */
final class StereoBypass implements AutoCloseable {
    private static final UUID OPPO = UUID.fromString("41f6c0f4-5d8f-11ec-bf63-0242ac130002");
    private AudioEffect held;
    private long nextCheck;

    static int find(BufferedReader lines, int studioId) throws IOException {
        boolean mixer = false, single = false, studio = false;
        int id = -1, oppo = -1;
        String studioLine = "Effect ID " + studioId + ":";
        for (String line; (line = lines.readLine()) != null;) {
            if (line.startsWith("Output thread ")) {
                mixer = line.endsWith("(MIXER):");
                single = studio = false;
                id = oppo = -1;
            }
            if (!mixer) continue;
            line = line.trim();
            if (line.startsWith("Local log:")) mixer = false;
            else if (line.startsWith("activeTracks:")) single = line.startsWith("activeTracks:1 ");
            else if (line.startsWith("Effect ID ")) {
                id = -1;
                if (line.equals(studioLine)) studio = true;
                else if (line.matches("Effect ID [0-9]+:"))
                    id = Integer.parseInt(line.substring(10, line.length() - 1));
            } else if (line.equals("- name: OplusAudioX")) oppo = id;
            if (single && studio && oppo > 0) return oppo;
        }
        return -1;
    }

    void update(int studioId) {
        if (SystemClock.elapsedRealtime() < nextCheck) return;
        nextCheck = SystemClock.elapsedRealtime() + 1000;
        try {
            int id = Playback.oppoOnMixer(studioId);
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
                        || !effect.hasControl() || !effect.getEnabled()) return;
                if (effect.setEnabled(false) == AudioEffect.SUCCESS) held = effect;
            } finally {
                if (held == null) effect.release();
            }
        } catch (IOException | ReflectiveOperationException | RuntimeException e) {
            release();
            Log.w("AtmosRoot", "Stereo bypass unavailable", e);
        }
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

    @Override public void close() {
        nextCheck = 0;
        release();
    }
}
