import unittest
from codec_manifest import instances


class ManifestTests(unittest.TestCase):
    def test_only_aidl_codec_stores(self):
        xml = """<manifest type="device">
        <hal format="aidl"><name>android.hardware.media.c2</name>
        <fqname>IComponentStore/default9</fqname></hal>
        <hal format="aidl"><name>android.hardware.media.c2</name><version>2</version>
        <interface><name>IComponentStore</name><instance>default</instance></interface></hal>
        <hal format="hidl"><name>android.hardware.media.c2</name>
        <fqname>IComponentStore/ignored</fqname></hal></manifest>"""
        self.assertEqual(instances(xml, "device"), {"default9": 1, "default": 2})
        with self.assertRaises(ValueError):
            instances(xml, "framework")
        with self.assertRaises(ValueError):
            instances(xml.replace("default9", "default"), "device")
