from copy import deepcopy
import unittest

from discovery import compare, seconds


class ComparisonTests(unittest.TestCase):
    def setUp(self):
        self.old = dict(boot_hash="first", uptime_s=600.5, build="test", declared_instances=["default"],
                        stores={"default": {"live": True, "declared": True}},
                        decoders={"audio/eac3-joc": None}, direct={"18": False},
                        apple_audio_check=False,
                        processes={"servicemanager": {"age_s": 599, "pid": 100, "start_ticks": 100},
                                   "mediaserver": {"age_s": 530, "pid": 120, "start_ticks": 7000}})
        self.new = deepcopy(self.old)
        self.new["uptime_s"] += 120
        for proc in self.new["processes"].values():
            proc["age_s"] += 120

    def test_elapsed_format(self):
        self.assertEqual(seconds("01:20"), 80)
        self.assertEqual(seconds("11:55:59"), 42959)
        self.assertEqual(seconds("1-02:03:04"), 93784)

    def test_no_change(self):
        self.assertEqual(compare(self.old, self.new)["changes"], {})
        self.assertEqual(set(compare(self.old, self.new)["processes"].values()), {"continuous"})

    def test_partial_restart(self):
        self.new["processes"]["mediaserver"] = {"pid": 200, "age_s": 20}
        result = compare(self.old, self.new)
        self.assertTrue(result["same_kernel_boot"])
        self.assertEqual(result["processes"], {"mediaserver": "restarted", "servicemanager": "continuous"})

    def test_pid_reused(self):
        self.new["processes"]["mediaserver"]["age_s"] = 10
        self.new["processes"]["mediaserver"]["start_ticks"] = 71000
        self.assertEqual(compare(self.old, self.new)["processes"]["mediaserver"], "restarted")

    def test_slow_snapshot(self):
        self.old["processes"]["mediaserver"]["age_s"] += 5
        self.assertEqual(compare(self.old, self.new)["processes"]["mediaserver"], "continuous")

    def test_unknown_start(self):
        del self.old["processes"]["mediaserver"]["start_ticks"]
        self.assertEqual(compare(self.old, self.new)["processes"]["mediaserver"], "start time unknown")

    def test_kernel_restart(self):
        self.new["boot_hash"] = "second"
        self.new["uptime_s"] = 40
        result = compare(self.old, self.new)
        self.assertFalse(result["same_kernel_boot"])
        self.assertEqual(set(result["processes"].values()), {"different kernel boot"})

    def test_missing_process(self):
        del self.new["processes"]["mediaserver"]
        self.assertEqual(compare(self.old, self.new)["processes"]["mediaserver"], "observation missing")

    def test_store_does_not_imply_decoder(self):
        self.new["declared_instances"].append("default9")
        self.new["stores"]["default9"] = {"live": True, "declared": True}
        self.assertEqual(set(compare(self.old, self.new)["changes"]), {"stores", "declared_instances"})

    def test_route_only(self):
        self.old["music_route"] = ["speaker"]
        self.new["music_route"] = ["hdmi"]
        self.new["direct"]["18"] = True
        self.new["apple_audio_check"] = True
        self.assertEqual(set(compare(self.old, self.new)["changes"]), {"music_route", "direct", "apple_audio_check"})

    def test_out_of_order(self):
        with self.assertRaises(ValueError):
            compare(self.new, self.old)


if __name__ == "__main__":
    unittest.main()
