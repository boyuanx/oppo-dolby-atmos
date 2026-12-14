# Can the Xiaomi stores expose the decoder to Apple Music?

Both Xiaomi stores enumerate and create the DD+ JOC decoder in an isolated Android 17 process. Neither is registered on the Find X9 Ultra. Apple Music still has no public decoder on the phone's tested output.

**Start with HyperOS 3 for a store integration trial.** The earlier recommendation favored HyperOS 4 based on static service dependencies. At runtime its store also requires six Xiaomi codec libraries unrelated to DD+. HyperOS 3 has the smaller tested store and an instance name present in the Oppo service labels. Its older HIDL dependencies remain a separate concern for the service executable. No donor HAL service was launched.

## Test results

| Test | HyperOS 3 | HyperOS 4 |
|---|---|---|
| Store | vendor.componentStore.dolby | android.componentStore.mi |
| Donor AIDL name | default9 | vendor0_software |
| Number of components listed | 2 | 8 |
| Donor libraries in passing store test | 9 | 15 |
| DD+ component type and rank | audio/eac3-joc, 8 | audio/eac3-joc, 8 |
| Interface and component creation by name | Passed | Passed |
| Output hashes matching earlier direct decoding | 3 of 3 | 3 of 3 |

Each store was loaded with the same five Oppo libraries as the [mixed test](../evidence/mixed/results.log), plus the emulator's standard platform libraries. The harness invoked listComponents, looked for c2.dolby.eac3.decoder, and asked that store for the interface and component. The output tests cover a 997 Hz tone, Dolby's full JOC channel-identification sample and a non-JOC 5.1 control. The earlier 3,457-frame shortfall is unchanged. No claim of headphone spatialization or car delivery follows from these stereo results.

- [Listings, loaded paths and output hashes](../evidence/store/results.log) and [PCM checks](../evidence/store/pcm.txt)
- [Single-file omission tests](../evidence/store/omissions.log). Omitting the AC-4 library aborted enumeration for both stores. Leaving out any single AIHC, AIVC or MIHC encoder or decoder did the same for HyperOS 4. All eight experimental processes exited 134. This is why the eight-library direct-decoder bundle should not be used as a complete store.
- [Direct factory controls and public codec discovery](../evidence/store/control.log). The test process could create a working component, while MediaCodecList found AAC and returned null for JOC.

## Why the stock Oppo does not see the store

The [read-only CPH2841 checks](../evidence/store/oppo.txt) show AIDL selection, the _canoe_v2 configuration and live default and software instances. The names default9, vendor0_software and dolby were absent from service checks. The default9 label is not a declaration or a running service. Neither _canoe_v2 vendor entry point directly includes the ODM file containing the Dolby include. I could not establish whether separate Oppo code reads it.

The public [AOSP Codec2 client](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/main/media/codec2/hal/client/client.cpp#2443) enumerates declared instances and caches the list. The [codec list builder](https://android.googlesource.com/platform/frameworks/av/+/master/media/codec2/sfplugin/Codec2InfoBuilder.cpp#535) checks component interfaces and XML entries. These are upstream references. The vendor's exact source was not available.

Temporary root alone does not supply those declarations or make a process-local decoder public. The next meaningful integration test requires an isolated system build with the chosen component store declared and started, the matching codec entries loaded by that build and normal MediaCodec discovery verified after boot. Require actual decoding via MediaCodec before testing Apple Music. Do not infer service readiness from the label or the presence of XML alone.

## Reproduction

Use the [runtime build and lab setup](README.md). Use the donor file names and hashes at the start of results.log with the five matching Oppo libraries. For each donor number (3 or 4), substitute the store option for the direct decoder filename in the existing lab. This command operates inside the test process and does not register a system service.

```sh
for n in 3 4; do
  for sample in tone joc surround; do
    LD_LIBRARY_PATH="$PWD/os$n:$PWD/oppo:/apex/com.android.media.swcodec/lib64" \
      timeout 25 ./interface "--store$n" "$sample.ec3" "os$n-$sample.pcm"
  done
done
```

The store entry points are private C++ interfaces specific to the tested builds. The library inventory describes the in-process test only. No library or service was installed on the phone.
