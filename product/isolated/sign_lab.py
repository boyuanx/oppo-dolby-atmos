"""Repackage the pinned API 37.0 revision 6 arm64 AOSP emulator image offline.

Only for a disposable AVD. Generates a fresh AVB lab root, retains the SDK's
system chain and discards the private key. Requires OpenSSL and AOSP avbtool.
"""
import argparse
from hashlib import sha256
import importlib.util
from pathlib import Path
import shutil
from struct import pack_into, unpack_from
import subprocess
import tempfile
from zlib import crc32

MIB = 1024 * 1024
SUPER = 2 * MIB
SYSTEM = SUPER + MIB
VENDOR = SUPER + 3407872 * 512
OLD_SIZE = 193104 * 512
PARAMS = 'VerifiedBootParams.textproto'

# The GPT layout, LP table offsets and AVB tool interface below are specific
# to these inputs. Reject other revisions before interpreting any offsets.
SDK = {
    'system.img': '9bcb7ed20b61777d2095aaee755e7d7b190fa906fab9835f11e2cc34ae6672f0',
    'vendor.img': 'd30fac9a8b318d2bde2e8a10a98d2e8eaf94ded84baa60cadd6b08de69d2480e',
    PARAMS: 'cfaf68b3fbd2aa872143eef6a4f851f12c9e3a8fde006cc6c07b70c9c7764d70',
}
TOOL = '1aa6f2b462aa67aa3fdf488bee83ab517de8ad9d8228c7b45c35267ab2cf6781'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_input(path, expected):
    digest = sha256()
    with path.open('rb') as src:
        for chunk in iter(lambda: src.read(4 * MIB), b''):
            digest.update(chunk)
    require(digest.hexdigest() == expected, f'Unexpected input revision: {path}')


def read_at(file, offset, length):
    file.seek(offset)
    data = file.read(length)
    require(len(data) == length, 'Truncated image')
    return data


