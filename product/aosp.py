"""Check public AOSP inputs against the committed hashes in aosp.sha256.

Gitiles rebuilds its .tar.gz archives per request with new timestamps, so the
list covers file contents. Names have the form TAG/PROJECT/PATH.
"""
import argparse
import hashlib
import io
from pathlib import Path
import sys
import tarfile

LIST = Path(__file__).with_name("aosp.sha256")


def pins(prefix):
    """Return the pinned files below a directory as {relative name: digest}."""
    found = {}
    for line in LIST.read_text(encoding="utf-8").splitlines():
        digest, name = line.split("  ", 1)
        if name.startswith(prefix + "/"):
            found[name[len(prefix) + 1:]] = digest
    if not found:
        raise ValueError(f"No pinned AOSP files for {prefix}")
    return found


def check(name, data):
    """Return data if it matches the pin for one TAG/PROJECT/PATH name."""
    folder, _, base = name.rpartition("/")
    digest = hashlib.sha256(data).hexdigest()
    if pins(folder).get(base) != digest:
        raise ValueError(f"AOSP file does not match its pin: {name} ({digest})")
    return data


def verify(prefix, folder):
    """Check that a directory still holds every pinned file."""
    for name in pins(prefix):
        check(f"{prefix}/{name}", (Path(folder) / name).read_bytes())


def extract(prefix, archive, target, suffixes=None):
    """Write an archive's files only after every one of them matched."""
    expected = pins(prefix)
    files = {}
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:gz") as source:
        for member in source:
            if member.isdir() or (suffixes and not member.name.endswith(suffixes)):
                continue
            if not member.isfile() or member.name not in expected or member.name in files:
                raise ValueError(f"Unexpected AOSP archive entry: {prefix}/{member.name}")
            files[member.name] = source.extractfile(member).read()
            if hashlib.sha256(files[member.name]).hexdigest() != expected[member.name]:
                raise ValueError(f"AOSP file does not match its pin: {prefix}/{member.name}")
    if files.keys() != expected.keys():
        raise ValueError(f"AOSP archive is incomplete: {prefix}")
    # The pinned names above bound every path written here.
    for name, data in files.items():
        path = Path(target) / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("command", choices=("extract", "check"))
    cli.add_argument("name", help="TAG/PROJECT/PATH of the directory or file")
    cli.add_argument("source", type=Path, help="Downloaded archive or file")
    cli.add_argument("target", type=Path, nargs="?", help="Output directory for extract")
    args = cli.parse_args()
    if (args.command == "extract") != (args.target is not None):
        cli.error("extract needs an output directory and check takes none")
    try:
        data = args.source.read_bytes()
        if args.command == "extract":
            extract(args.name, data, args.target)
        else:
            check(args.name, data)
    except (OSError, ValueError, tarfile.TarError) as error:
        sys.exit(f"{error}\nDelete {args.source} and fetch it again, or review the change.")


if __name__ == "__main__":
    main()
