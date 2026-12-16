"""Build a local speaker-only profile transfer from the matched Xiaomi ODM pair."""
from hashlib import sha256
import re
from xml.etree import ElementTree

DAP = "808f849e459e5f34ee1b28c690a76bd8aa01e2de1787031615a5c15c6e044e39"
BASE = "0120f9815b86b764628b7d0f90d60e9bf95464c76bb55e7a37c6b4f26e6164b2"
NAMES = ("Dynamic", "Movie", "Music", "Voice")


def endpoint(xml, name):
    # Preserve every byte outside the selected endpoint, including line endings.
    profile, = re.findall(rb'<profile [^>]*name="' + name.encode() + rb'"[^>]*>.*?</profile>',
                          xml, flags=re.DOTALL)
    block, = re.findall(rb'<endpoint_type id="speaker">.*?</endpoint_type>', profile, re.DOTALL)
    return xml.index(profile) + profile.index(block), block


def transfer(base, dap, keep_virtualizer=False):
    if sha256(base).hexdigest() != BASE or sha256(dap).hexdigest() != DAP:
        raise ValueError("Expected the matched Xiaomi ODM spatializer and DAP files")
    for name in NAMES:
        start, old = endpoint(base, name)
        _, new = endpoint(dap, name)
        if keep_virtualizer:
            new = new.replace(b'<virtualizer-enable value="false"',
                              b'<virtualizer-enable value="true"')
        base = base[:start] + new + base[start + len(old):]
    ElementTree.fromstring(base)
    return base
