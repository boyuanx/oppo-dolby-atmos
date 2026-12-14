"""Replay the MMRS emulator transition, public controls and rollback."""
import hashlib
import json
from pathlib import Path
import re
import unittest

from accept import check

LAB = Path(__file__).resolve().parents[1] / "evidence/mmrs-swcodec/service"


def processes(text):
    return {name: (pid, start) for name, pid, start in
            re.findall(r"^([a-z_.]+) (\d+) (\d+)$", text, re.M)}


def files(text):
    return {path: digest for digest, path in
            re.findall(r"^([a-f0-9]{64})  (\S+)$", text, re.M)}


class MountedService(unittest.TestCase):
    lab = LAB

    def log(self, name):
        return (self.lab / (name + ".log")).read_text()

    def test_process_identity(self):
        phases = "before mounted live refreshed afterfull restored".split()
        states = [processes(self.log(name)) for name in phases]
        before, mounted, live, refreshed, end, restored = states
        self.assertEqual(before, mounted)
        self.assertEqual(refreshed, end)
        for name in ("system_server", "audioserver", "vold", "servicemanager"):
            self.assertEqual(len({s[name] for s in states}), 1)
        codec = "media.swcodec"
        self.assertEqual(live[codec], refreshed[codec])
        self.assertEqual(len({s[codec] for s in (before, live, restored)}), 3)
        self.assertEqual(before["mediaserver"], live["mediaserver"])
        self.assertNotEqual(live["mediaserver"], refreshed["mediaserver"])
        self.assertNotEqual(end["mediaserver"], restored["mediaserver"])
        self.assertRegex(self.log("launch"), rf'\b{live[codec][0]}\s+\d+ I SwCodecLab: software v2 expanded=1 registration=0')
        for phase in phases:
            data = self.log(phase)
            self.assertTrue(data.startswith("running\nEnforcing\n"))
            self.assertIn("u:r:mediaswcodec:s0", data)
            self.assertIn("Seccomp:\t2\nSeccomp_filters:\t1", data)
            self.assertIn("u:object_r:mediaswcodec_exec:s0", data)
            pid = processes(data)[codec][0]
            hashes = files(data)
            expected = files(self.log("before")) if phase == "mounted" else hashes
            self.assertEqual(hashes[f"/proc/{pid}/exe"], expected["bin/mediaswcodec"])
            for view in ("1", pid):
                self.assertEqual(hashes[f"/proc/{view}/root/apex/com.android.media.swcodec/bin/mediaswcodec"],
                                 hashes["bin/mediaswcodec"])

    def expected_libraries(self):
        return files((LAB.parents[1] / "oppo-software-lab/live.sha256").read_text())

    def test_mount_and_recovery(self):
        expected = self.expected_libraries()
        self.assertEqual(len(expected), 102)
        for phase in ("mounted", "live", "afterfull"):
            data = self.log(phase)
            self.assertIn(" - tmpfs KSU ", data)
            self.assertEqual({k[6:]: v for k, v in files(data).items() if k.startswith("lib64/")}, expected)
        for lib in ("libcodec2_store_dolby.so", "libdmshal.so"):
            self.assertIn("/apex/com.android.media.swcodec/lib64/" + lib, self.log("afterfull").splitlines())
        stock = []
        for phase in ("before", "restored"):
            data = self.log(phase)
            self.assertNotIn(" /apex/com.android.media.swcodec/", data)
            self.assertNotIn("libdmshal.so", data)
            self.assertNotIn("libcodec2_store_dolby.so", data)
            stock.append({k: v for k, v in files(data).items() if not k.startswith("/")})
        self.assertEqual(sum(k.startswith("lib64/") for k in stock[0]), 97)
        self.assertEqual(*stock)
        self.assertIn("cleanup-ok", self.log("cleanup"))

    def test_public_results(self):
        for phase in ("baseline", "mounted", "immediate", "retry", "rollback"):
            rows = (self.lab / phase / "public.jsonl").read_text().splitlines()
            end = json.loads(rows[-1])
            self.assertEqual(end["event"], "completed")
            self.assertEqual(end["aac_control"], "success")
            self.assertEqual(end["decoder_discovery"], "unavailable")
            self.assertEqual(end["dolby_joc"], "unavailable")
        for phase in ("before-native", "restored-native"):
            self.assertIn("remote=c2.dolby.eac3.decoder create=2 owner=-", self.log(phase))
        for phase, encrypted in (("clear", False), ("encrypted", True),
                                 ("full-clear", False), ("full", True)):
            rows = [json.loads(s) for s in (self.lab / phase / "public.jsonl").read_text().splitlines()]
            result = check(self.log("remote"), rows, "software", self.log(phase + "/codec"),
                           "mime" if encrypted else "name", phase.startswith("full"), encrypted)
            self.assertTrue(all(result.values()), (phase, result))


