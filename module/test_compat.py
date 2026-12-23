"""Exercise the native ABI checker on host with tiny NDK-built arm64 fixtures."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


HERE = Path(__file__).resolve().parent
FACTORIES = (HERE.parent / "evidence/software-store/factories.txt").read_text().splitlines()
APEX = Path("apex/com.android.media.swcodec")
EFFECT = "android.hardware.audio.effect-V3-ndk.so"
NDK = Path(os.environ.get("ANDROID_NDK_HOME", Path.home() / "Library/Android/sdk/ndk/30.0.14904198"))
HOST = os.environ.get("NDK_HOST_TAG", "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64")
TOOL = NDK / "toolchains/llvm/prebuilt" / HOST


@unittest.skipUnless((TOOL / "bin/ld.lld").is_file() and shutil.which("c++"), "requires NDK and host C++20")
class Compatibility(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        work = Path(tmp.name)
        cls.host = work / "compat"
        cls.fixture = work / "fixture"
        (work / "stock_factories.inc").write_text("".join(f'"{f}",\n' for f in FACTORIES))
        include = TOOL / "sysroot/usr/include"
        # Apple SDK lacks elf.h. Keep the NDK headers behind all host headers.
        subprocess.run(["c++", "-std=c++20", "-Wall", "-Wextra", "-Werror", "-I", work,
                        "-idirafter", include, "-idirafter", include / "aarch64-linux-android",
                        HERE / "compat.cpp", "-o", cls.host], check=True)

        def compile_c(name, source):
            obj = work / f"{name}.o"
            subprocess.run([TOOL / "bin/clang", "--target=aarch64-linux-android", "-x", "c", "-fPIC",
                            "-c", "-", "-o", obj], input=source, text=True, check=True)
            return obj

        def link(path, obj, *libs, flags=()):
            path.parent.mkdir(parents=True, exist_ok=True)
            kind = (["-shared", "-soname", path.name] if path.suffix == ".so" else
                    ["-pie", "-e", "main", "--dynamic-linker=/system/bin/linker64"])
            subprocess.run([TOOL / "bin/ld.lld", *kind, *flags, obj, *libs, "-o", path], check=True)
            return path

        provider = compile_c("provider", "void api(void) {}")
        effect = compile_c("effect", """
            extern void api(void);
            extern void optional(void) __attribute__((weak));
            void createEffect(void) { api(); if (optional) optional(); }
            void queryEffect(void) {}
            void destroyEffect(void) {}
        """)
        factory = compile_c("factory", "void CreateCodec2Factory(void) {} void DestroyCodec2Factory(void) {}")
        service = compile_c("service", "extern void api(void); int main(void) { api(); return 0; }")
        versions = work / "versions"
        versions.write_text("API_1 { global: api; };")
        module = cls.fixture / "module"
        aidl = link(cls.fixture / "vendor/lib64" / EFFECT, provider, flags=["--version-script", versions])
        log = link(cls.fixture / "system/lib64/liblog.so", provider)
        link(module / "libatmoseqlab.so", effect, aidl, log)
        for file in ("libstudiolfe.so", "libswspatializeraidl.so", "libdapparamstorage.so",
                     "libspatializerparamstorage.so", "libdlbpreg.so", "libdmshal.so",
                     "vendor.dolby.dms-V1-ndk.so", "vendor.dolby.hardware.dms@2.0.so"):
            link(module / "spatial" / file, effect, aidl)
        stock = cls.fixture / APEX / "lib64"
        for file in FACTORIES:
            link(stock / file, factory)
        codec = link(stock / "libcodec2_aidl_V2.so", provider)
        c2 = link(stock / "android.hardware.media.c2-V2-ndk.so", provider)
        overlay = module / "system" / APEX
        store = link(overlay / "lib64/libcodec2_store_dolby.so", provider, log)
        link(overlay / "bin/mediaswcodec", service, codec, c2, store)
        for file in ("libcodec2_soft_ddpdec.so", "libdapparamstorage.so", "libdeccfg.so", "libdmshal.so"):
            link(overlay / "lib64" / file, factory, log)

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "root"
        shutil.copytree(self.fixture, self.root)
        self.module = self.root / "module"
        self.eq = self.module / "libatmoseqlab.so"
        self.vendor = self.root / "vendor/lib64"
        self.stock = self.root / APEX

    def verify(self, mode, error=None):
        result = subprocess.run([self.host, mode, self.module, self.stock if mode == "decoder" else self.vendor],
                                env={**os.environ, "COMPAT_TEST_ROOT": str(self.root)}, text=True, capture_output=True)
        self.assertEqual(result.returncode, int(bool(error)), result.stderr)
        if error:
            self.assertIn(error, result.stderr)

    def test_both_payloads_and_eq_only(self):
        self.verify("decoder")
        self.verify("effects")
        shutil.rmtree(self.module / "spatial")
        self.verify("effects")

    def test_spatial_payload_must_be_complete(self):
        (self.module / "spatial/libdlbpreg.so").unlink()
        self.verify("effects", "libdlbpreg.so")

    def test_spatial_without_lfe_requires_explicit_legacy_renderer(self):
        script = self.module / "spatial.sh"
        (self.module / "spatial/libstudiolfe.so").unlink()
        script.write_text("#!/system/bin/sh\nlib=libstudiolfe.so\n")
        self.verify("eq")  # A spatial failure leaves the EQ fallback available.
        self.verify("effects", "libstudiolfe.so")
        script.write_text("#!/system/bin/sh\nlib=libswspatializeraidl.so\n")
        self.verify("effects")
        shutil.rmtree(self.module / "spatial")
        self.verify("effects", "missing payload")

    def test_factory_and_aidl_interfaces(self):
        factory = self.stock / "lib64" / FACTORIES[-1]
        factory.write_bytes(factory.read_bytes().replace(b"CreateCodec2Factory", b"CreateCodec3Factory"))
        self.verify("decoder", "CreateCodec2Factory")
        factory.unlink()
        self.verify("decoder", FACTORIES[-1])
        self.eq.write_bytes(self.eq.read_bytes().replace(b"effect-V3", b"effect-V2"))
        self.verify("eq", "AIDL V3")
        self.verify("effects", "AIDL V3")

    def test_only_direct_exports_and_correct_version(self):
        aidl = self.vendor / EFFECT
        original = aidl.read_bytes()
        # liblog also exports api, but only this library defines api@API_1.
        for old, new in [(b"API_1", b"API_2"), (b"api\0", b"xyz\0")]:
            aidl.write_bytes(original.replace(old, new))
            self.verify("effects", "unresolved api@API_1")
        aidl.write_bytes(original.replace(b"effect-V3", b"effect-V2"))
        self.verify("effects", "SONAME")

    def test_missing_provider_cannot_fall_back_to_another_directory(self):
        log = self.root / "system/lib64/liblog.so"
        log.rename(self.vendor / log.name)
        self.verify("effects", "liblog.so")

    def test_reject_symlink_and_non_regular_file(self):
        aidl = self.vendor / EFFECT
        actual = aidl.rename(self.vendor / "alias")
        aidl.symlink_to(actual)
        self.verify("effects", "invalid file")
        aidl.unlink()
        aidl.mkdir()
        self.verify("effects", "invalid file")

    def test_missing_unversioned_import(self):
        service = self.module / "system" / APEX / "bin/mediaswcodec"
        service.write_bytes(service.read_bytes().replace(b"api\0", b"xyz\0"))
        self.verify("decoder", "unresolved xyz")

    def test_invalid_elf(self):
        data = self.eq.read_bytes()
        for bad in [data[:63], data[:18] + b"\x3e\0" + data[20:], data[:-1],
                    data[:40] + b"\xff" * 8 + data[48:]]:
            self.eq.write_bytes(bad)
            self.verify("effects", "invalid arm64 ELF")
