"""Disposable RoomLab extension. Emulator-only audio policy and lab signing."""
import re
import filecmp
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def verify_stage(donor, stage):
    for library in sorted(stage.glob("*.so")):
        candidates = (donor / "lib64" / subdir / library.name for subdir in ("", "hw", "soundfx"))
        if not any(src.is_file() and filecmp.cmp(src, library, shallow=False) for src in candidates):
            raise ValueError(f"Factory stage differs from donor: {library.name}")


def configure(put, read, donor, factory, stock, plugin=None):
    dms = Path(__file__).resolve().parents[1] / "dap/dms"
    props = read("build.prop")
    if not props or b"ro.audio.spatializer_enabled=" in props:
        raise ValueError("unexpected SDK spatializer configuration")
    put("build.prop", props + b"\nro.audio.spatializer_enabled=true\n", "vendor_file")
    labels = "etc/selinux/vendor_file_contexts"
    contexts = read(labels) + b"\n/vendor/bin/hw/dapfactory u:object_r:hal_audio_default_exec:s0\n"
    put("bin/hw/dapfactory", factory / "dapfactory", "hal_audio_default_exec")
    put("etc/init/vendor.roomlab.rc", dms / "factory.rc")
    for name in ("manifest_audiocorehal_default.xml", "audioeffectservice_qti.xml"):
        root = ET.parse(donor / "etc/vintf/manifest" / name).getroot()
        for hal in list(root.findall("hal")):
            if hal.findtext("fqname") == "IModule/usb":
                root.remove(hal)
        put("etc/vintf/manifest/" + name, ET.tostring(root))
    lib = donor / "lib64"
    stage = factory / "stage"
    verify_stage(donor, stage)
    paths = [lib / "hw/libaudioeffecthal.qti.so", stage / "libaudiocorehal.default.so",
             stock / "libOplusSpatializerAidl.so"]
    overrides = {"libtinyxml2.so", "libaudioutils.so", "libbluetooth_audio_session_aidl.so",
                 "android.hardware.bluetooth.audio-impl.so"}
    paths.extend(lib / name for name in sorted(overrides))
    name = "libOplusSpatializerAidl.so"
    uuid = "de4d6aaf-4e9d-473d-8168-4ce92d50a637"
    if plugin:
        worker = plugin.parent / "roomworker"
        tuning = plugin.parent / "dax-default-spatializer.xml"
        if tuning.is_file():
            paths.append(stage / "libswspatializeraidl.so")
            put("etc/dolby/" + tuning.name, tuning)
            put("odm/etc/dolby/" + tuning.name, tuning)
        if worker.is_file():
            put("bin/hw/roomworker", worker, "hal_room_worker_exec")
            policy = "etc/selinux/vendor_sepolicy.cil"
            rules = Path(__file__).parent / "framework/worker.cil"
            cil = read(policy) + b"\n" + rules.read_bytes()
            services = "etc/selinux/vendor_service_contexts"
            entries = read(services) + b"\nlocal.audio.ISpatializer/roomlab u:object_r:hal_room_service:s0\n"
            contexts += b"/vendor/bin/hw/roomworker u:object_r:hal_room_worker_exec:s0\n"
            if (plugin.parent / "with-dms").is_file():
                sys.path.insert(0, str(dms))
                from service_policy import service_domain

                contexts += (rb"/vendor/bin/hw/vendor\.dolby\.dms\.service u:object_r:hal_lab_dms_exec:s0"
                             b"\n/data/vendor/dolby(/.*)? u:object_r:hal_lab_dms_data:s0\n")
                entries += b"vendor.dolby.dms.IDms/default u:object_r:hal_lab_dms_service:s0\n"
                cil += service_domain("hal_lab_dms").encode()
                cil += (dms / "policy.cil").read_bytes().replace(b"hal_lab_probe", b"hal_room_worker")
                executable = "bin/hw/vendor.dolby.dms.service"
                put(executable, donor / executable, "hal_lab_dms_exec")
                rc = (dms / "service.rc").read_text().splitlines()
                put("etc/init/vendor.dms.rc", ("\n".join(x for x in rc if "daptest" not in x) + "\n").encode())
                for item in ("etc/vintf/manifest/dms-service.xml", "etc/card-defs.xml",
                             "etc/mem_logger_config.xml", "etc/dolby/dax-default.xml"):
                    put(item, donor / item)
                paths.extend(p for p in sorted(stage.glob("*.so"))
                             if p.name not in overrides and not read("lib64/" + p.name))
            put(policy, cil)
            put(services, entries, "vendor_service_contexts_file")
            put("etc/init/vendor.roomworker.rc", b"""
service vendor.roomworker /vendor/bin/hw/roomworker
    class hal
    user audioserver
    restart_period 2
""")
        paths.append(plugin)
        name = plugin.name
        uuid = "779c2e03-befa-4cd6-aa01-41efab51c931"
    put(labels, contexts, "vendor_configs_file")
    seen = set()
    while paths:
        path = paths.pop()
        if path.name in seen:
            continue
        seen.add(path.name)
        if not re.fullmatch(r"[a-zA-Z0-9_.@+-]+[.]so", path.name):
            raise ValueError(path.name)
        directory = "lib64/soundfx/" if path.name == name else "lib64/"
        put(directory + path.name, path, "vendor_file")
        info = subprocess.check_output(["llvm-readelf", "-d", path], text=True)
        for dep in re.findall(r"NEEDED.*?\[([a-zA-Z0-9_.@+-]+[.]so)\]", info):
            if dep in seen or dep in overrides:
                continue
            if dep in ("liboplus_audiox.so", "libMNN.so", "libc++_shared.so"):
                paths.append(stock / dep)
            elif (stage / dep).is_file() and not read("lib64/" + dep):
                paths.append(stage / dep)
    effects = ET.parse(dms / "effects.xml")
    for element in effects.iter():
        if element.tag.endswith("}library"):
            element.set("path", name)
        if element.tag.endswith("}effect"):
            element.set("uuid", uuid)
    if plugin and (plugin.parent / "with-session").is_file():
        ns = "{http://schemas.android.com/audio/audio_effects_conf/v2_0}"
        ET.SubElement(effects.getroot().find(ns + "effects"), ns + "effect",
                      name="atmos_eq", library="spatializer",
                      uuid="779c2e01-befa-4cd6-aa01-41efab51c931",
                      type="779c2e00-befa-4cd6-aa01-41efab51c931")
    ET.register_namespace("", "http://schemas.android.com/audio/audio_effects_conf/v2_0")
    put("etc/audio_effects_config.xml", ET.tostring(effects.getroot()))

    policy = "etc/primary_audio_policy_configuration.xml"
    root = ET.fromstring(read(policy))
    ET.SubElement(root.find("devicePorts"), "devicePort", tagName="Wired Headphones",
                  type="AUDIO_DEVICE_OUT_WIRED_HEADPHONE", role="sink")
    port = ET.SubElement(root.find("mixPorts"), "mixPort", name="spatializer",
                         role="source", flags="AUDIO_OUTPUT_FLAG_SPATIALIZER")
    # The virtual primary ALSA device accepts S16. AudioFlinger keeps float effect queues.
    ET.SubElement(port, "profile", name="", format="AUDIO_FORMAT_PCM_16_BIT",
                  samplingRates="48000", channelMasks="AUDIO_CHANNEL_OUT_STEREO")
    ET.SubElement(root.find("routes"), "route", type="mix", sink="Wired Headphones",
                  sources="primary output,spatializer")
    put(policy, ET.tostring(root))
