"""Extract pinned Xiaomi.eu NEZHA HyperOS 3 Dolby files offline."""

from contextlib import contextmanager
from hashlib import sha256
import os
from pathlib import Path
import re
import shutil
import stat
from struct import Struct
import subprocess
import tempfile
from zipfile import BadZipFile, ZipFile


LIBRARY_PINS = {
    "libcodec2_soft_ddpdec.so": "a6b3d09814e10e9020d1a9c3ef5345d22851911a82dd3961fa3605f450f3f4f0",
    "libcodec2_store_dolby.so": "6f2315ed14f2b53583baa697f4c49dc0019dbd3bcff20eae5178fcc1ad9d9300",
    "libdapparamstorage.so": "72f21f33d173410c14e521a5f29a1b22179646f530e0668f85a79016a07dd53f",
    "libdeccfg.so": "c52d691f520014dd74feefbd0d54d59f55390ecddc92a43c52195c6054ef22b7",
}

STUDIO_PINS = {
    "vendor/lib64/soundfx/libswspatializeraidl.so": "3e548b860be17116f7e7ee803e3e975c37435070d40f29fea079fd27d4103421",
    "vendor/lib64/libdapparamstorage.so": LIBRARY_PINS["libdapparamstorage.so"],
    "vendor/lib64/libspatializerparamstorage.so": "c8ce38511c3ed2550ca098c0c0d96bcc0adbdb1e754a8b0a28ec0b06f3bd1e56",
    "vendor/lib64/libdlbpreg.so": "4ccc471be8475efc568293976a11cd3e88aff43c4486569d7efa9db560b53398",
    "vendor/lib64/libdmshal.so": "f7ed18e66670d75599a3ba063cca69babd9386cb796e5d1bcdaa30ce980e5d00",
    "vendor/lib64/vendor.dolby.dms-V1-ndk.so": "42f9a1ab6982d40adeb2c69302aaa2a65ac9855855b919e2efce78a3de07fc1a",
    "vendor/lib64/vendor.dolby.hardware.dms@2.0.so": "4a81762a90140e859a9831d02438d8ce521baee46a2b40273d86b617b54aed65",
    "odm/etc/dolby/dax-default-spatializer.xml": "0120f9815b86b764628b7d0f90d60e9bf95464c76bb55e7a37c6b4f26e6164b2",
    "odm/etc/dolby/dax-default.xml": "808f849e459e5f34ee1b28c690a76bd8aa01e2de1787031615a5c15c6e044e39",
}


def decoder_pins():
    return {f"vendor/lib64/{name}": digest for name, digest in LIBRARY_PINS.items()}


# Linear extents in the OS3.0.312.0.WPACNXM super metadata. Verify complete
# partitions before the native EROFS reader opens them.
BLOCK_SIZE = 4096
ODM_START = 256 * BLOCK_SIZE
ODM_SIZE = 1142541 * BLOCK_SIZE
ODM_SHA256 = "d739fe7556352bdb0fe4c44192e5ffa18cd0b470603b52e42c8fe6d5e4bcbe9a"
VENDOR_START = 2422784 * BLOCK_SIZE
VENDOR_SIZE = 229881 * BLOCK_SIZE
VENDOR_SHA256 = "d2ce340a8ec91e292bb453ee38e5267e4cb2f902dc5ed65c41b403d591980086"
PART_NAME = re.compile(r"super\.img\.(0|[1-9][0-9]?)$")
SPARSE_HEADER = Struct("<I4H4I")
CHUNK_HEADER = Struct("<2H2I")
RAW, FILL, SKIP, CRC = 0xCAC1, 0xCAC2, 0xCAC3, 0xCAC4
COPY_SIZE = 4 * 1024 * 1024


def require(condition, message):
    if not condition:
        raise ValueError(message)


