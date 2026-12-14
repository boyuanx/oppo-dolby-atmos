"""Build two versions of an empty, updateable APEX for the disposable SDK lab.

No binaries, services, config fragments or permissions. Both versions use one
temporary pair of signing identities, discarded when the build ends.
"""
import hashlib
import os
from pathlib import Path
import secrets
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_STORED

PACKAGE = "local.audio.lifecycle"
SDK = Path.home() / "Library/Android/sdk"
TOOLS = SDK / "build-tools/36.0.0"


def build(lab):
    output = lab / "reg9/lifecycle"
    output.mkdir(mode=0o700)
    with TemporaryDirectory(dir=output) as tmp:
        root = Path(tmp)
        def run(*args, **kwargs):
            subprocess.run(args, cwd=root, check=True, **kwargs)

        avb = (sys.executable, lab / "avbtool.py")
        run("openssl", "genrsa", "-out", "payload.pem", "4096")
        run(*avb, "extract_public_key", "--key", "payload.pem", "--output", "apex_pubkey")
        env = dict(os.environ, LAB_PASS=secrets.token_hex(16))
        run(Path(os.environ["JAVA_HOME"]) / "bin/keytool", "-genkeypair", "-keystore", "outer.p12",
            "-storepass:env", "LAB_PASS", "-keyalg", "RSA", "-keysize", "3072", "-alias", "lab",
            "-dname", "CN=Disposable AVD test", "-validity", "30", env=env)
        for version in (1, 2):
            # ApexManifest: name, version, supportsRebootlessUpdate (fields 1, 2, 13).
            pb = bytes([10, len(PACKAGE)]) + PACKAGE.encode() + bytes([16, version, 104, 1])
            (root / "apex_manifest.pb").write_bytes(pb)
            (root / "AndroidManifest.xml").write_text(
                f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
                f'package="{PACKAGE}" android:versionCode="{version}">'
                '<application android:hasCode="false"/></manifest>')
            run(TOOLS / "aapt2", "link", "--manifest", "AndroidManifest.xml",
                "-I", SDK / "platforms/android-36/android.jar", "--min-sdk-version", "36",
                "--target-sdk-version", "36", "-o", "base.apk")
            image = f"payload{version}.img"
            run(SDK / "platform-tools/mke2fs", "-q", "-t", "ext4", "-F", "-b", "4096",
                "-O", "^has_journal", "-m", "0", image, "1024",
                env=dict(os.environ, MKE2FS_CONFIG=str(SDK / "platform-tools/mke2fs.conf")))
            commands = ["write apex_manifest.pb /apex_manifest.pb"]
            for dest, label in [("/", "vendor_file"), ("/apex_manifest.pb", "vendor_apex_metadata_file")]:
                (root / label).write_bytes(f"u:object_r:{label}:s0\0".encode())
                commands += [f"ea_set -f {label} {dest} security.selinux",
                             f"set_inode_field {dest} uid 0", f"set_inode_field {dest} gid 0"]
            run("debugfs", "-w", "-f", "-", image, input=("\n".join(commands)+"\n").encode())
            run("e2fsck", "-fn", image)
            run(*avb, "add_hashtree_footer", "--do_not_generate_fec", "--algorithm", "SHA256_RSA4096",
                "--hash_algorithm", "sha256", "--key", "payload.pem", "--prop", "apex.key:" + PACKAGE,
                "--salt", hashlib.sha256(pb).hexdigest(), "--image", image)
            run(*avb, "verify_image", "--image", image, "--key", "payload.pem")
            with ZipFile(root / "base.apk") as meta, ZipFile(root / "bundle.zip", "w", ZIP_STORED) as apk:
                apk.write(root / image, "apex_payload.img")
                for name in ("apex_manifest.pb", "apex_pubkey"):
                    apk.write(root / name, name)
                for name in meta.namelist():
                    apk.writestr(name, meta.read(name))
            run(TOOLS / "zipalign", "-f", "4096", "bundle.zip", "aligned.zip")
            target = output / f"v{version}.apex"
            run(TOOLS / "apksigner", "sign", "--ks", "outer.p12", "--ks-pass", "env:LAB_PASS",
                "--alignment-preserved", "true", "--align-file-size", "--v1-signing-enabled", "false", "--v4-signing-enabled", "false", "--out", target, "aligned.zip", env=env)
            run(TOOLS / "apksigner", "verify", target)
            run(TOOLS / "zipalign", "-c", "4096", target)
            print(version, hashlib.sha256(target.read_bytes()).hexdigest())


if __name__ == "__main__":
    build(Path(sys.argv[1]).resolve())
