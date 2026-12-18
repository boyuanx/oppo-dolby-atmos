package local.audio.atmos;

import android.os.SystemClock;
import java.util.concurrent.ScheduledFuture;

/** One disabled insert, never transferred to another playback session. */
final class PausedInsert implements AutoCloseable {
    private static final long HOLD_MS = 5000;
    private String key;
    private DedicatedEffect effect;
    private long deadline;
    private ScheduledFuture<?> expiry;

    synchronized void put(String track, DedicatedEffect insert) {
        close();
        key = track;
        effect = insert;
        deadline = SystemClock.elapsedRealtime() + HOLD_MS;
        expiry = Playback.schedule(this::expire, HOLD_MS);
    }

    // A cancelled timer may already be waiting for the lock after a second pause.
    private synchronized void expire() {
        if (SystemClock.elapsedRealtime() >= deadline) close();
    }

    synchronized void discardUnless(String track) {
        if (effect != null && (!key.equals(track) || SystemClock.elapsedRealtime() >= deadline))
            close();
    }

    synchronized DedicatedEffect take(String track) {
        discardUnless(track);
        if (effect == null) return null;
        DedicatedEffect insert = effect;
        effect = null;
        close();
        if (insert.readyToResume()) return insert;
        insert.close();
        return null;
    }

    @Override public synchronized void close() {
        if (expiry != null) expiry.cancel(false);
        expiry = null;
        if (effect != null) effect.close();
        effect = null;
        key = null;
    }
}