@contextmanager
def regular_file(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as source:
        require(stat.S_ISREG(os.fstat(fd).st_mode), f"Expected a regular file: {path.name}")
        yield source


def read_exact(source, length):
    data = source.read(length)
    require(len(data) == length, "Truncated Android sparse image")
    return data


def sparse_chunks(source, size):
    magic, major, minor, header, chunk_header, block, total, chunks, _ = SPARSE_HEADER.unpack(
        read_exact(source, SPARSE_HEADER.size)
    )
    require((magic, major, minor, header, chunk_header, block) ==
            (0xED26FF3A, 1, 0, SPARSE_HEADER.size, CHUNK_HEADER.size, BLOCK_SIZE),
            "Unsupported Android sparse image header")
    require(VENDOR_START + VENDOR_SIZE <= total * block <= 32 * 1024**3 and 0 < chunks <= 65536,
            "Invalid Android sparse image dimensions")
    offset = 0
    for _ in range(chunks):
        kind, _, blocks, encoded = CHUNK_HEADER.unpack(read_exact(source, CHUNK_HEADER.size))
        length = blocks * block
        payload = {RAW: length, FILL: 4, SKIP: 0, CRC: 4}.get(kind)
        require(payload is not None and (blocks == 0 if kind == CRC else blocks > 0)
                and encoded == chunk_header + payload and offset + length <= total * block
                and source.tell() + payload <= size, "Invalid Android sparse chunk")
        payload_end = source.tell() + payload
        yield kind, offset, length
        source.seek(payload_end)
        offset += length
    require(offset == total * block and source.tell() == size, "Unexpected Android sparse image length")


def build_vendor(part_sizes, open_part, image, odm_image=None):
    require(sorted(part_sizes) == list(range(len(part_sizes))), "Missing Android sparse image split")
    starts = []
    for index, size in sorted(part_sizes.items()):
        require(0 < size <= 2 * 1024**3, "Invalid Android sparse image split size")
        with open_part(index) as source:
            for kind, offset, _ in sparse_chunks(source, size):
                if kind in (RAW, FILL):
                    starts.append((index, offset))
                    break
            else:
                raise ValueError("Android sparse image split contains no data")
    require(starts and starts[0][0] == 0 and starts[0][1] == 0 and
            all(right > left for (_, left), (_, right) in zip(starts, starts[1:])),
            "Unexpected Android sparse image split order")

    build_partition(part_sizes, open_part, starts, image, VENDOR_START, VENDOR_SIZE, VENDOR_SHA256)
    if odm_image is not None:
        build_partition(part_sizes, open_part, starts, odm_image, ODM_START, ODM_SIZE, ODM_SHA256)


def build_partition(part_sizes, open_part, starts, image, position, size, expected):
    limit = position + size
    digest = sha256()
    stops = [start for _, start in starts[1:]] + [limit]
    with image.open("xb") as output:
        for (index, start), stop in zip(starts, stops):
            if stop <= position or start >= limit:
                continue
            with open_part(index) as source:
                for kind, offset, length in sparse_chunks(source, part_sizes[index]):
                    if offset >= min(stop, limit):
                        break
                    first = max(position, offset)
                    last = min(limit, stop, offset + length)
                    if kind not in (RAW, FILL) or first >= last:
                        continue
                    require(first == position, f"Missing data in the donor {image.stem} partition")
                    if kind == RAW:
                        source.seek(source.tell() + first - offset)
                    else:
                        fill = read_exact(source, 4) * (COPY_SIZE // 4)
                    while position < last:
                        count = min(last - position, COPY_SIZE)
                        chunk = read_exact(source, count) if kind == RAW else fill[:count]
                        output.write(chunk)
                        digest.update(chunk)
                        position += count
    require(position == limit and digest.hexdigest() == expected,
            f"Donor {image.stem} partition does not match the pinned HyperOS 3 ROM")


def libraries_from_parts(part_sizes, open_part, pins=None):
    if pins is None:
        pins = decoder_pins()
    dump = shutil.which("dump.erofs")
    require(dump is not None, "Install erofs-utils with dump.erofs --cat support or use an extracted ROM tree")
    with tempfile.TemporaryDirectory(prefix="atmos-donor-") as temp:
        odm = Path(temp) / "odm.img" if any(path.startswith("odm/") for path in pins) else None
        build_vendor(part_sizes, open_part, Path(temp) / "vendor.img", odm)
        libraries = {}
        for path in pins:
            partition, relative = path.split("/", 1)
            image = Path(temp) / f"{partition}.img"
            result = subprocess.run([dump, "--cat", f"--path=/{relative}", str(image)],
                                    capture_output=True, timeout=60)
            require(result.returncode == 0, f"dump.erofs failed for {path} (exit {result.returncode})")
            libraries[Path(path).name] = result.stdout
        return libraries


def libraries_from_directory(root, pins):
    vendor = root / "vendor"
    require(not vendor.is_symlink(), "Vendor directory cannot be a symbolic link")
    # The decoder also accepts /vendor itself. Studio needs both sibling trees.
    direct = not vendor.is_dir()
    lib64 = (root if direct else vendor) / "lib64"
    require(not lib64.is_symlink(), "lib64 directory cannot be a symbolic link")
    if lib64.is_dir():
        require(not direct or all(path.startswith("vendor/") for path in pins),
                "Studio requires a ROM tree containing both vendor and odm")
        result = {}
        for relative in pins:
            path = root
            if direct:
                relative = relative.removeprefix("vendor/")
            for part in Path(relative).parts:
                path = path / part
                require(not path.is_symlink(), f"Donor path cannot be a symbolic link: {relative}")
            with regular_file(path) as source:
                result[path.name] = source.read(COPY_SIZE + 1)
        return result

    images = root / "images"
    require(not images.is_symlink(), "Images directory cannot be a symbolic link")
    images = images if images.is_dir() else root
    members = {}
    for path in images.iterdir():
        match = PART_NAME.fullmatch(path.name)
        if match:
            require(stat.S_ISREG(path.lstat().st_mode), f"Expected a regular image: {path.name}")
            members[int(match[1])] = path
    require(members, "Expected an extracted vendor directory or images/super.img.N splits")
    return libraries_from_parts({index: path.stat().st_size for index, path in members.items()},
                                lambda index: regular_file(members[index]), pins)


def libraries_from_zip(path, pins):
    with regular_file(path) as source, ZipFile(source) as archive:
        members = {}
        seen = set()
        for info in archive.infolist():
            name = info.filename[:-1] if info.is_dir() else info.filename
            require(name not in seen and info.filename == info.orig_filename and "\\" not in name
                    and ":" not in name and not any(p in ("", ".", "..") for p in name.split("/")),
                    "Unsafe or duplicate ROM ZIP member")
            seen.add(name)
            match = PART_NAME.fullmatch(name[len("images/"):]) if name.startswith("images/") else None
            if match:
                mode = stat.S_IFMT(info.external_attr >> 16)
                require(not info.is_dir() and mode in (0, stat.S_IFREG), f"Expected a regular image: {name}")
                require(not (info.flag_bits & 1), f"Password-protected donor image: {name}")
                members[int(match[1])] = info
        require(members, "Expected images/super.img.N splits in the donor ZIP")
        return libraries_from_parts({index: info.file_size for index, info in members.items()},
                                    lambda index: archive.open(members[index]), pins)


def write_libraries(destination, libraries):
    destination.mkdir(mode=0o700, parents=True, exist_ok=True)
    fd = os.open(destination, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    written = []
    try:
        require(not os.listdir(fd), "The library destination must be empty")
        for name, data in libraries.items():
            handle = os.open(name, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600, dir_fd=fd)
            written.append(name)
            with os.fdopen(handle, "wb") as output:
                output.write(data)
    except BaseException:
        for name in written:
            os.unlink(name, dir_fd=fd)
        raise
    finally:
        os.close(fd)


def _extract(rom_path, destination, pins):
    require(not destination.is_symlink() and (not destination.exists() or
            (destination.is_dir() and not any(destination.iterdir()))),
            "The library destination must be a fresh empty directory")
    require(not rom_path.is_symlink(), "ROM path cannot be a symbolic link")
    try:
        libraries = (libraries_from_directory(rom_path, pins) if rom_path.is_dir()
                     else libraries_from_zip(rom_path, pins))
    except (BadZipFile, NotImplementedError, subprocess.TimeoutExpired) as exc:
        raise ValueError(f"Could not read the donor ROM: {exc}") from exc
    for path, expected in pins.items():
        name = Path(path).name
        require(sha256(libraries[name]).hexdigest() == expected, f"SHA-256 mismatch for donor file: {name}")
    write_libraries(destination, libraries)


def extract(rom_path: Path, destination: Path):
    """Write only the four hash-verified decoder libraries to a fresh destination."""
    _extract(rom_path, destination, decoder_pins())


def extract_studio(source: Path, dest: Path, *, include_decoder=False):
    """Stage original Studio libraries and ODM tuning, optionally with the decoder."""
    pins = STUDIO_PINS | decoder_pins() if include_decoder else STUDIO_PINS
    _extract(source, dest, pins)
