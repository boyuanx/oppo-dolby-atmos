package local.audio.atmos;

import java.io.*;
import java.util.Arrays;

/** Drives the real client against an in-process helper that uses the same codec as RootEngine. */
final class RootProtocolTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private interface Helper {
        void serve(DataInputStream in, DataOutputStream out) throws IOException;
    }

    private static final class FakeProcess extends Process {
        final PipedInputStream requests = new PipedInputStream(65536), replies = new PipedInputStream(65536);
        final PipedOutputStream stdin = new PipedOutputStream(requests);
        final Thread thread;
        volatile Throwable failure;

        FakeProcess(Helper helper) throws IOException {
            DataOutputStream out = new DataOutputStream(new PipedOutputStream(replies));
            thread = new Thread(() -> {
                try (DataOutputStream reply = out) {
                    reply.writeInt(RootEngine.VERSION);
                    reply.flush();
                    DataInputStream in = new DataInputStream(requests);
                    helper.serve(in, reply);
                    if (in.read() != -1) throw new AssertionError("Request left unread bytes");
                } catch (Throwable e) {
                    failure = e;
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        @Override public OutputStream getOutputStream() { return stdin; }
        @Override public InputStream getInputStream() { return replies; }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() throws InterruptedException { thread.join(); return 0; }
        @Override public int exitValue() {
            if (thread.isAlive()) throw new IllegalThreadStateException();
            return 0;
        }
        @Override public void destroy() { thread.interrupt(); }
    }

    private interface Client {
        void run(RootBridge bridge) throws IOException;
    }

    private static void exchange(Helper helper, Client client) throws Exception {
        FakeProcess process = new FakeProcess(helper);
        try (RootBridge bridge = new RootBridge(process)) {
            client.run(bridge);
        }
        process.waitFor();
        if (process.failure != null) throw new AssertionError("Helper side", process.failure);
    }

    private static CurveSettings curve(int bands, int seed) {
        int[] levels = new int[bands];
        for (int i = 0; i < bands; i++) levels[i] = (i * 97 + seed) % 1501 * (i % 2 == 0 ? 1 : -1);
        ChannelMix mix = new ChannelMix(bands);
        mix.setAttenuation(3, -450);
        mix.setMuted(11, true);
        return new CurveSettings(levels, -seed, mix.encode());
    }

    private static void sameCurve(CurveSettings sent, RootEngine.RootCurve received) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        for (int level : sent.levels) out.writeShort(level);
        out.writeShort(sent.preamp);
        out.writeUTF(sent.mix.encode());
        // readCurve returns the cached instance only for an exact match.
        check(RootEngine.readCurve(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),
                sent.levels.length, received) == received, "curve changed on the pipe");
    }

    private static void sync() throws Exception {
        InsertIdentity insert = new InsertIdentity(923, 12, "piid:7 état FormatInfo{…}");
        for (InsertIdentity previous : new InsertIdentity[]{null, insert}) {
            int[][] layouts = {{5, 31}, {31, 5}, {10, 10}};
            exchange((in, out) -> {
                RootEngine.RootCurve stereo = null, atmos = null;
                for (int[] bands : layouts) {
                    int mode = in.read();
                    check(mode == bands[0], "mode byte carries the stereo band count");
                    RootProtocol.Sync r = new RootProtocol.Sync(in, mode, stereo, atmos);
                    check(r.uid == 10157 && r.direct == 645081, "player");
                    check(previous == null ? r.previous == null : r.previous.id == 923
                            && r.previous.ports == 12 && r.previous.track.equals(insert.track), "identity");
                    check(r.width == 1 && r.wirelessWidth == 2 && r.bass == 3, "Mobile order");
                    check(r.profile == 6 && r.lfe && !r.manageSystem
                            && r.stereoProfile == SpatialProfile.MOBILE_IEQ, "Dolby settings");
                    sameCurve(curve(bands[0], 200), r.stereo);
                    sameCurve(curve(bands[1], 700), r.atmos);
                    stereo = r.stereo;
                    atmos = r.atmos;
                    RootProtocol.writeReply(out, new RootBridge.Reply(645081, 12, 42, r.previous,
                            true, false, true, "E-AC-3 JOC", SpatialProfile.UNAVAILABLE));
                    out.flush();
                }
            }, bridge -> {
                for (int[] bands : layouts) {
                    RootBridge.Reply r = bridge.sync(10157, 645081, curve(bands[0], 200), curve(bands[1], 700),
                            1, 2, 3, 6, true, false, SpatialProfile.MOBILE_IEQ, previous);
                    check(r.status == 645081 && r.channels == 12 && r.blocks == 42, "reply numbers");
                    check(r.txActive && !r.txAdjustable && r.bluetooth, "reply flag order");
                    check("E-AC-3 JOC".equals(r.codec) && r.profile == SpatialProfile.UNAVAILABLE, "reply tail");
                    check(previous == null ? r.insert == null : r.insert.track.equals(insert.track), "reply insert");
                }
            });
        }
    }

    private static void profilesAndMeters() throws Exception {
        byte[] live = new byte[SpatialProfile.LIVE_EQ_METER_BYTES], plain = new byte[SpatialProfile.METER_BYTES];
        for (int i = 0; i < live.length; i++) live[i] = (byte) (i + 1);
        for (int i = 0; i < plain.length; i++) plain[i] = (byte) (100 - i);
        exchange((in, out) -> {
            for (int profile = SpatialProfile.UNSET; profile < SpatialProfile.COUNT; profile++) {
                check(in.read() == RootEngine.PROFILE_ONLY, "profile mode");
                RootProtocol.Profile r = new RootProtocol.Profile(in);
                check(r.profile == profile && !r.lfe && r.manageSystem, "profile request");
                out.writeByte(r.profile);
            }
            // Levels and gains, then gains only, an old adapter, no reading, and plain meters.
            for (int i = 0; i < 5; i++) {
                int mode = in.read();
                RootProtocol.Meters r = new RootProtocol.Meters(in, mode);
                check(r.liveEq == (i < 4) && r.levels == (i != 1), "meter mode " + i);
                check(r.deviceType == 8 && r.address.equals(i == 4 ? "" : "device"), "meter output " + i);
                r.reply(out, i < 2 || i == 3, i == 3 ? null : i < 2 ? live : plain, i == 0);
            }
            out.flush();
        }, bridge -> {
            for (int profile = SpatialProfile.UNSET; profile < SpatialProfile.COUNT; profile++) {
                RootBridge.Reply r = bridge.profileOnly(profile, false, true);
                check(r.profile == profile && r.status == Monitor.MISSING, "profile reply");
            }
            byte[] sample = new byte[live.length];
            check(bridge.readMeters(8, "device", true, true, sample) == 1 && Arrays.equals(sample, live)
                    && bridge.liveEqSupported(), "live meters");
            check(bridge.readMeters(8, "device", false, true, sample) == 0, "gains only");
            check(bridge.readMeters(8, "device", true, true, sample) == 0 && !bridge.liveEqSupported()
                    && Arrays.equals(Arrays.copyOf(sample, plain.length), plain)
                    && sample[plain.length] == 0, "older adapter clears gains");
            check(bridge.readMeters(8, "device", true, true, sample) == -1, "no reading");
            byte[] small = new byte[plain.length];
            check(bridge.readMeters(8, null, true, false, small) == 0 && Arrays.equals(small, plain), "plain meters");
        });
    }

    private static void rejects(int offset, int value, String reason) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        RootProtocol.Sync.write(new DataOutputStream(bytes), 10157, 0, null, 0, 0, 0, 0, false, false,
                SpatialProfile.UNSET, curve(5, 0), curve(5, 0));
        byte[] request = bytes.toByteArray();
        request[offset] = (byte) value;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(request));
            new RootProtocol.Sync(in, in.read(), null, null);
        } catch (IOException expected) {
            check(reason.equals(expected.getMessage()), "unexpected reason " + expected);
            return;
        }
        throw new AssertionError("Accepted: " + reason);
    }

    public static void main(String[] args) {
        try {
            sync();
            profilesAndMeters();
            // Offsets follow mode, UID, session and an empty four-byte insert ID.
            rejects(0, 7, "Invalid band count or request");
            rejects(1, 0xff, "Invalid player");
            rejects(13, 4, "Invalid Dolby Mobile settings");
            rejects(16, 8, "Invalid profile");
            rejects(19, 9, "Invalid stereo profile");
            System.out.println("PASS root protocol round trip");
        } catch (Throwable e) {
            e.printStackTrace();
            System.exit(1);
        }
        System.exit(0); // RootBridge owns a process-lifetime watchdog.
    }
}
