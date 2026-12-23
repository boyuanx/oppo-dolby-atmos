"""A temporary directory that stands in for the phone in the root-script tests.

Scripts run unmodified except that Android's absolute paths point below the
temporary root. HOOK_SHELL selects the shell. CI repeats the tests under mksh,
the basis of Android's /system/bin/sh.
"""
import fcntl
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time

SHELL = shutil.which(os.environ.get("HOOK_SHELL", "sh"))
if SHELL is None:
    raise RuntimeError("HOOK_SHELL is not installed")
# Leave paths alone when they follow a variable, a glob or another component.
ANDROID = re.compile(r"(?<![\w}*.])/(system|data|vendor|odm|proc|apex)(?=/)")
TOOLS = ("awk", "cat", "chmod", "cmp", "cp", "cut", "date", "env", "find", "grep", "head", "ln", "mkdir", "mktemp", "mv",
         "printf", "readlink", "rm", "rmdir", "sed", "sort", "touch")
STUBS = {
    "getprop": 'cat "$ROOT/props/$1" 2>/dev/null || echo',
    "getenforce": "echo Enforcing",
    "pgrep": "exit 1",
    "chcon": ":",
    "chown": ":",
    "sleep": 'echo "$1" >> "$ROOT/sleeps"; exec %s "$PAUSE"' % shutil.which("sleep"),
    "timeout": 'shift; exec "$@"',
    # Follow links because the tests use them in place of bind mounts.
    "stat": 'exec %s %s "$3"' % (shutil.which("stat"), "-L -f %Lp" if sys.platform == "darwin" else "-L -c %a"),
}


class Phone:
    def __init__(self, test, pause=0.05):
        tmp = tempfile.TemporaryDirectory()
        test.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.pause = pause
        self.bin = self.root / "system/bin"
        for folder in (self.bin, self.root / "props", self.root / "proc", self.root / "data/adb/modules"):
            folder.mkdir(parents=True)
        for tool in TOOLS:
            (self.bin / tool).symlink_to(shutil.which(tool))
        for name, body in STUBS.items():
            self.stub(name, body)
        # A wrapper keeps mksh from switching modes when it is started as sh.
        self.stub("sh", f'exec {SHELL} "$@"')
        python = f"#!{sys.executable} -IS\n"
        self.write(self.bin / "flock", python + "import fcntl, sys\ntry:\n"
                   "    fcntl.flock(int(sys.argv[-1]), fcntl.LOCK_EX | fcntl.LOCK_NB)\n"
                   "except BlockingIOError:\n    sys.exit(1)\n")
        self.write(self.bin / "sha256sum", python + "import hashlib, sys\nfor name in sys.argv[1:] or ['-']:\n"
                   "    data = sys.stdin.buffer.read() if name == '-' else open(name, 'rb').read()\n"
                   "    print(hashlib.sha256(data).hexdigest() + '  ' + name)\n")

    @staticmethod
    def write(path, text):
        path.write_text(text, encoding="utf-8")
        path.chmod(0o755)

    def stub(self, name, body):
        self.write(self.bin / name, f'#!/bin/sh\nROOT="{self.root}" PAUSE={self.pause}\n{body}\n')

    def rewrite(self, text):
        # Name the stub because sleep is a builtin in mksh.
        text = re.sub(r'\bsleep (?=["\d])', "/system/bin/sleep ", text)
        text = ANDROID.sub(lambda match: f"{self.root}/{match[1]}", text)
        # APEX is a suffix of both the module's system tree and /proc/1/root.
        return text.replace(f"APEX={self.root}/apex/", "APEX=/apex/")

    def codec_platform(self, xml):
        """Model the stock bind mount with a symlink to the active version."""
        self.prop("ro.build.display.id", "CPH2841_17.3.9.999(EX01)")
        apex = self.root / "apex"
        apex.mkdir()
        namespace = self.root / "proc/1/root"
        namespace.mkdir(parents=True)
        (namespace / "apex").symlink_to(apex)
        self.info = apex / "apex-info-list.xml"
        self.info.write_text('<apex-info moduleName="com.android.media.swcodec" '
                             'versionCode="372042380" isActive="true"/>\n')
        self.view = apex / "com.android.media.swcodec"
        self.stock = apex / "com.android.media.swcodec@372042380"
        self.view.symlink_to(self.stock)
        for folder in ("bin", "lib64", "etc/seccomp_policy"):
            (self.stock / folder).mkdir(parents=True)
        self.write(self.stock / "bin/mediaswcodec", "stock")
        (self.stock / "etc/media_codecs.xml").write_bytes(xml)
        self.policy = self.stock / "etc/seccomp_policy/mediaswcodec.policy"
        calls = ("futex ioctl close dup ppoll fstat newfstatat munmap prctl clone exit lseek "
                 "rt_sigprocmask openat write read pread64 exit_group rt_sigreturn")
        self.policy.write_text("".join(f"{call}: 1\n" for call in calls.split()) +
                               "mmap: arg2 in ~PROT_EXEC || arg2 in ~PROT_WRITE\n"
                               "mprotect: arg2 in ~PROT_EXEC || arg2 in ~PROT_WRITE\n")
        self.mount = self.root / "data/adb/modules/magic_mount_rs"
        self.mount.mkdir()
        self.write(self.mount / "meta-mm", "#!/bin/sh\nexit 1\n")
        self.config = self.root / "data/adb/magic_mount/config.toml"
        self.config.parent.mkdir()
        self.config.write_text('mountsource = "KSU"\numount = false\npartitions = ["apex"]\nextra_mount = []\n')

    def module(self, name, scripts):
        """Install {file name: text} as a module and return its directory."""
        folder = self.root / "data/adb/modules" / name
        folder.mkdir()
        for file, text in scripts.items():
            self.write(folder / file, self.rewrite(text))
        return folder

    def prop(self, name, value):
        (self.root / "props" / name).write_text(value + "\n")

    def run(self, script, *args):
        return subprocess.run([str(self.bin / "sh"), str(script), *args], text=True, timeout=60,
                              stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              env={"PATH": f"{self.bin}:/usr/bin:/bin"})


def lock(path):
    """Take the lock a running script would hold. Close the result to drop it."""
    handle = open(path, "a")
    try:
        fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        handle.close()
        raise
    return handle


def wait(condition, seconds=10):
    end = time.monotonic() + seconds
    while not condition():
        if time.monotonic() > end:
            raise AssertionError("Timed out")
        time.sleep(0.02)
