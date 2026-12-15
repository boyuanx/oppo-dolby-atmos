package local.audio.atmos;

import java.io.IOException;

/** Run as the emulator shell. AOSP's debug su syntax differs from KernelSU's. */
public final class RootTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static CurveSettings profile(int bands) {
        int[] gains = new int[bands];
        gains[bands - 1] = -450;
        if (bands != 31) gains[1] = gains[2] = 400;
        return new CurveSettings(gains, -300, new ChannelMix(bands).encode());
    }

    public static void main(String[] args) {
        int code = 1;
        try {
            check(android.os.Process.myUid() == 2000, "requires emulator shell");
            int uid = Integer.parseInt(args[1]);
            String command = RootBridge.command(args[0]);
            try (RootBridge ignored = new RootBridge(new ProcessBuilder("/system/bin/sh", "-c", command).start())) {
                throw new AssertionError("non-root helper accepted");
            } catch (IOException expected) {
                System.out.println("PASS non-root rejected");
            }
            Process child = new ProcessBuilder("/system/xbin/su","0","/system/bin/sh","-c",command).start();
            try (RootBridge client = new RootBridge(child)) {
                CurveSettings pro = profile(31);
                RootBridge.Reply start = client.sync(uid, 0, pro);
                System.out.println("start=" + start.status + " channels=" + start.channels);
                check(start.status > 0 && start.channels == 2, "no dedicated stereo owner");
                Thread.sleep(500);
                pro.levels[4] = -600;
                RootBridge.Reply changed = client.sync(uid, start.status, pro);
                check(changed.blocks > start.blocks, "no active PCM");
                System.out.println("PASS 31-band edits, blocks=" + changed.blocks);
                for (int bands : new int[]{10, 5, 31}) {
                    Thread.sleep(250);
                    RootBridge.Reply next = client.sync(uid, start.status, profile(bands));
                    check(next.status == start.status && next.blocks > changed.blocks, "mode " + bands);
                    changed = next;
                }
                check(client.sync(uid, start.status+1, pro).status < 0, "accepted stale session");
                check(client.sync(uid+1000, 0, pro).status == 0, "attached to other UID");
                check(client.sync(uid, 0, pro).status == start.status, "reconnect");
                System.out.println("PASS owner, session, mode switches and reattach");
                if (args.length == 3) {
                    Thread.sleep(5000);
                    RootBridge.Reply next = client.sync(uid, 0, pro);
                    check(next.status > 0 && next.status != start.status, "session replacement");
                    System.out.println("PASS replacement=" + next.status);
                }
            }
            check(!child.isAlive() && child.exitValue() == 0, "unclean shutdown");
            System.out.println("PASS client EOF");
            Process lost = new ProcessBuilder("/system/xbin/su","0","/system/bin/sh","-c",command).start();
            try (RootBridge client = new RootBridge(lost)) {
                check(client.sync(uid, 0, profile(31)).status > 0, "relaunch");
                lost.destroyForcibly();
                lost.waitFor();
                try {
                    client.sync(uid, 0, profile(31));
                    throw new AssertionError("dead root helper accepted request");
                } catch (IOException expected) {
                    System.out.println("PASS root helper termination detected");
                }
            }
            code = 0;
        } catch (Throwable e) {
            e.printStackTrace();
        }
        System.exit(code);
    }
}
