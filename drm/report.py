"""Summarize public capability queries without inferring Apple Music policy."""
import json
from pathlib import Path
import sys

def summarize(rows):
    key = {}
    for row in rows:
        kind = row["kind"]
        if kind not in ("scheme_mime", "requires_secure_decoder", "decoder_count"):
            continue
        index = (kind,row.get("scheme"),row["mime"],row.get("level"))
        if index in key:
            raise ValueError("Repeated measurement, use exactly one probe run")
        key[index] = row.get("value")
    result = {}
    for scheme in ("Widevine","ClearKey"):
        result[scheme] = {}
        for mime in ("audio/mp4","video/mp4","audio/eac3-joc","audio/eac3","audio/mp4a-latm"):
            supported = key.get(("scheme_mime",scheme,mime,"unspecified"))
            raw = key.get(("requires_secure_decoder",scheme,mime,"default"))
            result[scheme][mime] = {
                "supported_query": supported,
                "secure_decoder_default": raw if supported is True and isinstance(raw,bool) else "indeterminate",
            }
    result["decoder_counts"] = {mime: key.get(("decoder_count",None,mime,None))
                                for mime in ("audio/eac3-joc","audio/eac3","audio/mp4a-latm")}
    return result

if __name__ == "__main__":
    print(json.dumps(summarize([json.loads(line) for line in Path(sys.argv[1]).read_text().splitlines()]),indent=2))
