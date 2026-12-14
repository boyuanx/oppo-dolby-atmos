# Compiled factory list and software service restart

**The emulator failed the dependency test for both donors.** The source change adds a factory name, but the Xiaomi decoder also needs libraries unavailable to the stock software module. No modified service was started on the Oppo. Only public module metadata was read there.

## What was built

The [generator](../../product/software/factory_list.py) compared Android 17's production factory list to [36 Oppo library names](../software-store/factories.txt). It produced a [source diff](../../product/software/factory-list.patch) for C2Store.cpp and the registrant runtime dependencies. The diff applied cleanly to local copies of the [Android 17 factory source](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/codec2/vndk/C2Store.cpp#1265) and [build definition](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/module/codecserviceregistrant/Android.bp#9). All 37 generated names matched the patched constructor in order. [Source and build hashes](build.sha256).

The [native comparison](../../runtime/software_store.cpp) was compiled with LAB_COMPILED_FACTORIES and the generated include, using the Android 17 SDK APEX library. It passes those factories to GetTestComponentStore in its own process. The diff needs a Soong definition for the decoder and compatible dependencies before use in a production product. No production libcodec2_vndk rebuild, signed replacement APEX or flashable module was produced.

## Results

The [stock Android 17 userdebug AVD](info.txt) ran enforcing. It lacked KernelSU and Magic Mount RS. Ordinary bind mounts tested file visibility. The two trials below answer different questions.

| Trial | HyperOS 3 | HyperOS 4 |
|---|---|---|
| Compiled list in an ordinary standalone executable | [37 entries, decoded](compiled.log) | [37 entries, decoded](compiled4.log) |
| Same executable under the software APEX path with private mounts | [libdmshal.so needs libbinder.so](private-check.log) | [libmisight.so needs libjsoncpp.so](private4.log) |

Both standalone runs kept the 36 baseline name and MIME pairs and decoded the same clear 2,361-frame input. The [OS3 hash](compiled.sha256) and [OS4 hash](compiled4.sha256) match the [prior PCM reference](../software-store/after.log). Stereo output and the existing shortfall still apply. No Apple Music or protected playback was attempted.

For each private trial the standalone binary was a sibling of the stock executable in a process-private copy of the APEX directory layout. The library directory retained the stock SDK libraries and added the [donor inputs](variants.sha256). The process used the module path without a custom library search environment. It loaded all 36 original components and failed during the expanded list. It did not run as the real init service or enter its sandbox. The mounted views disappeared with the processes. The parent kept its original service.

The [SDK](sdk-link.txt) and [Oppo](phone-link.txt) default namespace both expose libbinder_ndk.so from the system. They omit libbinder.so. The [emulator process](loaded.txt) maps libbinder.so elsewhere, which alone does not establish availability to the decoder. Both donors have [19 versioned C++ Binder imports each](imports.log). [Android 17's build rules](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/libs/binder/Android.bp#661) restrict libbinder to the platform and direct APEX users to the NDK interface. The [dependency comparison](missing.log) covers the supplied libraries, including optional OS4 components. Only the first runtime failure for each donor was observed. The Oppo comparison is static.

## Actual service and rollback

The [stock restart](after-restart.log) changed media.swcodec from [509](before-restart.log) to 2176. We then mounted a copy of the stock codec XML with the E-AC-3 decoder entry added. The file hashes matched in the shell, init and software process views [before](prexml.log), [mounted](xmlmounted.log), [after restart](xmlrestart.log) and [after restoration](xmlrestored.log). The software service changed to PID 2436 and then 2470. Other tracked processes, including mediaserver, retained their PIDs. This verifies file visibility, not an XML reparse.

A repeat used the public probe [before](public-before.jsonl), [mounted with a fresh service](public-mounted.jsonl) and [after rollback](public-restored.jsonl). AAC reached EOS with identical PCM in each run. Public JOC remained unavailable. We removed the probe, verified [stock XML, enforcing mode and a running service](final-health.log), and stopped the AVD.

The [production loader](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/codec2/vndk/C2Store.cpp#1159) makes a failed factory library load fatal. Installing a list known to fail these checks risks interrupting other software codecs. The next prerequisite is an APEX-compatible decoder dependency chain, including a compatible DMS implementation. An integrated build must then pass public AAC and JOC tests before a phone trial.

Replay the recorded evidence with `python3 -B -m unittest discover -s runtime`. This checks saved results only.
