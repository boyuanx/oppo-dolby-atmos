"""Inspect the TMLU/TMDE tag mappings of local SM8850 calibration files."""
from pathlib import Path
from struct import Struct
import sys

WORD = Struct("<I")
CHUNK = Struct("<4sI")
ROW = Struct("<III")
MODULE = Struct("<II")
DAP_TAG = 0x0C000033  # Xiaomi kvh2xml.xml, DAP_MODULE_TAG
DAP_MODULE = 0x100108DB  # Observed in the NEZHA ODM calibration


def tables(data):
    if len(data) < 12 or data[:4] != b"ACDB" or WORD.unpack_from(data, 8)[0] != len(data) - 12:
        raise ValueError("Unexpected ACDB header or size")
    offset = 12
    chunks = {}
    while offset < len(data):
        if offset + CHUNK.size > len(data):
            raise ValueError("Truncated chunk header")
        name, size = CHUNK.unpack_from(data, offset)
        offset += CHUNK.size
        if offset + size > len(data) or name in chunks:
            raise ValueError(f"Invalid chunk {name!r}")
        chunks[name] = memoryview(data)[offset:offset + size]
        offset += size
    if not {b"TMLU", b"TMDE"}.issubset(chunks):
        raise ValueError("Missing tag mapping tables")
    return chunks


def mappings(data):
    chunks = tables(data)
    lookup, entries = chunks[b"TMLU"], chunks[b"TMDE"]
    if len(lookup) < 4 or len(lookup) != 4 + WORD.unpack_from(lookup)[0] * ROW.size:
        raise ValueError("Invalid TMLU table")
    records = {}
    index = 0
    while index < len(entries):
        if index + 4 > len(entries):
            raise ValueError("Invalid TMDE offset")
        count = WORD.unpack_from(entries, index)[0]
        end = index + 4 + count * MODULE.size
        if end > len(entries):
            raise ValueError("Truncated TMDE record")
        records[index] = entries[index + 4:end]
        index = end
    for graph, tag, index in ROW.iter_unpack(lookup[4:]):
        if index not in records:
            raise ValueError("TMDE offset does not identify a record")
        for module, instance in MODULE.iter_unpack(records[index]):
            yield graph, tag, module, instance


def graph_modules(data):
    """Read SGIT groups and validate every existing lookup against its graph."""
    raw = tables(data).get(b"SGIT")
    if raw is None or len(raw) < WORD.size:
        raise ValueError("Missing SGIT header")
    graphs = {}
    offset = WORD.size
    for _ in range(WORD.unpack_from(raw)[0]):
        if offset + ROW.size > len(raw):
            raise ValueError("Truncated graph header")
        graph, groups, size = ROW.unpack_from(raw, offset)
        offset += ROW.size
        end = offset + size
        if graph in graphs or end > len(raw):
            raise ValueError("Invalid graph record")
        graphs[graph] = set()
        for _ in range(groups):
            if offset + MODULE.size > end:
                raise ValueError("Truncated group header")
            _, count = MODULE.unpack_from(raw, offset)
            offset += MODULE.size
            stop = offset + count * MODULE.size
            if stop > end:
                raise ValueError("Truncated module list")
            graphs[graph].update(MODULE.iter_unpack(raw[offset:stop]))
            offset = stop
        if offset != end:
            raise ValueError("Inconsistent graph size")
    if offset != len(raw):
        raise ValueError("Unexpected SGIT data")
    for graph, _, module, instance in mappings(data):
        if (module, instance) not in graphs.get(graph, ()):
            raise ValueError("Existing lookup has no matching graph module")
    return graphs


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("Usage: acdb.py FILE.acdb [...]")
    for filename in sys.argv[1:]:
        source = Path(filename)
        rows = list(mappings(source.read_bytes()))
        hits = [row for row in rows if row[1] == DAP_TAG or row[2] == DAP_MODULE]
        print(f"{source.name}: {len(hits)} matching mappings of {len(rows)}")
        for graph, tag, module, instance in hits:
            print(f"  graph={graph:#010x} tag={tag:#010x} module={module:#010x} instance={instance:#x}")
