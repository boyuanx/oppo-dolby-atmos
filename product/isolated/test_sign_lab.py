"""Offline integration test. Set LAB_SDK, LAB_EXT4 and LAB_AVBTOOL to enable."""
import os
from hashlib import sha256
from pathlib import Path
from struct import unpack_from
import subprocess
import sys
import tempfile
import unittest
from zlib import crc32


@unittest.skipUnless(all(os.getenv(k) for k in ('LAB_SDK', 'LAB_EXT4', 'LAB_AVBTOOL')),
                     'requires API 37 lab image inputs')
class SigningTest(unittest.TestCase):
    def gpt(self, file):
        last = file.seek(0, 2) // 512 - 1
        tables = []
        for here, other in [(1, last), (last, 1)]:
            file.seek(here * 512)
            header = bytearray(file.read(92))
            self.assertEqual(header[:8], b'EFI PART')
            self.assertEqual(unpack_from('<QQ', header, 24), (here, other))
            crc, = unpack_from('<I', header, 16)
            header[16:20] = bytes(4)
            self.assertEqual(crc32(header), crc)
            offset, count, size, crc = unpack_from('<QIII', header, 72)
            file.seek(offset * 512)
            table = file.read(count * size)
            self.assertEqual(crc32(table), crc)
            tables.append(table)
        self.assertEqual(*tables)
        parts = {}
        for pos in range(0, len(table), size):
            name = table[pos + 56:pos + 128].decode('utf-16le').rstrip('\0')
            if name:
                start, end = unpack_from('<QQ', table, pos + 32)
                self.assertLessEqual(end, last - 33)
                parts[name] = (start * 512, (end + 1 - start) * 512)
        return parts

    def logical(self, file, start, length):
        file.seek(start + 12288)
        slots = [file.read(65536) for _ in range(4)]
        self.assertEqual(len(set(slots)), 1)
        header = bytearray(slots[0][:128])
        checksum = header[12:44]
        header[12:44] = bytes(32)
        self.assertEqual(sha256(header).digest(), checksum)
        tables = slots[0][128:128 + unpack_from('<I', header, 44)[0]]
        self.assertEqual(sha256(tables).digest(), header[48:80])
        p, count, size, e, _, stride = unpack_from('<6I', header, 80)
        device, = unpack_from('<I', header, 116)
        self.assertEqual(unpack_from('<Q', tables, device + 16)[0], length)
        logical = {}
        end = 0
        for i in range(count):
            name, _, first, n = unpack_from('<36sIII', tables, p + i * size)
            blocks, kind, offset, source = unpack_from('<QIQI', tables, e + first * stride)
            self.assertEqual((n, kind, source), (1, 0, 0))
            self.assertGreaterEqual(offset, end)
            end = offset + blocks
            self.assertLessEqual(end * 512, length)
            logical[name.rstrip(b'\0').decode()] = (start + offset * 512, blocks * 512)
        return logical

    def test_repackage(self):
        sdk, raw, tool = (Path(os.environ[k]) for k in ('LAB_SDK', 'LAB_EXT4', 'LAB_AVBTOOL'))
        with tempfile.TemporaryDirectory() as directory:
            tmp = Path(directory)
            output = tmp / 'lab'
            subprocess.run([sys.executable, Path(__file__).with_name('sign_lab.py'),
                            sdk, raw, tool, output], check=True)
            self.assertEqual({f.name for f in output.iterdir()},
                             {'system.img', 'vendor.img', 'VerifiedBootParams.textproto'})
            with (output / 'system.img').open('rb') as file, (sdk / 'system.img').open('rb') as src:
                parts = self.gpt(file)
                logical = self.logical(file, *parts['super'])
                file.seek(parts['vbmeta'][0])
                (tmp / 'vbmeta.img').write_bytes(file.read(5120))
                offset, size = logical['system']
                file.seek(offset + size - 64)
                footer = file.read(64)
                self.assertEqual(footer[:4], b'AVBf')
                pos, length = unpack_from('>QQ', footer, 20)
                file.seek(offset + pos)
                (tmp / 'system.img').write_bytes(file.read(length))
                # Check all unchanged logical partitions including the signed chain.
                src.seek(offset)
                file.seek(offset)
                while file.tell() < logical['vendor'][0]:
                    n = min(4 * 1024 * 1024, logical['vendor'][0] - file.tell())
                    self.assertTrue(src.read(n) == file.read(n))
                vendor = file.read(logical['vendor'][1])
                self.assertTrue(vendor.startswith(raw.read_bytes()))
                (tmp / 'vendor.img').write_bytes(vendor)
            with (output / 'vendor.img').open('rb') as file:
                offset, size = self.gpt(file)['vendor']
                self.assertGreaterEqual(size, len(vendor))
                file.seek(offset)
                self.assertTrue(file.read(len(vendor)) == vendor)
            subprocess.run([sys.executable, tool, 'verify_image', '--image', tmp / 'vendor.img'],
                           check=True)
            subprocess.run([sys.executable, tool, 'calculate_vbmeta_digest', '--image',
                            tmp / 'vbmeta.img', '--output', tmp / 'digest'], check=True)
            params = (output / 'VerifiedBootParams.textproto').read_text()
            self.assertEqual(params.count((tmp / 'digest').read_text().strip()), 2)


if __name__ == '__main__':
    unittest.main()
