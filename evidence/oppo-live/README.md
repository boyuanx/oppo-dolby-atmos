# Oppo CPH2841 live software decoder · December 14, 2026

KernelSU installed **atmos_swcodec_trial** on CPH2841_17.0.1.200(EX01). The module is enabled. The service build targets the exact observed build fingerprint. The default SDK build remained byte-identical to the emulator test. The original service and XML are covered by reversible mounts and five libraries are added. All 97 stock library hashes were preserved.

## State and recovery

Magic Mount RS now has apex in its global partitions list. No other system/apex module contributions were found before activation. The original config is saved at `/data/adb/magic_mount/config.atmos-backup` with SHA-256 `7a7941a788a3fb6d5ae6f3a8c19e72c8738c81b06f0b5766acb48edabf90ab6b`. The active config hash is `7190add45c08a9cf83be46bf04ade88a8ba28901e01fef06b04080b524e8fb97`. Future modules that use system/apex may also be affected.

**Disable the trial in KernelSU before firmware or software codec APEX updates.** A changed firmware fingerprint will cause this executable to exit. The module contains no automatic restart hook. Activation after a future temporary root cycle is unverified. In this trial, a KernelSU soft reboot alone did not refresh the running service or public codec list.

For rollback, disable the trial, remove only the added apex partition setting in MMRS, then perform a full reboot to clear mounts and running service state. Preserve later unrelated configuration edits. Check that the stock service and AAC work before removing the disabled trial. The actual decoder was left active, so a live phone rollback of this package has not been performed.

## Observations

- [Before](before.log) the software PID was 31356. [Installation](install.log) initially used skip_mount and an install-only metadata step. The installer reported same-file copy warnings. The [seven expected hashes](files.sha256) and metadata matched before activation. No startup scripts or policy changes were installed.
- [After soft reboot](mounted.log), PID 31356 was still executing stock code. The active path seen by init carried the replacement hash. [Restarting the software service](live.log) registered 35 original entries plus JOC. Public app discovery was [absent](immediate/public.jsonl) and [still absent on retry](retry/public.jsonl).
- [Refreshing media](refreshed.log) changed both the media and codec PIDs on this phone. The new codec PID 31673 remained in the original service domain with seccomp active through [final verification](final.log). Raw mount lines were omitted from archived snapshots.
- The first post-refresh app log was incomplete. The zero-permission probe was rebuilt with an opt-in app-private JSON report. Short [clear](short-clear/public.jsonl) and [ClearKey](short-ck/public.jsonl), full [clear](full-clear/public.jsonl) and [ClearKey](full-ck/public.jsonl) matched the reference PCM. All AAC controls passed. The full encrypted test submitted 2,361 encrypted units and the muted stereo playback head consumed 3,623,039 frames. The temporary app and staging ZIP were removed.
- The output remains 3,457 frames short of nominal. The [configuration warning](short-clear/codec.log) and unavailable Dolby management service remain. The test used Android ClearKey with ordinary decoder output. Direct JOC playback was unavailable on the tested route. No Apple Music account, license, spatial rendering or car output was tested. Apple Music 7.0.3 was installed and running while the phone was locked.

Replay the archived checks with `python3 -B -m unittest discover -s public_probe`.

## Subsequent Apple Music playback

The user reported the Spatial Audio switch and Dolby Atmos badge in Apple Music. During playback the [live Android snapshot](apple-music/live.log) matched Apple Music PID 27630 to the active Dolby JOC decoder and an active 48 kHz AudioTrack on the SPATIALIZER thread. The input track mask 0x2D63F has 12 channel bits set. The thread reported two output channels. This establishes the playback route for the observed track. It does not verify individual speaker signals, rendering quality, or Android Auto output.
