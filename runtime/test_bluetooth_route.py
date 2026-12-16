import unittest

from bluetooth_route import analyze, inspect_route

PLAYER = """  players:
  AudioPlaybackConfiguration piid:12 deviceIds:[3] type:android.media.AudioTrack u/pid:111/222 state:started attr:AudioAttributes: usage=USAGE_MEDIA flags=0x800 sessionId:333 mutedState:none FormatInfo{isSpatialized=true, channelMask=0x2d63f, sampleRate=48000}

"""
CODEC = """Processes:
  Pid: 222
    Client:
      Name: c2.dolby.eac3.decoder.eac3-joc
      Resources:
        non-secure-codec/hw-audio-codec:[]:1
"""
OUTPUT = """Output thread 0x1234, type 7 (SPATIALIZER):
  Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
  98 yes 222/ 111 333 82 A 0x400 00000001 0002D63F 48000
  Effect ID 1:
    Session State Registered Internal Enabled Suspended:
    -0001 003 y n y n
    - name: Oplus Spatializer Effect
  Effect ID 2:
    Session State Registered Internal Enabled Suspended:
    00333 003 y n y n
    - name: Atmos EQ Studio
"""


def configured(frames="04096", device="BLUETOOTH_A2DP"):
    def port(direction, mask):
        return (f"\t\t- {direction} configuration:\n"
                "\t\t\tBuffer     Frames  Smp rate Channels Format\n"
                f"\t\t\t0x1234 {frames}   48000    {mask}      5 (AUDIO_FORMAT_PCM_FLOAT)\n")

    source = port("Input", "0002d63f")
    studio = source + port("Output", "0002d63f")
    spatializer = source + port("Output", "00000003")
    return OUTPUT.replace("BLUETOOTH_A2DP", device).replace(
        "  Effect ID 2:", spatializer + "  Effect ID 2:") + studio


class BluetoothRoute(unittest.TestCase):
    def test_bluetooth_mixer_is_not_a_spatializer(self):
        player = PLAYER.replace("true", "false")
        mixer = OUTPUT.split("  Effect ID")[0].replace("(SPATIALIZER)", "(MIXER)")
        mixer += "  Channel count: 2\n  Normal frame count: 960\n"
        issues, period = analyze(111, player, CODEC, mixer, True)
        self.assertEqual(issues, ["JOC / 7.1.4 input / stereo BLUETOOTH_A2DP mixer / spatializer inactive"])
        self.assertIsNone(period)
        for output in (mixer + mixer, mixer.replace("count: 2", "count: 6"),
                       mixer.replace("A2DP", "SPEAKER"), mixer.replace("333", "334")):
            self.assertNotIn("stereo", str(inspect_route(111, player, CODEC, output)))
        self.assertNotIn("stereo", str(inspect_route(111, player, "", mixer)))

    def test_effect_period(self):
        for frames, period in [("04096", "85.33"), ("00960", "20.00"), ("00480", "10.00")]:
            for device in ("BLUETOOTH_A2DP", "BLE_HEADSET", "WIRED_HEADPHONE", "USB_HEADSET"):
                output = configured(frames, device) + "- " + OUTPUT
                issues, report = analyze(111, PLAYER, CODEC, output, True)
                self.assertEqual(issues, [])
                self.assertEqual(report, f"{device} / {int(frames)} frames at 48 kHz / {period} ms per block")
        self.assertTrue(inspect_route(111, PLAYER, CODEC, configured(device="USB_HEADSET")))

    def test_no_inferred_period(self):
        full = configured()
        for output in (OUTPUT + "  HAL frame count: 4096\n", configured("00000"),
                       full.replace("04096", "00960", 1), configured(device="SPEAKER"),
                       full.replace("00000003", "0002d63f"), full.replace("   48000", "   44100", 1),
                       full.replace("PCM_FLOAT", "PCM_16_BIT", 1),
                       full.replace("A2DP)", "A2DP), 0x2 (AUDIO_DEVICE_OUT_SPEAKER)"),
                       full + full[full.index("  Effect ID 2:"):],
                       OUTPUT + "- " + full):
            issues, report = analyze(111, PLAYER, CODEC, output, True)
            self.assertTrue(issues)
            self.assertIsNone(report)

    def test_shared_output(self):
        row = "  99 yes 444/ 555 666 83 A 0x400 00000001 00000003 48000\n"
        for extra in (row, row.replace("444/ 555 666", "222/ 111 333")):
            self.assertIn("Multiple active tracks share the spatializer output",
                          inspect_route(111, PLAYER, CODEC, OUTPUT + extra))
        for extra in (row.replace("yes", "no"), "Output thread 0x1235, type 0 (MIXER):\n" + row):
            self.assertFalse(inspect_route(111, PLAYER, CODEC, OUTPUT + extra))

    def test_headphones(self):
        for device in ["BLUETOOTH_A2DP", "BLUETOOTH_A2DP_HEADPHONES", "BLE_HEADSET"]:
            self.assertFalse(inspect_route(111, PLAYER, CODEC, OUTPUT.replace("BLUETOOTH_A2DP", device)))

    def test_false_positives(self):
        for audio in [PLAYER.replace("started", "paused"), PLAYER.replace("true", "false"),
                      PLAYER.replace("2d63f", "3"), PLAYER.replace("111/", "112/")]:
            self.assertTrue(inspect_route(111, audio, CODEC, OUTPUT))
        for resources in ["Events logs\n" + CODEC, CODEC.replace("222", "221"),
                          CODEC + CODEC.replace("eac3-joc", "other")]:
            self.assertTrue(inspect_route(111, PLAYER, resources, OUTPUT))
        for old, new in [("BLUETOOTH_A2DP", "SPEAKER"), ("yes", "no"), ("00333", "00332"),
                         ("y n y n", "y n n n"), ("222/", "221/"), ("SPATIALIZER", "MIXER")]:
            self.assertTrue(inspect_route(111, PLAYER, CODEC, OUTPUT.replace(old, new)))
