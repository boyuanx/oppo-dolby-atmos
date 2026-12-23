package local.audio.atmos;

import java.io.BufferedReader;
import java.io.StringReader;

public final class PlayersTest {
    private static String track(int uid, int session) {
        return "  AudioPlaybackConfiguration piid:31 deviceIds:[2] type:android.media.AudioTrack "
                + "u/pid:" + uid + "/2072 state:started attr:AudioAttributes: usage=USAGE_MEDIA "
                + "content=CONTENT_TYPE_MUSIC flags=0x800 tags= bundle=null sessionId:" + session
                + " mutedState:none\n";
    }

    private static String key(String rows) throws Exception {
        return Players.inspect(new BufferedReader(new StringReader("players:\n" + rows + "\n")), 10157).track;
    }

    private static void expect(int expected, String rows) throws Exception {
        String dump = "  players:\n" + rows + "\n  ducked players piids:\n" + track(10157, 99);
        int actual = Players.read(new BufferedReader(new StringReader(dump)), 10157);
        if (actual != expected) throw new AssertionError(actual + " != " + expected);
    }

    private static void route(String rows, boolean expected) throws Exception {
        route(rows, expected, false);
    }

    private static void route(String rows, boolean expected, boolean atmos) throws Exception {
        String dump = "  players:\n" + rows + "\n";
        Players.Result result = Players.inspect(new BufferedReader(new StringReader(dump)), 10157);
        if (result.nativeChannels() != (atmos ? 12 : expected ? 2 : 0))
            throw new AssertionError("Invalid mixer decision");
        if (result.stereo != expected || result.atmos != atmos) throw new AssertionError("Incorrect route");
    }

