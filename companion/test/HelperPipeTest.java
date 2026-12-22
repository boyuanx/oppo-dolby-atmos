package local.audio.atmos;

import java.io.EOFException;
import java.io.IOException;

final class HelperPipeTest {
    private static void check(boolean meter) throws Exception {
        // Close stdout after the handshake but keep the child alive on stdin.
        StringBuilder command = new StringBuilder("printf '");
        for (int shift = 24; shift >= 0; shift -= 8)
            command.append(String.format("\\%03o", (RootEngine.VERSION >>> shift) & 255));
        command.append("'; exec 1>&-; read line");
        Process child = new ProcessBuilder("/bin/sh", "-c", command.toString()).start();
        try (RootBridge bridge = new RootBridge(child)) {
            IOException lost;
            try {
                if (meter) bridge.readMeters(0, "", false, true, new byte[SpatialProfile.LIVE_EQ_METER_BYTES]);
                else bridge.openSoundEffects();
                throw new AssertionError("Expected an interrupted reply");
            } catch (EOFException e) {
                lost = e;
            }
            if (bridge.exited()) throw new AssertionError("Exit notification won the race");
            if (bridge.readMeters(0, "", false, true, new byte[SpatialProfile.LIVE_EQ_METER_BYTES]) != -1
                    || bridge.openSoundEffects()) throw new AssertionError("Reused broken pipe");
            try {
                if (meter) bridge.sync(10000, 0, new CurveSettings(new int[5], 0, new ChannelMix(5).encode()));
                else bridge.profileOnly(SpatialProfile.UNSET, false);
                throw new AssertionError("Scan missed the pipe failure");
            } catch (IOException e) {
                if (e != lost || !Monitor.shouldReconnect(true, e))
                    throw new AssertionError("Scan did not inherit the original transport failure");
            }
        } finally {
            child.destroyForcibly();
            child.waitFor();
        }
    }

    public static void main(String[] args) {
        try {
            check(true);
            check(false);
            System.out.println("PASS helper pipe failure before process exit");
        } catch (Throwable e) {
            e.printStackTrace();
            System.exit(1);
        }
        System.exit(0); // RootBridge owns a process-lifetime watchdog.
    }
}
