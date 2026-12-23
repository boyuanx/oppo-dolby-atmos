# Android DRM capability probe

This probe reads Android's public DRM and decoder declarations. It creates a `MediaDrm` object to query its policy and closes it without opening a session. It uses no device identifiers, media samples, keys, provisioning, or network requests. The scheme UUIDs are public constants.

## CPH2841 result

On CPH2841_17.0.1.200(EX01), the [shell experiment](../evidence/drm/shell.jsonl) listed supported schemes but both constructors threw IllegalArgumentException. The first zero-permission app run yielded no tagged log output. The second used self-targeted instrumentation and returned [133 capability records](../evidence/drm/app.jsonl). Both app installations were removed and absence verified. No playback session was opened.

| Widevine query | Supported | Secure decoder required by default |
| --- | --- | --- |
| audio/mp4 | Yes | No |
| video/mp4 | Yes | Yes |
| audio/eac3-joc | No | Indeterminate |
| audio/eac3 | No | Indeterminate |
| audio/mp4a-latm | No | Indeterminate |

For audio/mp4, all four supported explicit security-level queries also returned false for the secure decoder requirement. HW_SECURE_ALL was unsupported for this combination. Device-level answers do not indicate which scheme or level Apple Music uses. The same device listed three AAC decoders and zero E-AC-3 or JOC decoders. A negative elementary MIME result is not a direct test of playback.

## Reproduction

Build with SDK platform 36, Build Tools 36.0.0, and a JDK. The probe requires API 31+. Use one authorized test device. For a host-only check, run the report and unit tests without installing anything.

```sh
python3 -B drm/report.py evidence/drm/app.jsonl
python3 -B -m unittest discover -s drm
```

For a new app-context capture use a dedicated test device where the package does not exist. The app has no permissions. It targets only itself. An interactive launch also supports logcat on devices that expose app logs.

```sh
LAB=$(mktemp -d)
bash drm/build.sh "$LAB" --app
adb -s "$SERIAL" install --no-incremental "$LAB/DrmCapabilityProbe.apk"
adb -s "$SERIAL" shell am instrument -w -r local.audio.atmosdrm/.ProbeInstrumentation > "$LAB/run.txt"
adb -s "$SERIAL" uninstall local.audio.atmosdrm
grep '^{"kind":' "$LAB/run.txt" > "$LAB/app.jsonl"
python3 -B drm/report.py "$LAB/app.jsonl"
```

The output directory holds the test signing key and the results. Use a private directory. Without an argument, `drm/build.sh` creates one and prints its path. Pass the built `drm-probe.jar` to `drm/collect.py` for a shell capture.

## Read the JSON lines

- `scheme` reports generic Widevine or ClearKey support. `scheme_mime` reports the MIME-specific response with no security level or one of Android's five named security levels. `audio/mp4`, `video/mp4`, and `video/webm` are container probes. `audio/eac3-joc`, `audio/eac3`, `audio/mp4a-latm`, and `video/avc` are elementary codec comparisons. Android documents the support API in terms of containers, so a negative result for an elementary MIME does not establish encrypted-track compatibility. [Android `MediaDrm` API](https://developer.android.com/reference/android/media/MediaDrm#isCryptoSchemeSupported(java.util.UUID,%20java.lang.String,%20int))
- `requires_secure_decoder` reports the DRM scheme's answer at its default security level and at each named level with a positive `scheme_mime` result for the exact MIME. The default is the highest supported security level. If the corresponding `scheme_mime` row at level `unspecified` is false or errored, treat the raw default `requires_secure_decoder` value as indeterminate. An absent row means the call was skipped. A row with `error` reports a failed query by exception class. [Android secure decoder query](https://developer.android.com/reference/android/media/MediaDrm#requiresSecureDecoder(java.lang.String,%20int))
- `decoder` and `decoder_count` report declared decoders from `MediaCodecList.ALL_CODECS`, including aliases. Android defines `FEATURE_SecurePlayback` for video decoders, so the `video/avc` rows provide a comparison and an absent audio flag does not establish whether encrypted audio can play. These capability calls cannot establish an app's license policy, decoder choice, or playback result. [Android codec capabilities](https://developer.android.com/reference/android/media/MediaCodecInfo.CodecCapabilities#FEATURE_SecurePlayback)
