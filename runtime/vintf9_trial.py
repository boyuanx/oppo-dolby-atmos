"""Build the pinned, data-only trial ZIP offline. Never install anything."""
import hashlib
from pathlib import Path
import sys
from zipfile import ZipFile, ZipInfo

NAME = "vendor.dolby.media.c2-default-service-dax.xml"
HASH = "335e923efaedfb3069008ca8e59e0dfaa0e8fd12f4ce96ee5b7bafdcbeeaf313"
PROPS = b"""id=atmos_vintf9_trial
name=Temporary default9 manifest test
version=1.0
versionCode=1
author=Local audio lab
description=One VINTF declaration only. No service. Remove after measurement.
"""


def build(fragment, output):
    data = fragment.read_bytes()
    if fragment.name != NAME or hashlib.sha256(data).hexdigest() != HASH:
        raise ValueError("Expected the tested V1 default9 manifest")
    payload = {"module.prop": PROPS, "system/vendor/etc/vintf/manifest/" + NAME: data}
    with ZipFile(output, "x") as archive:
        for name, contents in payload.items():
            item = ZipInfo(name)
            item.external_attr = 0o100644 << 16
            archive.writestr(item, contents)
    with ZipFile(output) as archive:
        if archive.namelist() != list(payload) or any(archive.read(k) != v for k, v in payload.items()):
            raise ValueError("Archive verification failed")


if __name__ == "__main__":
    build(Path(sys.argv[1]), Path(sys.argv[2]))
