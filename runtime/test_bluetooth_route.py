import unittest

from bluetooth_route import inspect_route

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


class BluetoothRoute(unittest.TestCase):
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
