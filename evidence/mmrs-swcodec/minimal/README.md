# Seven-file Android 17 emulator test

**The SDK-only lab service worked with the original 97 emulator libraries.** The [seven files](files.sha256) comprise the expanded service previously linked against the Oppo library set, the SDK codec XML with the JOC entry, and five extra libraries including the no-DMS adapter. The source tree took about 3.3 MiB. It was packaged as a read-only 16 MiB ext4 image with stock metadata for MMRS. No phone installation took place.

## Results

The [pre-mount snapshot](before.log) contains 111 original regular files in bin, etc and lib64. The [mounted snapshot](mounted.log) contains 116. Two paths changed and five were added. MMRS mirrored the original libraries under a temporary parent mount. Its [eight recorded cleanup paths](mount.log) are distinct from the larger number of child mounts. The standalone tool still returned 1 with a missing-file error in this emulator without KernelSU. The previous marker test traced a related error to status reporting. This trial did not trace the failed call.

The [new process](launch.log) retained all 36 platform entries and added JOC. The [native client](remote.log) confirmed software ownership and matched the reference. Fresh public probes failed to discover JOC [before](immediate/public.jsonl) and [on retry](retry/public.jsonl). Restarting the emulator media registry preceded successful discovery. The [short clear](clear/public.jsonl), [short ClearKey](encrypted/public.jsonl), [full clear](full-clear/public.jsonl) and [full ClearKey](full/public.jsonl) tests passed, including AAC controls. The codec and registry process identities remained stable from [refresh](refreshed.log) through [playback](afterfull.log).

The encrypted full run submitted 2,361 units and the muted stereo playback head consumed 3,623,039 frames. The 3,457-frame deficit and [configuration warning](full/codec.log) remain. Direct JOC output was unavailable. This only validates local ClearKey with non-secure decoder output. It says nothing about Apple Music entitlement, Widevine playback or spatial rendering.

[Rollback](restored.log) restored all captured stock hashes, removed the child mounts and recovered [AAC with JOC absent](rollback/public.jsonl). The probe was uninstalled and the disposable emulator shut down. Replay with `python3 -B -m unittest discover -s public_probe`.

## Stock compatibility and installation

The [Oppo](phone.log) and [SDK](sdk.log) stock service binaries differ only in their 16-byte GNU build ID at offsets 800 through 815. Both had the same 20 dynamic imports, init definition and main seccomp policy. The [comparison](abi.log) uses LLVM readelf and objcopy on private inputs. The registration libraries differ in code and read-only data. The SDK registration library imports four additional symbols. The expanded executable uses a different registration path and retains its emulator build check.

The default [KernelSU 3.3.2 installer](https://github.com/tiann/KernelSU/blob/v3.3.2/userspace/ksud/src/installer.sh#L415-L430) applies mode 0644 to ordinary files. Its listed exceptions omit the nested software APEX bin directory. The [permission helper](https://github.com/tiann/KernelSU/blob/v3.3.2/userspace/ksud/src/installer.sh#L294-L309) defaults to system_file. Those defaults differ from the [observed stock service and library labels](../oppo/stock.log). This source review covers an ordinary uncustomized ZIP. The emulator exercised a pre-labeled image, not the phone installer. [Source digests](source.sha256).
