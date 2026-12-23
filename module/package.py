"""Build a local CPH2841 KernelSU ZIP from separately supplied firmware."""
import argparse
import hashlib
from pathlib import Path
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

import rom

HERE = Path(__file__).resolve().parent
PREFIX = "system/apex/com.android.media.swcodec/"
PROBE = "5e85603348c32fd556994620ac519f16dfcfc0e48bf67f3f43be878f3a967f4d"
STOCK_XML = "ef788ca91abb0c782f5e53848376ab3ebe89323d7a00e1ff5a616246fc6fd89e"
HOOKS = ("action.sh", "boot-completed.sh", "common.sh", "customize.sh",
         "post-fs-data.sh", "post-mount.sh", "refresh.sh")
PROPS = b"""id=atmos_swcodec_trial
name=OPPO Find X9 Ultra audio decoder
version=1.2
versionCode=3
author=boyuanx
description=CPH2841 ColorOS 17 only. Checks audio at boot. Use Action to retry when idle.
"""


def sha(data):
    return hashlib.sha256(data).hexdigest()


def codec_xml(stock):
    # Reproduce the exact XML bytes used in the verified phone trial.
    if sha(stock) != STOCK_XML:
        raise ValueError("Supply the original CPH2841 codec XML from APEX 372042380")
    lines = ['    <MediaCodec name="c2.dolby.eac3.decoder">']
    for fmt, channels, rates, bitrate in (
            ("ac3", 6, "32000,44100,48000", 640000),
            ("eac3", 8, "32000,44100,48000", 6144000),
            ("eac3-joc", 16, "48000", 6144000)):
        lines.extend([f'            <Type name="audio/{fmt}">',
                      f'                <Alias name="OMX.dolby.{fmt}.decoder" />',
                      f'                <Limit name="channel-count" max="{channels}" />',
                      f'                <Limit name="sample-rate" ranges="{rates}" />',
                      f'                <Limit name="bitrate" range="32000-{bitrate}" />',
                      '            </Type>'])
    lines.extend(['            <Attribute name="software-codec" />', '        </MediaCodec>',
                  ' ' * 8, ' ' * 8, '        </Decoders>'])
    return stock.replace(b'    </Decoders>', '\n'.join(lines).encode(), 1)


def archive(entries, output):
    with tempfile.TemporaryFile() as buf:
        with ZipFile(buf, "w") as z:
            for path, data in sorted(entries.items()):
                item = ZipInfo(path)
                item.external_attr = (0o100755 if path.endswith(".sh") else 0o100644) << 16
                z.writestr(item, data, compress_type=ZIP_DEFLATED)
        with ZipFile(buf) as z:
            if z.namelist() != sorted(entries) or any(z.read(k) != v for k, v in entries.items()):
                raise ValueError("ZIP verification failed")
        buf.seek(0)
        data = buf.read()
        with output.open("xb") as f:
            f.write(data)
        print(sha(data), output.name)


def build(source, xml, output, root=HERE):
    with tempfile.TemporaryDirectory() as work:
        dest = Path(work) / "vendor"
        rom.extract(source, dest)
        build_decoder(dest, xml, output, root)


def build_decoder(dest, xml, output, root=HERE):
    archive(decoder_entries(dest, xml, root), output)


def decoder_entries(dest, xml, root):
    pins = {path: digest for digest, path in
            (line.split() for line in (root / "files.sha256").read_text().splitlines())}
    files = {"lib64/" + name: (dest / name).read_bytes() for name in rom.LIBRARY_PINS}
    files["bin/mediaswcodec"] = (root / "mediaswcodec").read_bytes()
    files["lib64/libdmshal.so"] = (root / "libdmshal.so").read_bytes()
    files["etc/media_codecs.xml"] = codec_xml(xml.read_bytes())
    if len(files) != 7 or {k: sha(v) for k, v in files.items()} != pins:
        raise ValueError("Payload does not match the tested CPH2841 release")
    probe = (root / "probe.jar").read_bytes()
    if sha(probe) != PROBE:
        raise ValueError("Unexpected discovery probe")
    entries = {PREFIX + k: v for k, v in files.items()}
    entries.update({"module.prop": PROPS, "skip_mount": b"", "probe.jar": probe})
    for name in HOOKS:
        entries[name] = (root / "hooks" / name).read_bytes().replace(b"@PROBE@", sha(probe).encode())
    return entries


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("rom", type=Path)
    cli.add_argument("stock_xml", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    build(args.rom, args.stock_xml, args.output)
