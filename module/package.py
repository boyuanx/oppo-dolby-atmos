"""Build a local CPH2841 KernelSU ZIP from separately supplied firmware."""
import argparse
import hashlib
import re
import subprocess
from pathlib import Path
import tempfile
from xml.etree import ElementTree as ET
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

import rom

HERE = Path(__file__).resolve().parent
PREFIX = "system/apex/com.android.media.swcodec/"
PROBE = "5e85603348c32fd556994620ac519f16dfcfc0e48bf67f3f43be878f3a967f4d"
COMPAT = "e6f4e8ed8da9606c0cf7cd5d16b107ecb49e5fbec18c8f883f1489fa5a73aef9"
HOOKS = ("action.sh", "boot-completed.sh", "common.sh", "customize.sh",
         "post-fs-data.sh", "post-mount.sh", "refresh.sh", "platform.sh", "codec.awk")
PROPS = b"""id=atmos_swcodec_trial
name=OPPO Find X9 Ultra audio decoder
version=1.3
versionCode=4
author=boyuanx
description=CPH2841 ColorOS 17 only. Checks audio at boot. Use Action to retry when idle.
"""


def sha(data):
    return hashlib.sha256(data).hexdigest()


def compat_binary(root):
    data = (root / "compat").read_bytes()
    if sha(data) != COMPAT:
        raise ValueError("Unexpected compatibility checker")
    return data


def decoder_fragment():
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
    lines.extend(['            <Attribute name="software-codec" />', '        </MediaCodec>'])
    return ("\n".join(lines) + "\n").encode()


def codec_xml(stock):
    error = "Supply original codec XML with one Decoders section, stock AAC and no Dolby conflict"
    if b"<!" in re.sub(rb"<!--.*?-->", b"", stock, flags=re.S):
        raise ValueError(error)
    try:
        doc = ET.fromstring(stock)
    except (ET.ParseError, LookupError, ValueError) as exc:
        raise ValueError(error) from exc
    if doc.tag != "MediaCodecs" or len(doc.findall("Decoders")) != 1:
        raise ValueError(error)
    decoders = doc.find("Decoders")
    if len(decoders.findall("MediaCodec[@name='c2.android.aac.decoder'][@type='audio/mp4a-latm']")) != 1:
        raise ValueError(error)
    # Run the same insertion and conflict checks as the boot hook.
    with tempfile.TemporaryDirectory() as tmp:
        fragment = Path(tmp) / "decoder.fragment"
        fragment.write_bytes(decoder_fragment())
        process = subprocess.run(["awk", "-v", f"fragment={fragment}", "-f", HERE / "hooks/codec.awk"],
                                 input=stock, stdout=subprocess.PIPE)
    if process.returncode:
        raise ValueError(error)
    result = process.stdout
    if len(ET.fromstring(result).findall("Decoders/MediaCodec")) != len(decoders.findall("MediaCodec")) + 1:
        raise ValueError(error)
    return result


def archive(entries, output):
    with tempfile.TemporaryFile() as buf:
        with ZipFile(buf, "w") as z:
            for path, data in sorted(entries.items()):
                item = ZipInfo(path)
                item.external_attr = (0o100755 if path.endswith(".sh") or path == "compat" else 0o100644) << 16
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
    if len(files) != 6 or {k: sha(v) for k, v in files.items()} != pins:
        raise ValueError("Payload does not match the tested CPH2841 release")
    files["etc/media_codecs.xml"] = codec_xml(xml.read_bytes())
    probe = (root / "probe.jar").read_bytes()
    if sha(probe) != PROBE:
        raise ValueError("Unexpected discovery probe")
    entries = {PREFIX + k: v for k, v in files.items()}
    entries.update({"module.prop": PROPS, "skip_mount": b"", "probe.jar": probe})
    entries["compat"] = compat_binary(root)
    entries["decoder.fragment"] = decoder_fragment()
    for name in HOOKS:
        data = (root / "hooks" / name).read_bytes()
        for marker, key in (("PROBE", "probe.jar"), ("COMPAT", "compat"), ("FRAGMENT", "decoder.fragment")):
            data = data.replace(f"@{marker}@".encode(), sha(entries[key]).encode())
        entries[name] = data
    return entries


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("rom", type=Path)
    cli.add_argument("stock_xml", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    build(args.rom, args.stock_xml, args.output)
