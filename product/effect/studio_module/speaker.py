"""Build a local 8-slot Dolby toggle spatializer XML from the matched Xiaomi ODM pair."""
from hashlib import sha256
import re
from xml.etree import ElementTree

DAP = "808f849e459e5f34ee1b28c690a76bd8aa01e2de1787031615a5c15c6e044e39"
BASE = "0120f9815b86b764628b7d0f90d60e9bf95464c76bb55e7a37c6b4f26e6164b2"
NAMES = ("Dynamic", "Movie", "Music", "Voice")
SLOTS = ("Dynamic", "Movie", "Music", "Voice", "long_video", "short_video", "navigation", "cinema")


def _profile(xml, name):
    profile, = re.findall(rb'<profile [^>]*name="' + name.encode() + rb'"[^>]*>.*?</profile>',
                          xml, flags=re.DOTALL)
    return xml.index(profile), profile


def _endpoint_in(profile, kind):
    block, = re.findall(rb'<endpoint_type id="' + kind.encode() + rb'">.*?</endpoint_type>',
                        profile, flags=re.DOTALL)
    return profile.index(block), block


def endpoint(xml, name):
    # Preserve every byte outside the selected endpoint, including line endings.
    p_start, profile = _profile(xml, name)
    e_start, block = _endpoint_in(profile, "speaker")
    return p_start + e_start, block


def _set_value(block, tag, value):
    pattern = rb'(<' + tag.encode() + rb'\s+value=")[^"]*(")'
    updated, count = re.subn(pattern, rb'\g<1>' + value.encode() + rb'\g<2>', block)
    if count != 1:
        raise ValueError(f"Expected single <{tag} value=...> element, found {count}")
    return updated


def _set_profile_header(profile, slot, name):
    header = f'<profile id="{slot}" name="{name}" group="spatializer">'.encode()
    updated, count = re.subn(rb'<profile\b[^>]*>', header, profile, count=1)
    if count != 1:
        raise ValueError(f"Expected profile header for slot {slot}")
    return updated


def _build_slot(slot, movie_shell, music_shell, movie_speaker, music_speaker,
                hp_template, other_template, keep_virtualizer):
    surround = bool(slot & 1)
    leveler = bool(slot & 2)
    ieq = bool(slot & 4)
    profile = _set_profile_header(movie_shell if surround else music_shell, slot, SLOTS[slot])

    spk = movie_speaker if surround else music_speaker
    spk = _set_value(spk, "dialog-enhancer-enable", "false")
    spk = _set_value(spk, "dialog-enhancer-amount", "0")
    spk = _set_value(spk, "mi-dialog-enhancer-steering-enable", "false")
    spk = _set_value(spk, "volume-leveler-enable", "true" if leveler else "false")
    spk = _set_value(spk, "ieq-enable", "true" if ieq else "false")
    spk = _set_value(spk, "ieq-amount", "9" if ieq else "6")
    if keep_virtualizer:
        spk = _set_value(spk, "virtualizer-enable", "true")

    def configure_headphone(tpl):
        ep = _set_value(tpl, "surround-boost", "96" if surround else "0")
        ep = _set_value(ep, "volmax-boost", "32" if surround else "0")
        ep = _set_value(ep, "volume-leveler-enable", "true" if leveler else "false")
        ep = _set_value(ep, "ieq-enable", "true" if ieq else "false")
        return ep

    for kind, content in (
        ("speaker", spk),
        ("headphone", configure_headphone(hp_template)),
        ("other", configure_headphone(other_template)),
    ):
        start, old = _endpoint_in(profile, kind)
        profile = profile[:start] + content + profile[start + len(old):]
    return profile


def transfer(base, dap, keep_virtualizer=False):
    if sha256(base).hexdigest() != BASE or sha256(dap).hexdigest() != DAP:
        raise ValueError("Expected the matched Xiaomi ODM spatializer and DAP files")
    nl = b"\r\n" if b"\r\n" in base else b"\n"

    # Clone GEQ preset 6 -> preset 7 immediately after preset 6.
    preset6, = re.findall(rb'<preset id="6" type="geq">.*?</preset>', base, flags=re.DOTALL)
    p6_end = base.index(preset6) + len(preset6)
    preset7 = preset6.replace(b'<preset id="6" type="geq">', b'<preset id="7" type="geq">', 1)
    result = base[:p6_end] + nl + b"  " + preset7 + base[p6_end:]

    _, movie_shell = _profile(result, "Movie")
    _, music_shell = _profile(result, "Music")
    _, hp_template = _endpoint_in(music_shell, "headphone")
    _, other_template = _endpoint_in(music_shell, "other")
    _, movie_speaker = endpoint(dap, "Movie")
    _, music_speaker = endpoint(dap, "Music")
    if nl == b"\n":
        movie_speaker = movie_speaker.replace(b"\r\n", b"\n")
        music_speaker = music_speaker.replace(b"\r\n", b"\n")

    # Replace the full <profile id="0"> ... <profile id="6"> block with slots 0..7.
    matches = list(re.finditer(rb'<profile\b[^>]*>.*?</profile>', result, flags=re.DOTALL))
    if len(matches) < 7:
        raise ValueError(f"Expected 7 base profiles, found {len(matches)}")
    span_start = matches[0].start()
    span_end = matches[-1].end()
    slots = [
        _build_slot(slot, movie_shell, music_shell, movie_speaker, music_speaker,
                    hp_template, other_template, keep_virtualizer)
        for slot in range(len(SLOTS))
    ]
    result = result[:span_start] + (nl + b"  ").join(slots) + result[span_end:]

    # Remove Xiaomi's hardcoded headphone audio-optimizer curve (+3 dB lows/mids vs +0.75 dB highs).
    tuning_matches = list(re.finditer(
        rb'<tuning\b[^>]*name="headphone_spatializer"[^>]*>.*?</tuning>', result, flags=re.DOTALL))
    if len(tuning_matches) != 1:
        raise ValueError(f"Expected single headphone_spatializer tuning, found {len(tuning_matches)}")
    tm = tuning_matches[0]
    hp_tuning = _set_value(tm.group(0), "audio-optimizer-enable", "false")
    result = result[:tm.start()] + hp_tuning + result[tm.end():]

    root = ElementTree.fromstring(result)
    geq_ids = sorted(int(el.attrib["id"]) for el in root.findall("./preset[@type='geq']"))
    profile_ids = sorted(int(el.attrib["id"]) for el in root.findall("./profile"))
    if geq_ids != list(range(8)) or profile_ids != list(range(8)):
        raise ValueError(f"Unexpected generated IDs: geq={geq_ids} profiles={profile_ids}")
    hp_opt = root.find("./tuning[@name='headphone_spatializer']/data/audio-optimizer-enable")
    if hp_opt is None or hp_opt.attrib.get("value") != "false":
        raise ValueError("Expected headphone_spatializer audio-optimizer-enable=false")
    return result
