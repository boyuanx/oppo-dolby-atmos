package local.audio.atmos;

/** When Monitor scans next. Main thread only, with every time taken from one uptime clock. */
final class ScanSchedule {
    static final int EVENT_GAP_MS = 300;
    static final int UNCONFIRMED_MS = 500, ACTIVE_MS = 1500;
    // Leaves half of the adapter's eight-second layout lease for the scan itself.
    static final int STEADY_MS = 4000;
    static final int MANAGED_MS = 5000, OTHER_PLAYER_MS = 10000, FALLBACK_MS = 30000;
    private static final int ROUTE_SETTLE_MS = 6000, ROUTE_RECHECK_MS = 2000;
    private static final long NONE = Long.MIN_VALUE;

    private long due = NONE, posted = NONE, held = NONE, lastEvent = NONE, routeChanged = NONE;
    private boolean scanning, eventQueued;
    private Object last;
    private int repeats, unconfirmed;

    // Keep the earlier deadline. A stream of edits must not keep postponing the scan.
    void request(long at) {
        if (held != NONE) at = Math.max(at, held);
        if (due == NONE || at < due) due = at;
    }

    // Playback and session events can arrive in bursts. The first one is immediate.
    void requestEvent(long at) {
        eventQueued = true;
        request(lastEvent == NONE ? at : Math.max(at, lastEvent + EVENT_GAP_MS));
    }

    // A failed helper start needs a minimum delay that later edits cannot shorten.
    void hold(long until) { held = until; }
    void release() { held = NONE; }

    /** True if the caller must replace its queued wake-up with one at due(). */
    boolean arm() {
        if (scanning || due == NONE || due == posted) return false;
        posted = due;
        return true;
    }

    long due() { return due; }

    /** Consumes the queued deadline. False during a scan, whose requests wait for finish(). */
    boolean fired(long now) {
        posted = NONE;
        if (scanning) return false;
        due = held = NONE;
        if (eventQueued) lastEvent = now;
        eventQueued = false;
        return true;
    }

    void begin() { scanning = true; }
    void finish() { scanning = false; }

    void drop() {
        due = NONE;
        eventQueued = false;
    }

    void routeChanged(long now) {
        routeChanged = now;
        stopped();
    }

    // The selected output can settle after the device callback without another event.
    int idle(long now, boolean otherPlayer) {
        if (routeChanged != NONE && now - routeChanged < ROUTE_SETTLE_MS) return ROUTE_RECHECK_MS;
        return otherPlayer ? OTHER_PLAYER_MS : FALLBACK_MS;
    }

    // Back off only after three matching replies from an insert that is processing audio.
    int playing(boolean confirmed, Object state) {
        repeats = confirmed && state.equals(last) ? repeats + 1 : 0;
        last = confirmed ? state : null;
        if (!confirmed) return ++unconfirmed <= 3 ? UNCONFIRMED_MS : ACTIVE_MS;
        unconfirmed = 0;
        return repeats >= 2 ? STEADY_MS : ACTIVE_MS;
    }

    void stopped() {
        last = null;
        repeats = unconfirmed = 0;
    }
}
