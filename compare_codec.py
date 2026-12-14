"""Compare donor Codec2 ELF imports against a local Oppo system snapshot.

Usage: python3 compare_codec.py DONOR_VENDOR OPPO_ROOT /path/to/llvm-readelf
OPPO_ROOT mirrors device paths, including linkerconfig/ld.config.txt.
Static screening only. No target code is loaded or executed.
"""
import re
import subprocess
import sys
from functools import lru_cache
from pathlib import Path


@lru_cache(None)
def inspect_elf(tool, path):
    output = subprocess.check_output(
        [tool, "-W", "-d", "--dyn-syms", str(path)], text=True)
    needed = set(re.findall(r"\(NEEDED\).*?\[([^]]+)\]", output))
    imports, exports = set(), set()
    for line in output.splitlines():
        row = line.split()
        if len(row) < 8 or row[4] not in {"GLOBAL", "WEAK"}:
            continue
        name = row[7]
        if row[6] == "UND":
            if row[4] == "GLOBAL":
                imports.add(name)
        elif row[5] in {"DEFAULT", "PROTECTED"}:
            exports.add(name.replace("@@", "@"))
            if "@@" in name:
                exports.add(name.split("@@")[0])
    return needed, imports, exports


def visible_libraries(root):
    config = (root / "linkerconfig/ld.config.txt").read_text()
    vendor = config.split("[vendor]", 1)[1].split("[product]", 1)[0]
    shared = set()
    for line in vendor.splitlines():
        if line.startswith("namespace.default.link.system.shared_libs "):
            shared.update(line.split("=", 1)[1].strip().split(":"))
    result = {}
    for folder in ["odm/lib64", "vendor/lib64", "vendor/lib64/hw", "vendor/lib64/egl",
                   "apex/com.android.runtime/lib64/bionic", "system/lib64"]:
        for path in (root / folder).glob("*.so"):
            if folder.startswith(("odm/", "vendor/")) or path.name in shared:
                result.setdefault(path.name, path)
    return result


def compare(vendor, visible, tool, target, *, standalone=False):
    # Model donor-only additions separately from libraries already on the phone.
    pending = [target]
    selected = {}
    missing = set()
    while pending:
        path = pending.pop()
        if path.name in selected:
            continue
        selected[path.name] = path
        if path in visible.values():
            continue  # The installed platform stack is assumed self-contained.
        needed, _, _ = inspect_elf(tool, path)
        for name in needed:
            odm = vendor.parent / "odm/lib64" / name
            dep = visible.get(name, odm if odm.is_file() else vendor / "lib64" / name)
            if dep.is_file() and (not standalone or name in visible):
                pending.append(dep)
            else:
                missing.add(name)
    exports = set()
    imports = set()
    additions = []
    for path in selected.values():
        _, required, defined = inspect_elf(tool, path)
        exports.update(defined)
        if path not in visible.values():
            imports.update(required)
            additions.append(path.name)
    print(target.name, "(target alone)" if standalone else "(with donor dependencies)")
    print("  Donor files including target:", ", ".join(sorted(additions)))
    print("  Unlocated dependencies:", ", ".join(sorted(missing)) or "none")
    print(f"  Unique strong imports across donor files: {len(imports)}")
    print(f"  Unmatched in modeled dependency set: {len(imports - exports)}")
    if not standalone:
        for name in sorted(imports - exports):
            print("   ", name)


if __name__ == "__main__":
    donor, phone, readelf = sys.argv[1:]
    donor = Path(donor)
    available = visible_libraries(Path(phone))
    for pattern in ["bin/hw/vendor.*media.c2*",
                    "lib64/libcodec2_soft_ddpdec.so",
                    "bin/hw/vendor.dolby.dms.service"]:
        targets = sorted(donor.glob(pattern))
        if not targets:
            print("Not found:", pattern)
        for target in targets:
            if "qti" in target.name:
                continue
            compare(donor, available, readelf, target, standalone=True)
            compare(donor, available, readelf, target)