    public static void main(String[] args) throws Exception {
        String bt = "Output thread name X (SPATIALIZER):\n Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)\n"
                + " activeTracks:1 configEvents:0 standby:no\n 61 yes 27630/ 10061 645081 45 A\n Effect ID 42:\n";
        if (!Players.bluetooth(new BufferedReader(new StringReader(bt)), 42, true, 10061, 645081)
                || !Players.bluetooth(new BufferedReader(new StringReader(bt.replace("SPATIALIZER", "MIXER"))), 42, false, 10061, 645081))
            throw new AssertionError("Missed A2DP");
        String snapshot = bt + "Session State Registered Internal Enabled Suspended:\n"
                + "645081 003 y n n n\n1 Clients:\nPid Priority Ctrl Locked client server\n17 0 yes yes 0 0\n";
        Players.Reclaim reclaim = new Players.Reclaim(17);
        if (!Players.bluetooth(new BufferedReader(new StringReader(snapshot)), 42, true, 10061, 645081, null, reclaim)
                || reclaim.policyEnabled)
            throw new AssertionError("Expected active Studio owner");
        String padded = snapshot.replace("645081", "42").replace("42 003", "00042 003");
        if (!Players.bluetooth(new BufferedReader(new StringReader(padded)), 42, true, 10061, 42, null, reclaim))
            throw new AssertionError("Padded session");
        if (!Players.bluetooth(new BufferedReader(new StringReader(snapshot.replace("y n n n", "y n y n"))),
                42, true, 10061, 645081, null, reclaim) || !reclaim.policyEnabled)
            throw new AssertionError("Missed enabled policy");
        for (String invalid : new String[]{snapshot.replace("y n n n", "y n n y"),
                snapshot.replace("645081 003", "645082 003"), snapshot.replace("ID 42", "ID 43"), snapshot.replace("10061", "10062"),
                snapshot.replace("645081", "645082"), snapshot.replace("17 0", "18 0"),
                snapshot.replace("standby:no", "standby:yes"), bt})
            if (Players.bluetooth(new BufferedReader(new StringReader(invalid)), 42, true, 10061, 645081, null, reclaim))
                throw new AssertionError("Invalid insert identity");
        String tabbed = bt.replace("61 yes 27630/ 10061 645081 45 A", "S\t61\tyes\t27630/10061\t645081\t45 A");
        if (!Players.bluetooth(new BufferedReader(new StringReader(tabbed)), 42, true, 10061, 645081))
            throw new AssertionError("Missed active row with tabs and no space after slash");
        String mixer = bt.replace("SPATIALIZER", "MIXER");
        String oppo = " Effect ID 19:\n - name: OplusAudioX\n";
        for (String dump : new String[]{mixer + oppo, mixer.replace(" Effect ID", oppo + " Effect ID"),
                mixer + "Output thread Y (MIXER):\n" + oppo}) {
            StereoBypass.Probe probe = new StereoBypass.Probe(42, -1);
            if (!Players.bluetooth(new BufferedReader(new StringReader(dump)), 42, false, 10061, 645081, probe)
                    || probe.result != (dump.contains("thread Y") ? -1 : 19))
                throw new AssertionError("Wrong shared mixer result");
        }
        for (String boundary : new String[]{"Input thread Y", "Record thread Y", " Local log:",
                "- Output thread Y", "MMAP thread Y"}) {
            String dump = mixer + boundary + "\n" + oppo;
            StereoBypass.Probe probe = new StereoBypass.Probe(42, -1);
            if (!Players.bluetooth(new BufferedReader(new StringReader(dump)), 42, false, 10061, 645081, probe)
                    || probe.result != -1 || StereoBypass.find(new BufferedReader(new StringReader(dump)), 42, -1) != -1)
                throw new AssertionError("Bypass crossed " + boundary);
        }
        for (String dev : new String[]{"BLUETOOTH_A2DP_HEADPHONES", "BLUETOOTH_A2DP_SPEAKER",
                "BLE_HEADSET", "BLE_SPEAKER", "USB_HEADSET", "USB_DEVICE",
                "WIRED_HEADSET", "WIRED_HEADPHONES"}) {
            if (!Players.bluetooth(new BufferedReader(new StringReader(
                    bt.replace("BLUETOOTH_A2DP", dev))), 42, true, 10061, 645081))
                throw new AssertionError("Missed headphone output: " + dev);
        }
        for (String rejected : new String[]{"LINE", "HDMI", "USB_ACCESSORY", "BLE_BROADCAST",
                "BLUETOOTH_SCO", "SPEAKER_SAFE", "ANLG_DOCK_HEADSET"}) {
            if (Players.bluetooth(new BufferedReader(new StringReader(
                    bt.replace("BLUETOOTH_A2DP", rejected))), 42, true, 10061, 645081))
                throw new AssertionError("Unexpected headphone match: " + rejected);
        }
        if (Players.bluetooth(new BufferedReader(new StringReader(
                bt.replace("0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)", "0x82 (AUDIO_DEVICE_OUT_SPEAKER, AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)"))),
                42, true, 10061, 645081))
            throw new AssertionError("Unexpected multi-device match");
        for (String wrong : new String[]{bt.replace("42", "43"), bt.replace("645081", "645082"),
                bt.replace("645081", "0645081"), bt.replace("10061", "010061"), bt.replace("Tracks:1", "Tracks:2"),
                bt.replace("BLUETOOTH_A2DP", "SPEAKER"), bt.replace("SPATIALIZER", "MIXER"),
                bt.replace("Effect ID", "Local log:\n Effect ID")})
            if (Players.bluetooth(new BufferedReader(new StringReader(wrong)), 42, true, 10061, 645081))
                throw new AssertionError("Unsafe A2DP selection");
        Playback.CodecPoll poll = new Playback.CodecPoll();
        poll.record(7, "first", "AAC", 0);
        if (poll.due(7, "first", 1499) || !poll.due(7, "first", 1500)) throw new AssertionError();
        poll.record(7, "first", "AAC", 1500);
        if (poll.due(7, "first", 7499) || !poll.due(7, "first", 7500)
                || !poll.due(7, "next", 1501) || !poll.due(8, "first", 1501)
                || !poll.due(7, null, 1501)) throw new AssertionError("Stale codec identity");
        poll.record(7, "next", "AAC", 1600);
        if (!poll.due(7, "next", 3100)) throw new AssertionError("Confirm after track change");
        poll.record(7, "next", "", 3100);
        if (!poll.due(7, "next", 4600)) throw new AssertionError("Retry unknown codec");
        poll.record(7, null, "AAC", 4600);
        poll.record(7, null, "AAC", 6100);
        if (!poll.due(7, null, 7600)) throw new AssertionError("Keep direct sessions fresh");
        poll.clear();
        if (!poll.name.isEmpty() || !poll.due(7, null, 6101)) throw new AssertionError("Clear on stop");
        if (!poll.begin(7, "first", 0) || poll.begin(7, "first", 0) || poll.begin(8, "next", 0))
            throw new AssertionError("Overlapping codec dumps");
        poll.clear();
        if (poll.begin(8, "next", 0)) throw new AssertionError("Clear must not start a second dump");
        poll.finish(7, "first", "AAC", 100);
        if (!poll.name(8, "next").isEmpty() || !poll.name(7, "next").isEmpty()
                || !"AAC".equals(poll.name(7, "first")) || !poll.begin(8, "next", 101))
            throw new AssertionError("Late codec labelled another track");

        String song = track(10157, 17);
        String clients = "Processes:\nPid: 2072\nClient:\nName: c2.dolby.eac3.decoder.eac3-joc\n"
                + "Resources:\nnon-secure-codec/hw-audio-codec:[]:1\n";
        String aac = clients.replace("c2.dolby.eac3.decoder.eac3-joc", "c2.android.aac.decoder");
        String logs = "Events logs (most recent at top):\n" + aac;
        Players.Result owner = Players.inspect(new BufferedReader(new StringReader("players:\n" + song + "\n")), 10157);
        if (owner.pid != 2072 || !"E-AC-3 JOC".equals(Players.codec(
                new BufferedReader(new StringReader(clients + logs)), owner.pid))) throw new AssertionError();
        for (String uncertain : new String[]{logs, clients + aac, clients.replace("2072", "2073"),
                clients.replace("hw-audio", "hw-video"), clients + aac.replace("aac", "unknown")}) {
            if (!Players.codec(new BufferedReader(new StringReader(uncertain)), owner.pid).isEmpty())
                throw new AssertionError("Unexpected decoder match");
        }
        String spatial = song.replace("CONTENT_TYPE_MUSIC", "CONTENT_TYPE_UNKNOWN")
                .replace("mutedState:none", "mutedState:none  FormatInfo{isSpatialized=true, "
                        + "channelMask=0x2d63f, sampleRate=48000}");
        String stereo = spatial.replace("true", "false").replace("0x2d63f", "0x3");
        String pause = stereo.replace("started", "paused");
        String active = key(stereo);
        Players.Result emptyDevice = Players.inspect(new BufferedReader(new StringReader(
                "players:\n" + stereo.replace("[2]", "[]") + "\n")), 10157);
        if (emptyDevice.track != null || emptyDevice.reclaimTrack == null
                || active.equals(emptyDevice.reclaimTrack)) throw new AssertionError("Missing device ID");
        if (active == null || !active.equals(key(pause)) || key(pause + pause) != null
                || key(pause + track(10158, 17)) != null || key(pause.replace("paused", "stopped")) != null)
            throw new AssertionError("Only explicit, unambiguous pauses are reusable");
        for (String changed : new String[]{spatial, pause.replace("2072", "2073"),
                pause.replace("piid:31", "piid:32"), pause.replace("[2]", "[4]"),
                pause.replace("10157", "10158"), pause.replace("sessionId:17", "sessionId:18")})
            if (active.equals(key(changed))) throw new AssertionError("Stale track identity");
        route(stereo, true);
        route(stereo + spatial, false);
        route(stereo + track(10158, 17), false);
        route(stereo.replace("0x3", "0x3f"), false);
        String routedStereo = stereo.replace("false", "true");
        route(routedStereo, true);
        if (!Players.inspect(new BufferedReader(new StringReader("players:\n" + routedStereo + "\n")),
                10157).routedStereo) throw new AssertionError("Expected spatializer route");
        String bluetooth = routedStereo.replace("48000", "44100");
        route(bluetooth, true);
        if (!Players.inspect(new BufferedReader(new StringReader("players:\n" + bluetooth + "\n")),
                10157).routedStereo) throw new AssertionError("Expected spatialized 44.1 kHz stereo");
        route(bluetooth.replace("44100", "88200"), true);
        String hiRes = bluetooth.replace("44100", "96000");
        route(hiRes, true);
        if (!Players.inspect(new BufferedReader(new StringReader("players:\n" + hiRes + "\n")),
                10157).routedStereo) throw new AssertionError("Expected spatialized 96 kHz stereo");
        route(bluetooth.replace("44100", "176400"), true);
        route(bluetooth.replace("44100", "192000"), true);
        route(bluetooth.replace("44100", "32000"), false);
        route(bluetooth.replace("0x3", "0x3f"), false);
        route(bluetooth + track(10158, 17), false);
        route(routedStereo + stereo, true);
        route(routedStereo + spatial, false);
        route(routedStereo + track(10158, 17), false);
        route(routedStereo.replace("started", "paused"), false);
        route(routedStereo.replace("0x3", "0x3f"), false);
        route(song, false);
        route(spatial, false, true);
        route(spatial + spatial, false, true);
        route(spatial.replace("48000", "44100"), false);
        route(spatial.replace("48000", "96000"), false);
        route(spatial.replace("true", "false"), false);
        Players.Result stale = Players.inspect(new BufferedReader(new StringReader(
                "players:\n" + spatial.replace("true", "false") + "\n")), 10157);
        if (stale.nativeChannels() != 0 || !stale.unspatializedAtmos)
            throw new AssertionError("Missed unspatialized Atmos");
        Players.Result okAtmos = Players.inspect(new BufferedReader(new StringReader(
                "players:\n" + spatial + "\n")), 10157);
        if (okAtmos.unspatializedAtmos) throw new AssertionError("Unexpected unspatialized Atmos");
        Players.Result okStereo = Players.inspect(new BufferedReader(new StringReader(
                "players:\n" + stereo + "\n")), 10157);
        if (okStereo.unspatializedAtmos) throw new AssertionError("Unexpected unspatialized Atmos on stereo");
        route(spatial.replace("0x2d63f", "0x3f"), false);
        route(spatial.replace("started", "paused"), false);
        route(spatial + track(10158, 17), false);
        route(spatial + track(10157, 18), false);
        route(spatial + song, false);
        route(spatial + stereo, false);
        expect(17, spatial);
        expect(0, spatial.replace("started", "paused"));
        expect(17, "(not logged)" + song + song);
        expect(17, track(10158, 18) + song);
        expect(0, track(101570, 17) + track(10157, 0));
        expect(0, song.replace("started", "paused"));
        expect(0, song.replace("USAGE_MEDIA", "USAGE_ALARM"));
        expect(Players.MULTIPLE, song + track(10157, 18));
        expect(Players.MULTIPLE, track(10158, 17) + song);
        expect(Players.UNAVAILABLE, song + "unknown format\n");
        expect(0, "");
        String paused = "Output thread 0x0 (MIXER):\n activeTracks:1 configEvents:0 standby:yes\n"
                + " Type Id Active Client(pid/uid) Session Port\n S 31 yes 123/ 10157 17 12 A\n";
        if (!standby(paused) || !standby(paused.replace("S 31", "31"))
                || standby(paused.replace("standby:yes", "standby:no"))
                || standby(paused.replace(" yes ", " no "))
                || standby(paused.replace("10157", "10158"))
                || standby(paused.replace(" 17 ", " 170 "))
                || standby(paused.replace(" S 31", " Local log:\n S 31"))
                || standby(paused.replace(" S 31", "Output thread 2\n S 31")))
            throw new AssertionError("standby track matching");
    }

    private static boolean standby(String dump) throws Exception {
        return Players.inStandby(new BufferedReader(new StringReader(dump)), 10157, 17);
    }
}
