"""Check whether donor DAP references already resolve, without merging calibrations."""
import argparse
from pathlib import Path

from acdb import DAP_MODULE, DAP_TAG, graph_modules, mappings


def compare(donor, target):
    graph_modules(donor)
    required = {(g, m, i) for g, t, m, i in mappings(donor)
                if t == DAP_TAG and m == DAP_MODULE}
    if not required:
        raise ValueError("No matching donor DAP mappings")
    graphs = graph_modules(target)
    available = {(g, m, i) for g, pairs in graphs.items() for m, i in pairs}
    used = {i for _, m, i in available if m != DAP_MODULE}
    return {
        "required": len(required),
        "graph_present": sum(g in graphs for g, _, _ in required),
        "resolved": len(required & available),
        "other_module_using_instance": len({i for _, _, i in required} & used),
        "target_dap_instances": sum(m == DAP_MODULE for _, m, _ in available),
    }


def inventory(directory):
    """Count indicators in a directory of ADSP segments or standalone modules."""
    counts = dict(files=0, module_id=0, cpdp=0, wrap_enable=0)
    for path in sorted(directory.iterdir()):
        if path.is_symlink() or not path.is_file():
            continue
        data = path.read_bytes()
        counts["files"] += 1
        counts["module_id"] += data.count(DAP_MODULE.to_bytes(4, "little"))
        counts["cpdp"] += data.count(b"dap_cpdp")
        counts["wrap_enable"] += data.count(b"PARAM_ID_DOLBY_MODULE_WRAP_ENABLE")
    if not counts["files"]:
        raise ValueError("Empty firmware inventory")
    return counts


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("donor", type=Path)
    parser.add_argument("targets", type=Path, nargs="+")
    parser.add_argument("--inventory", type=Path, action="append", default=[])
    args = parser.parse_args()
    donor = args.donor.read_bytes()
    for target in args.targets:
        print(target.name, compare(donor, target.read_bytes()))
    for folder in args.inventory:
        print(folder.name, inventory(folder))
