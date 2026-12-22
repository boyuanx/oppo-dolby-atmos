package local.audio.atmos;

import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

final class MonitorRecoveryTest {
    private static boolean sole(String dump) throws IOException {
        return Players.soleClient(new java.io.BufferedReader(new java.io.StringReader(dump)), 17);
    }

    private static void checkExit(boolean closeBeforeDelivery) throws Exception {
        Process helper = new ProcessBuilder("/bin/cat").start();
        try {
            LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
            RootBridge.ExitWatch watch = new RootBridge.ExitWatch();
            int[] calls = {0};
            watch.start(helper, main::add, () -> calls[0]++);
            if (main.poll(50, TimeUnit.MILLISECONDS) != null || !helper.isAlive())
                throw new AssertionError("Live helper signalled exit");
            helper.destroyForcibly();
            Runnable delivery = main.poll(3, TimeUnit.SECONDS);
            if (delivery == null) throw new AssertionError("No exit notification");
            if (closeBeforeDelivery) watch.cancel();
            delivery.run();
            if (calls[0] != (closeBeforeDelivery ? 0 : 1) || !main.isEmpty())
                throw new AssertionError("Stale or duplicate exit");
        } finally {
            helper.destroyForcibly();
            helper.waitFor();
        }
    }

    public static void main(String[] args) throws Exception {
        String rejected = "Cannot initialize effect engine for type: 779c2e00-befa-4cd6-aa01-41efab51c931 Error: -3";
        if (!DedicatedEffect.attachmentRejected(new InvocationTargetException(new RuntimeException(rejected))))
            throw new AssertionError("Missed transient Studio attachment rejection");
        for (Throwable cause : new Throwable[]{new RuntimeException(rejected.replace("-3", "-5")),
                new RuntimeException(rejected.replace("779c2e00", "779c2e01")), new SecurityException(rejected),
                new IllegalStateException("Studio insert already enabled"), new RuntimeException(), null})
            if (DedicatedEffect.attachmentRejected(new InvocationTargetException(cause)))
                throw new AssertionError("Unexpected immediate retry");
        checkExit(false);
        checkExit(true);
        InsertIdentity insert = new InsertIdentity(923, 12, "track A");
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
        InsertIdentity.write(out, null);
        InsertIdentity.write(out, insert);
        java.io.DataInputStream in = new java.io.DataInputStream(
                new java.io.ByteArrayInputStream(bytes.toByteArray()));
        if (InsertIdentity.read(in) != null) throw new AssertionError("Unexpected recovery");
        InsertIdentity saved = InsertIdentity.read(in);
        Players.Result player = new Players.Result(9, true, false, 17, true, "track A");
        if (saved.id != 923 || saved.ports != 12 || !saved.matches(player, 0)
                || saved.matches(player, 9)
                || saved.matches(new Players.Result(9, true, false, 17, true, "track B"), 0)
                || saved.matches(new Players.Result(9, true), 0))
            throw new AssertionError("Wrong playback identity");
        for (int manual : new int[]{5, 31}) {
            RootEngine engine = new RootEngine();
            if (engine.confirmInsert(9, 10, 0, saved) != null)
                throw new AssertionError("Inactive insert offered for recovery");
            for (int bands : new int[]{10, manual, 10}) {
                Monitor.Recovery immediate = new Monitor.Recovery();
                immediate.remember(1, 5, engine.confirmInsert(9, bands, 42, saved));
                immediate.begin(1);
                if (immediate.candidate(1, 5) != saved)
                    throw new AssertionError("Lost insert after IEQ switch to " + bands + " bands");
            }
            if (engine.confirmInsert(9, manual, 0, saved) != null
                    || engine.confirmInsert(Monitor.FAILED, manual, 42, saved) != null)
                throw new AssertionError("Unconfirmed or failed insert offered for recovery");
        }
        String clients = "  1 Clients:\n  Pid Priority Ctrl Locked client server\n  17 0 yes yes 0 0\n";
        if (!sole(clients)) throw new AssertionError("Missing sole owner");
        for (String invalid : new String[]{clients.replace("17 ", "177 "), clients.replace("1 Clients", "2 Clients"),
                clients.replace("yes yes", "no yes"), "1 Clients:\n", "Effect ID 924:\n" + clients})
            if (sole(invalid)) throw new AssertionError("Ambiguous ownership");
        if (!Monitor.shouldReconnect(true, new EOFException()))
            throw new AssertionError("Lost helper should reconnect");
        if (!Monitor.shouldReconnect(true, new IOException("Broken pipe")))
            throw new AssertionError("Failed write should reconnect");
        if (Monitor.shouldReconnect(false, new EOFException()))
            throw new AssertionError("Failed replacement must stop retrying");
        if (Monitor.shouldReconnect(false, new IOException("Cannot run su")))
            throw new AssertionError("Failed launch must wait for manual retry");
        if (Monitor.shouldReconnect(true, new SecurityException()))
            throw new AssertionError("Security failure must not trigger another su");
        Monitor.Recovery recovery = new Monitor.Recovery();
        if (recovery.retry(0, Monitor.FAILED)) throw new AssertionError("Normal scan");
        recovery.remember(1, 5, saved);
        if (recovery.candidate(1, 5) != null) throw new AssertionError("Normal start");
        recovery.begin(1);
        if (recovery.candidate(1, 5) != saved || recovery.candidate(2, 5) != null
                || recovery.candidate(1, 6) != null || recovery.candidate(1, 0) != null)
            throw new AssertionError("Stale route");
        if (!recovery.retry(1, Monitor.FAILED) || !recovery.retry(1, Monitor.FAILED)
                || recovery.retry(1, Monitor.FAILED)) throw new AssertionError("Two fast attempts only");
        if (recovery.candidate(1, 5) != null) throw new AssertionError("Fallback must start fresh");
        recovery.begin(2);
        if (recovery.retry(3, Monitor.FAILED)) throw new AssertionError("Route changed");
        for (int result : new int[]{42, 0, Monitor.DENIED, Monitor.CHECKING, Monitor.MISSING}) {
            recovery.begin(4);
            if (recovery.retry(4, result) || recovery.retry(4, Monitor.FAILED))
                throw new AssertionError("Recovery should end on " + result);
        }
        System.out.println("PASS monitor helper recovery policy");
    }
}
