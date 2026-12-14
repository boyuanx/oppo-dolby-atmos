"""Strict lab equivalence check. Does not certify spatial rendering or Apple Music."""
import argparse
import json
from pathlib import Path
import sys

JOC = "audio/eac3-joc"
CODEC = "c2.dolby.eac3.decoder"
REFERENCE = "f21ea12631252735125d207010e796d2fd1e5d5e9d3d6619c2b94506b2f11b0c"
FULL_REFERENCE = "7e6d0c5a48ae7979e0eac2e6645deb8952a04cb7e8d8c1e92747d5bd405c5cea"


def encrypted_playback(row, units):
    track = row.get("playback") or {}
    frames = track.get("target_frames")
    return ("drm_release_error" not in row and "release_error" not in row
            and row.get("drm_scheme") == "clearkey" and row.get("media_crypto") is True
            and row.get("secure_decoder_required") is False
            and row.get("encrypted_access_units") == row.get("input_access_units") == units
            and track.get("status") == "success" and track.get("channels") == 2
            and track.get("sample_rate_hz") == 48000 and track.get("pcm_encoding") == 2
            and isinstance(frames, int) and frames > 0 and frames * 4 == row.get("pcm_bytes")
            and track.get("written_frames") == frames
            and track.get("start_head_frames") == 0 and track.get("final_head_frames") == frames)


def check(remote, rows, owner, codec_log="", mode=None, full=False, clearkey=False, goldfish=False):
    if owner not in ("default1", "default9", "vendor0_software", "software"):
        raise ValueError("Unexpected owner")
    if ([row.get("event") for row in rows] !=
            ["started", "decoder_discovery", "direct_playback", "decode", "decode", "completed"]
            or len({r["run"] for r in rows}) != 1 or not rows[0]["run"]):
        raise ValueError("Expected one complete public probe run")
    _, discovery, _, aac, joc, done = rows
    native = remote.splitlines()
    # Android 17 publishes a per-MIME name for the multi-type Dolby component.
    public_name = discovery.get("decoder")
    goldfish = goldfish or owner in ("default1", "software") or bool(codec_log)
    names = (CODEC, CODEC + ".eac3-joc") if goldfish else (CODEC,)
    linked = (not goldfish or (
        rows[0].get("sdk") == 37
        and "16571990" in rows[0].get("build", "")
        and any("Available Codec2 services:" in line and f'"{owner}"' in line
                for line in codec_log.splitlines())
        and f"component={CODEC} mime={JOC} owner={owner}" in native
        and joc.get("canonical_name") == public_name
        and joc.get("creation") == mode and mode in ("mime", "name")
        and f"Created component [{CODEC}] for [{public_name}]" in codec_log
        and 'string mime = "audio/eac3-joc"' in codec_log
        and joc.get("actual_name") == public_name and joc.get("configured_mime") == JOC))
    if len([x for x in native if x.startswith("status=")]) != 1:
        raise ValueError("Expected one remote run")
    def valid(row, units):
        fmt = row.get("output_format") or {}
        return (row["status"] == "success" and row["input_access_units"] == units
                and row["output_eos"] is True and 0 < row["nonzero_pcm_bytes"] <= row["pcm_bytes"]
                and fmt.get("mime") == "audio/raw" and fmt.get("sample_rate_hz") == 48000
                and fmt.get("channels") == 2 and fmt.get("pcm_encoding") in (None, 2))
    report = {
        "remote_aac": any(x.startswith("aac left=") for x in native)
                      and any(x.startswith("remote="+CODEC+" ") for x in native),
        "public_aac": aac["sample"] == "aac_control" and valid(aac, 95)
                      and done["aac_control"] == "success",
        "remote_dolby": all(x in native for x in [
            "store="+owner, "AAC interface=yes Dolby interface=yes",
            f"remote={CODEC} create=0 owner={owner}", "JOC PCM matches short stereo reference", "status=0"]),
        "public_discovery": discovery["status"] == "available" and public_name in names
                            and discovery["mime"] == JOC and discovery["sample_rate_hz"] == 48000
                            and discovery["channels"] == 2 and done["decoder_discovery"] == "available",
        "public_reference": joc["sample"] == "dolby_joc" and valid(joc, 2361 if full else 100)
                            and joc["requested_mime"] == JOC and joc["decoder"] == public_name and public_name in names and linked
                            and joc["pcm_sha256"] == (FULL_REFERENCE if full else REFERENCE)
                            and joc["pcm_bytes"] == (14492156 if full else 600572)
                            and done["dolby_joc"] == "success",
    }


    if owner == "software":
        def owned(name, mime):
            components = [line for line in native if line.startswith(f"component={name} ")]
            creations = [line for line in native if line.startswith(f"remote={name} ")]
            return (components == [f"component={name} mime={mime} owner=software"]
                    and creations == [f"remote={name} create=0 owner=software"])
        report["software_ownership"] = (
            owned("c2.android.aac.decoder", "audio/mp4a-latm") and owned(CODEC, JOC)
            and native.count("store=software") == 1 and "store=default9" not in native
            and sum(line.startswith("queue=0 ") and line.endswith(" eos=1 stop=0 release=0")
                    for line in native) == 2)
        report["software_public"] = (
            aac.get("actual_name") == "c2.android.aac.decoder"
            and aac.get("pcm_sha256") == "a5fa49d4fa28f78734798acebdece0332e9c13b2d2cfdc0ac19e10d3cd807354"
            and all("release_error" not in row for row in (aac, joc))
            and clearkey == any("drm_scheme" in row for row in rows))

    if clearkey or any("drm_scheme" in row for row in rows):
        report["clearkey_aac"] = (rows[0].get("drm_scheme") == "clearkey"
                                  and encrypted_playback(aac, 95)
                                  and aac.get("pcm_sha256") ==
                                  "a5fa49d4fa28f78734798acebdece0332e9c13b2d2cfdc0ac19e10d3cd807354")
        report["clearkey_joc"] = encrypted_playback(joc, 2361 if full else 100)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("path", type=Path)
    parser.add_argument("owner")
    parser.add_argument("--full", action="store_true")
    parser.add_argument("--clearkey", action="store_true")
    parser.add_argument("--goldfish", action="store_true")
    args = parser.parse_args()
    path = args.path
    codec_log = (path / "codec.log").read_text() if args.goldfish or args.owner == "default1" or (path / "codec.log").exists() else ""
    report = check((path/"remote.log").read_text(),
                   [json.loads(x) for x in (path/"public.jsonl").read_text().splitlines()], args.owner,
                   codec_log, path.name, args.full, args.clearkey, args.goldfish)
    print(json.dumps(report, indent=2))
    sys.exit(0 if all(report.values()) else 1)
