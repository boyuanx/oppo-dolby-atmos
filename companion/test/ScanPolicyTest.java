package local.audio.atmos;

import java.io.EOFException;
import java.io.IOException;

final class ScanPolicyTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void scan(ScanSchedule s, long at) {
        check(s.fired(at), "scan at " + at);
        s.begin();
    }

    private static void deadlines() {
        ScanSchedule s = new ScanSchedule();
        s.request(45);
        check(s.arm() && s.due() == 45, "first edit queues a scan");
        for (int t = 10; t < 45; t += 10) {
            s.request(t + 45);
            check(!s.arm() && s.due() == 45, "edits must not postpone the scan");
        }
        s.request(20);
        check(s.arm() && s.due() == 20, "earlier request wins");
        scan(s, 20);
        s.request(70);
        check(!s.arm() && !s.fired(70), "nothing runs during a scan");
        s.finish();
        s.request(3000);
        check(s.arm() && s.due() == 70, "edit during a scan beats the next poll");
        scan(s, 70);
        s.finish();
        s.request(2570);
        check(s.arm() && s.due() == 2570, "a finished scan can choose a later time");
        // A request can be posted between the wake-up and the scan starting.
        check(s.fired(2570), "poll");
        s.request(2571);
        check(s.arm(), "posted before begin");
        s.begin();
        check(!s.fired(2571), "wake-up lands mid-scan");
        s.finish();
        s.request(9000);
        check(s.arm() && s.due() == 2571, "that request is not lost");
        s.drop();
        check(!s.arm(), "dropped");

        ScanSchedule drag = new ScanSchedule();
        int scans = 0;
        for (long t = 0; t < 1000; t += 16) {
            if (drag.due() >= 0 && drag.due() <= t && drag.fired(t)) scans++;
            drag.request(t + 45);
        }
        check(scans >= 15, "continuous drag is followed, scans=" + scans);
    }

    private static void events() {
        ScanSchedule s = new ScanSchedule();
        s.request(4000);
        s.requestEvent(1000);
        check(s.arm() && s.due() == 1000, "first event is immediate");
        scan(s, 1000);
        s.requestEvent(1050);
        s.requestEvent(1090);
        s.finish();
        check(s.arm() && s.due() == 1300, "burst waits for the gap without drifting");
        s.request(1100);
        check(s.arm() && s.due() == 1100, "an edit is not limited by events");
        scan(s, 1100);
        s.finish();
        s.requestEvent(5000);
        check(s.arm() && s.due() == 5000, "later event is immediate");
        scan(s, 5000);
        s.finish();
        int scans = 0;
        for (long t = 5001; t < 8001; t++) {
            s.requestEvent(t + 100);
            if (s.due() <= t && s.fired(t)) scans++;
        }
        check(scans >= 9 && scans <= 10, "broadcast flood neither starves nor storms, scans=" + scans);
    }

    private static void holds() {
        ScanSchedule s = new ScanSchedule();
        s.hold(3000);
        s.request(3000);
        s.request(45);
        s.requestEvent(100);
        check(s.arm() && s.due() == 3000, "edits cannot shorten a helper restart delay");
        s.release();
        s.request(200);
        check(s.arm() && s.due() == 200, "an explicit start can");
        s.hold(9000);
        scan(s, 9000);
        s.finish();
        s.request(9045);
        check(s.due() == 9045, "hold ends with its scan");
    }

    private static void polling() {
        ScanSchedule s = new ScanSchedule();
        check(s.playing(false, "a") == 500 && s.playing(false, "a") == 500 && s.playing(false, "a") == 500
                && s.playing(false, "a") == 1500, "bounded fast confirmation");
        check(s.playing(true, "a") == 1500 && s.playing(true, "a") == 1500, "confirming");
        check(s.playing(true, "a") == ScanSchedule.STEADY_MS, "steady");
        check(s.playing(true, "b") == 1500, "any change returns to the active rate");
        s.playing(true, "b");
        check(s.playing(true, "b") == ScanSchedule.STEADY_MS, "steady again");
        check(s.playing(false, "b") == 500, "unreadable scan is repeated soon");
        s.playing(true, "b");
        s.playing(true, "b");
        s.stopped();
        check(s.playing(true, "b") == 1500, "resume starts over");
        // Hints expire after eight seconds. A scan request is aborted after five.
        check(ScanSchedule.STEADY_MS <= 4000, "layout lease margin");

        check(s.idle(0, false) == 30000 && s.idle(0, true) == 10000, "callbacks drive idle scans");
        s.routeChanged(1000);
        check(s.idle(1000, false) == 2000 && s.idle(6999, true) == 2000
                && s.idle(7000, false) == 30000, "follow a settling route briefly");
    }

    private static void handshake() {
        IOException lost = new EOFException();
        check(Monitor.HandshakeRetry.eligible(true, lost), "proven root earns a restart");
        check(!Monitor.HandshakeRetry.eligible(false, lost), "failed launch never repeats su");
        check(!Monitor.HandshakeRetry.eligible(true, new SecurityException()), "only transport failures");
        Monitor.HandshakeRetry retry = new Monitor.HandshakeRetry();
        for (int round = 0; round < 2; round++) {
            int first = retry.next(), second = retry.next();
            check(first >= 1000 && second > first, "spaced restarts");
            check(retry.next() < 0 && retry.next() < 0, "bounded restarts");
            retry.reset();
        }
    }

    private static void unreadable() {
        RootEngine.ReadTolerance t = new RootEngine.ReadTolerance();
        check(!t.keep(false, true), "readable scans need no tolerance");
        check(t.keep(true, true) && t.keep(true, true) && !t.keep(true, true), "two misses, then release");
        check(t.keep(true, true) && !t.keep(false, true), "reset by a readable scan");
        check(t.keep(true, true) && t.keep(true, true) && !t.keep(true, true), "consecutive only");
        t.keep(true, true);
        check(!t.keep(true, false), "lost control releases at once");
        check(t.keep(true, true) && t.keep(true, true), "fresh count for a new insert");
    }

    public static void main(String[] args) {
        deadlines();
        events();
        holds();
        polling();
        handshake();
        unreadable();
        System.out.println("PASS scan and recovery policy");
    }
}