def fec(data):
    """Android RS(255,253), roots 1 and 2, interleaved in 4096-byte rounds."""
    width = ((len(data) + 253 * 4096 - 1) // (253 * 4096)) * 4096
    # Process every codeword in parallel. GF(256) multiplication by two
    # reduces modulo x^8 + x^4 + x^3 + x^2 + 1. Addition is XOR.
    double = bytes(2 * i ^ (0x11d if i >= 128 else 0) for i in range(256))
    p = q = 0
    for i in range(253):
        feedback = p ^ int.from_bytes(data[i * width:(i + 1) * width], 'little')
        twice = int.from_bytes(feedback.to_bytes(width, 'little').translate(double), 'little')
        p, q = q ^ feedback ^ twice, twice
    parity = bytearray(2 * width)
    parity[::2] = p.to_bytes(width, 'little')
    parity[1::2] = q.to_bytes(width, 'little')
    return bytes(parity)


def signed_metadata(avb, blob):
    header = avb.AvbVBMetaHeader(blob[:256])
    require(header.algorithm_type and not header.flags and
            avb.verify_vbmeta_signature(header, blob), 'Invalid AVB signature or flags')
    aux = blob[256 + header.authentication_data_block_size:]
    key = aux[header.public_key_offset:header.public_key_offset + header.public_key_size]
    return header, key, avb.parse_descriptors(aux[:header.descriptors_size])


def build_vendor(avb, raw, path, descriptors):
    old = descriptors[-1]
    require(old.partition_name == 'vendor' and old.fec_num_roots == 2 and not old.flags,
            'Unexpected vendor descriptor')
    with raw.open('rb') as src:
        sb = read_at(src, 1024, 64)
    require(sb[56:60] == b'\x53\xef\x01\x00' and unpack_from('<I', sb, 24)[0] == 2
            and unpack_from('<I', sb, 4)[0] * 4096 == raw.stat().st_size,
            'Expected a clean raw ext4 filesystem with 4 KiB blocks')
    shutil.copyfile(raw, path)
    props = []
    for d in descriptors:
        if getattr(d, 'key', '').startswith('com.android.build.vendor.'):
            props.extend(['--prop', d.key + ':' + d.value.decode()])

    # Supply only the FEC encoder normally provided by the Linux fec binary.
    # avbtool calculates the tree, descriptors, metadata and final footer.
    avb.generate_fec_data = lambda name, roots: fec(Path(name).read_bytes())
    avb.AvbTool().run(['avbtool', 'add_hashtree_footer', '--image', str(path),
                       '--partition_name', 'vendor', '--salt', old.salt.hex(),
                       '--hash_algorithm', old.hash_algorithm, '--fec_num_roots', '2',
                       *props])
    image = avb.ImageHandler(str(path), read_only=True)
    footer, _, entries, _ = avb.Avb()._parse_image(image)
    new = entries[0]
    require(footer.original_image_size == raw.stat().st_size and
            new.verify(str(path.parent), '.img', {}, image, False), 'Bad vendor hashtree')
    data = path.read_bytes()
    require(new.fec_num_roots == 2 and new.fec_size > 0 and
            fec(data[:new.fec_offset]) == data[new.fec_offset:new.fec_offset + new.fec_size],
            'Bad vendor parity')
    descriptors[-1] = new
    return data


def sign(avb, header, descriptors, key):
    subprocess.run(['openssl', 'genrsa', '-out', str(key), '4096'], check=True)
    blob = avb.Avb()._generate_vbmeta_blob(
        'SHA256_RSA4096', str(key), None, descriptors, [], [], header.rollback_index,
        header.flags, header.rollback_index_location, [], [], [], None, None,
        [], None, None, header.release_string, None, header.required_libavb_version_minor)
    new, _, entries = signed_metadata(avb, blob)
    require(new.encode() == header.encode() and
            [d.encode() for d in entries] == [d.encode() for d in descriptors],
            'Unexpected vbmeta changes')
    return blob


def resize_gpt(file, entry, end):
    """Keep GUIDs and partition starts. Reserve the original 1 MiB GPT trailer."""
    last = (end + MIB) // 512 - 1
    mbr = bytearray(read_at(file, 0, 512))
    pack_into('<I', mbr, 458, last)
    file.seek(0)
    file.write(mbr)
    parts = bytearray(read_at(file, 1024, 128 * 128))
    pack_into('<Q', parts, 128 * entry + 40, end // 512 - 1)
    header = bytearray(read_at(file, 512, 512))
    file.truncate(end + MIB)
    for here, other, table in [(1, last, 2), (last, 1, last - 32)]:
        pack_into('<QQ', header, 24, here, other)
        pack_into('<Q', header, 48, last - 33)
        pack_into('<Q', header, 72, table)
        pack_into('<I', header, 88, crc32(parts))
        pack_into('<I', header, 16, 0)
        pack_into('<I', header, 16, crc32(header[:92]))
        file.seek(table * 512)
        file.write(parts)
        file.seek(here * 512)
        file.write(header)


def update_super(file, vendor):
    # LP v10.0 has five single-extent partitions. Vendor is last. Extend the
    # emulator_dynamic_partitions group and its device by the same amount.
    delta = ((len(vendor) - OLD_SIZE + MIB - 1) // MIB) * MIB
    require(delta >= 0, 'Expected expanded vendor partition')
    offset = SUPER + 12288
    slot = bytearray(read_at(file, offset, 65536))
    pack_into('<Q', slot, 128 + 260 + 4 * 24, len(vendor) // 512)
    group = 128 + 380 + 48 + 40
    device = 128 + 476 + 16
    for pos in (group, device):
        pack_into('<Q', slot, pos, unpack_from('<Q', slot, pos)[0] + delta)
    slot[48:80] = sha256(slot[128:128 + 540]).digest()
    slot[12:44] = bytes(32)
    slot[12:44] = sha256(slot[:128]).digest()
    file.seek(offset)
    file.write(slot * 4)  # two slots and both backups
    file.seek(VENDOR)
    file.write(vendor)
    resize_gpt(file, 1, SUPER + unpack_from('<Q', slot, device)[0])


def package(sdk, raw, tool, output):
    require(not output.exists(), 'Output directory must be new')
    for name, expected in SDK.items():
        check_input(sdk / name, expected)
    check_input(tool, TOOL)
    spec = importlib.util.spec_from_file_location('avbtool', tool)
    avb = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(avb)
    with (sdk / 'system.img').open('rb') as src:
        top = read_at(src, MIB, 5120)
        footer = avb.AvbFooter(read_at(src, SYSTEM + 2246848 * 512 - 64, 64))
        chain = read_at(src, SYSTEM + footer.vbmeta_offset, footer.vbmeta_size)
        header, _, entries = signed_metadata(avb, top)
        _, chain_key, _ = signed_metadata(avb, chain)
        require(entries[0].public_key == chain_key, 'Wrong system chain key')
        old = entries[-1]
        require(fec(read_at(src, VENDOR, old.fec_offset)) ==
                read_at(src, VENDOR + old.fec_offset, old.fec_size), 'SDK FEC mismatch')
    params = (sdk / PARAMS).read_text()
    before = sha256(top + chain).hexdigest()
    require(params.count(before) == 2, 'SDK digest mismatch')
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        work = Path(temp)
        result = work / 'result'
        result.mkdir()
        vendor = build_vendor(avb, raw, work / 'vendor.img', entries)
        signed = sign(avb, header, entries, work / 'lab.pem')
        shutil.copyfile(sdk / 'system.img', result / 'system.img')
        with (result / 'system.img').open('r+b') as file:
            file.seek(MIB)
            file.write(signed)
            update_super(file, vendor)
        with (sdk / 'vendor.img').open('rb') as src, (result / 'vendor.img').open('w+b') as file:
            file.write(src.read(MIB))
            file.write(vendor)
            resize_gpt(file, 0, MIB + ((len(vendor) + MIB - 1) // MIB) * MIB)
        after = sha256(signed + chain).hexdigest()
        (result / PARAMS).write_text(params.replace(before, after))
        result.rename(output)
        print('Signed lab vbmeta + system SHA-256', after)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('sdk', 'raw', 'tool', 'output'):
        parser.add_argument(arg, type=Path)
    package(**vars(parser.parse_args()))
