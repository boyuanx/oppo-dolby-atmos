"""Prepare an Android 17 source diff and a private, compiled factory-list test."""
import argparse
import difflib
from pathlib import Path
import re


def generate(source, build, baseline):
    ctor = source.split("C2PlatformComponentStore::C2PlatformComponentStore()\n", 1)[1].split("\n}", 1)[0]
    names = re.findall(r'^    emplace\("(libcodec2_soft_\w+\.so)"\);$', ctor, re.M)
    packaged = re.findall(r'^        "(libcodec2_soft_\w+)",$', build, re.M)
    if len(names) != 36 or sorted(names) != sorted(baseline) or not all(
            name[:-3] in packaged for name in names):
        raise ValueError("Production list and expected Android 17 factories differ")
    added = "libcodec2_soft_ddpdec"
    if added in source or added in build:
        raise ValueError("Factory already present")
    patches = []
    for text, filename, anchor in [
        (source, "media/codec2/vndk/C2Store.cpp", '    emplace("libcodec2_soft_iamfdec.so");'),
        (build, "media/module/codecserviceregistrant/Android.bp", '        "libcodec2_soft_iamfdec",'),
    ]:
        if text.count(anchor) != 1:
            raise ValueError(filename)
        new = text.replace(anchor, anchor + "\n" + anchor.replace("iamfdec", "ddpdec"))
        patches.extend(difflib.unified_diff(text.splitlines(True), new.splitlines(True),
                                           "a/" + filename, "b/" + filename))
    names.insert(names.index("libcodec2_soft_iamfdec.so") + 1, added + ".so")
    return "".join(patches), "".join(f'    "{lib}",\n' for lib in names)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inputs", type=Path)
    args = parser.parse_args()
    root = args.inputs
    snapshot = Path(__file__).resolve().parents[2] / "evidence/software-store/factories.txt"
    patch, header = generate((root / "C2Store.cpp").read_text(), (root / "Android.bp").read_text(),
                             snapshot.read_text().splitlines())
    (root / "factory-list.patch").write_text(patch)
    (root / "compiled_factories.inc").write_text(header)
