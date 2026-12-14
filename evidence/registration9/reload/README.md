# Late VINTF mount followed by a service-manager restart

**Both emulator trials recognized default9 after the restart. Both also entered shutdown.** The identical image without a mounted fragment failed the same checkpoint. These were disposable Android 17 userdebug AVDs with SELinux enforcing. The physical Oppo was untouched.

The [image](identity.log) used the [canoe experiment](../../../product/isolated/REGISTRATION.md#oppo-service-identity-and-merged-manifest-check) with the decoder and on-demand init definition available from initial boot. The [reload variant](../../../product/isolated/vendor.py) initially supplied a valid empty device fragment and kept the authenticated V1 fragment outside VINTF. After boot an emulator-only bind mount replaced the placeholder. All observations used the same debug caller within each run. Neither KernelSU nor Magic Mount RS was installed in these AVDs.

| Stage | Fresh libvintf | Binder declaration | Live handle |
|---|---|---|---|
| [Before mount](before/stores.log) | [Absent](before/dm.json) | No | No |
| [After mount](mounted/stores.log) | [V1](mounted/dm.json) | No | No |
| [After restart](after/stores.log) | [V1](after/dm.json) | Yes | Initially absent |
| [Second run after a client request](repeat/handles.log) | [V1](repeat/after/dm.json) | Yes | V1 hash verified |
| [Restart with no mount](control/after/stores.log) | [Absent](control/after/dm.json) | No | No |

In the [first run](startup.log) the manager PID changed from 257 to 2642. The [mounted](mounted/views.log) and [post-restart](after/views.log) hashes match in the shell, PID 1 and manager views. The boot identifier stayed constant through the measurements. In the [repeat](repeat/startup.log) PID 256 became 2549. The V1 client succeeded at approximately 44.63 seconds of uptime. At 47.22 seconds system_server requested a reboot. There was no sustained playback test.

## Why the result is unsuitable for the phone

Restarting the manager also restarted framework and media processes. All three runs logged a missing volume daemon connection followed by a checkpoint failure and a reboot request. In the control the volume daemon kept PID 273 but its Binder handle changed from [available](control/vold-before.log) to [missing](control/vold-after.log). The [control log](control/startup.log) shows the same failure without a Dolby launch. The evidence implicates disruption of existing service registrations. It does not establish the precise internal cause of the failed checkpoint. All three AVDs were closed during shutdown. No successful reboot or recovery is claimed.

The [Oppo trial](../../mmrs-vintf9/README.md) had no preloaded Dolby init service or executable and used a different file label. Even recognition of the fragment on that phone would not establish a working decoder. The [Oppo init configuration](../../mmrs-vintf9/refresh/manager.log) also marks the manager critical and specifies wide restart effects. Avoid using this procedure on the phone.

Replay the archived comparisons without contacting any device with `python3 -B -m unittest discover -s product/isolated`. The image integrity check additionally uses the private lab environment described in the [V1 report](../../../product/isolated/V1.md).

## Follow-up on restarting vold after servicemanager

**The second restart caused a full reboot on all three fresh AVDs.** The failure changed from a checkpoint commit error to `reboot,vold-failed`. This is not evidence of a successful checkpoint. Android init had already entered shutdown before the replacement vold came up.

| Timing on the same signed image | Binder measurement | Outcome |
| --- | --- | --- |
| [Late mount, restart vold once the new manager was ready](voldone/sequence.log) | The missing storage handle returned briefly. | [Full reboot](voldone/events.log) |
| [No mount, same restart sequence](voldcontrol/sequence.log) | The same loss and brief return occurred. | [Full reboot](voldcontrol/events.log) |
| [Late mount, wait for a confirmed V1 handle](voldlive/sequence.log) | default9 went from declared and live to declared without a handle during shutdown. | [Full reboot](voldlive/events.log) |

In the delayed test the client verified the V1 interface hash at 42.40 seconds of uptime. The [init log](voldlive/events.log) shows the original vold stopped at 42.455 s. Its [reboot_on_failure rule](voldlive/identity.log) took effect at 42.467 s. The replacement process started at 42.534 s, after shutdown had begun. The second version query could no longer obtain the Dolby store. No sustained playback test was possible.

The [original](voldlive/mounted/state.log) and [recovered](voldlive/stable/state.log) boot IDs differ. After each reboot the temporary mount was gone, the user was unlocked, and stock stores and storage were back in Binder. See the [early restart](voldone/final.log), [no-mount control](voldcontrol/final.log) and [delayed restart](voldlive/final.log) final checks. The first run had an initial unprivileged recovery sample with restricted process visibility. The stable samples use the same debug caller as the baseline.

All three disposable instances were closed. No init rules or SELinux policy were changed. The Oppo was untouched. The same replay command above covers these results.