class SevenFiles:

    def expected_libraries(self):
        stock = {k[6:]: v for k, v in files(self.log("before")).items() if k.startswith("lib64/")}
        donor = files((LAB.parents[1] / "software-dms/quiet.sha256").read_text())
        self.assertEqual(len(stock), 97)
        self.assertEqual(len(donor), 5)
        return {**stock, **{Path(k).name: v for k, v in donor.items()}}

    def test_seven_files(self):
        payload = {k.removeprefix("product/"): v for k, v in
                   files((self.lab / "files.sha256").read_text()).items()}
        stock = {k: v for k, v in files(self.log("before")).items() if not k.startswith("/")}
        self.assertEqual(len(payload), 7)
        self.assertEqual(payload.keys() & stock.keys(), {"bin/mediaswcodec", "etc/media_codecs.xml"})
        self.assertIn("platform=36 expanded=37 exact=1", self.log("launch"))
        for phase in ("mounted", "live", "refreshed", "afterfull"):
            active = {k: v for k, v in files(self.log(phase)).items() if not k.startswith("/")}
            self.assertEqual(active, {**stock, **payload})
        self.assertIn("8 /data/adb/magic_mount/umount.list", self.log("mount"))


class MinimalService(SevenFiles, MountedService):
    lab = LAB.with_name("minimal")

    def test_stock_inputs(self):
        phone, sdk = files(self.log("phone")), files(self.log("sdk"))
        self.assertNotEqual(phone["bin/mediaswcodec"], sdk["bin/mediaswcodec"])
        for name in ("etc/mediaswcodec.rc", "etc/seccomp_policy/mediaswcodec.policy"):
            self.assertEqual(phone[name], sdk[name])
        abi = files(self.log("abi"))
        for section in ("imports", "text", "rodata"):
            self.assertEqual(abi["phone.elf." + section], abi["sdk.elf." + section])
            self.assertNotEqual(abi["phone.reg." + section], abi["sdk.reg." + section])


class LooseFiles(SevenFiles, MountedService):
    lab = LAB.with_name("loose")

    def test_installer_metadata(self):
        payload = {k.removeprefix("product/"): v for k, v in
                   files((self.lab / "files.sha256").read_text()).items()}
        self.assertEqual((self.lab / "files.sha256").read_bytes(),
                         (MinimalService.lab / "files.sha256").read_bytes())
        for name in ("text", "metadata"):
            lines = self.log(name).splitlines()

            def rows(stage):
                records = [line.split() for line in lines if line.startswith(stage + " ")]
                self.assertEqual(len(records), 7)
                result = {r[1]: r[2:] for r in records}
                self.assertEqual(result.keys(), payload.keys())
                return result

            stock, defaults, adjusted = rows("stock"), rows("defaults"), rows("adjusted")
            library = next(s.split()[1:] for s in lines if s.startswith("template "))
            self.assertEqual(library, ["1000", "1000", "644", "u:object_r:system_lib_file:s0"])
            self.assertEqual(stock["bin/mediaswcodec"][:-1],
                             ["0", "2000", "755", "u:object_r:mediaswcodec_exec:s0"])
            for path, digest in payload.items():
                if name == "text":
                    digest = hashlib.sha256(f"inert {path}\n".encode()).hexdigest()
                self.assertEqual(defaults[path], ["0", "0", "644", "u:object_r:system_file:s0", digest])
                expected = library if path.startswith("lib64/") else stock[path][:-1]
                self.assertEqual(adjusted[path], expected + [digest])
            self.assertEqual(rows("moved"), adjusted)
            self.assertEqual(rows("projected"), adjusted)
            if name == "text":
                for phase in ("init", "codec", "restored"):
                    self.assertEqual(rows(phase), stock)
                self.assertEqual(lines[:4], lines[-4:])

    def test_direct_sources(self):
        prefix = "/apex/com.android.media.swcodec/"
        projected = {}
        for line in self.log("live").splitlines():
            fields = line.split()
            if len(fields) > 6 and fields[3].startswith("/adb/modules/sdk_lab/system/"):
                self.assertEqual(fields[3], "/adb/modules/sdk_lab/system" + fields[4])
                self.assertTrue(fields[4].startswith(prefix))
                flags = fields[5].split(",")
                self.assertIn("ro", flags)
                self.assertNotIn("noexec", flags)
                projected[fields[4][len(prefix):]] = fields[3]
        self.assertEqual(set(projected), {k.removeprefix("product/") for k in
                                         files((self.lab / "files.sha256").read_text())})
