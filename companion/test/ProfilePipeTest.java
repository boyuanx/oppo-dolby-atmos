package local.audio.atmos;

/** Idle phone only. Exercises the installed APK's pipe and global profile setter without playback. */
public final class ProfilePipeTest {
    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 0 || args.length != 3 ||
                (!"stock".equals(args[2]) && !"dolby".equals(args[2]))) throw new IllegalArgumentException();
        int uid = Integer.parseInt(args[1]);
        CurveSettings flat = new CurveSettings(new int[10], 0, new ChannelMix(10).encode());
        Process child = new ProcessBuilder("/system/bin/sh", "-c", RootBridge.command(args[0])).start();
        try (RootBridge bridge = new RootBridge(child)) {
            for (int profile : new int[]{-1, 0, 1, 2, 3, 4, 5, 6, 7, -1}) {
                boolean lfe = profile >= 0 && (profile & 1) == 0;
                RootBridge.Reply reply = bridge.sync(uid, 0, flat, flat, 0, 0, 0, profile, lfe);
                int expected = profile < 0 || "dolby".equals(args[2]) ? profile : SpatialProfile.UNAVAILABLE;
                System.out.println("request=" + profile + " reply=" + reply.profile + " session=" + reply.status);
                if (reply.profile != expected || reply.status != 0) throw new AssertionError();
                RootBridge.Reply only = bridge.profileOnly(profile, lfe);
                if (only.profile != expected || only.status != Monitor.MISSING) throw new AssertionError();
            }
        }
        System.exit(0);
    }
}
