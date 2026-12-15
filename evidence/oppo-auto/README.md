# Automatic activation on CPH2841

The installed version 2 module recovered JOC discovery on firmware CPH2841_17.0.1.200(EX01) during a KernelSU soft reboot with temporary root already active. The host issued no codec or registry restart during activation.

| Observation | Codec PID | Media PID | Public result |
|---|---:|---:|---|
| Stock baseline after disabling version 1 and refreshing media | 29106 | 29104 | AAC only |
| Version 2 mounted, boot hook running | 29106 | 29104 | Pending |
| Hook reported ready | 10918 | 10916 | AAC, AC-3, E-AC-3 and JOC |
| KernelSU Action repeated | 10918 | 10916 | Ready |

The [short ClearKey probe](public.jsonl) then decoded 100 encrypted JOC units. The muted playback head reached all 150,143 returned frames and the PCM matched the reference. The diagnostic app was removed. SELinux stayed enforcing. A full power cycle and renewed temporary root were not tested.

The supplied Xiaomi.eu ZIP and extracted vendor folder produced identical local module ZIPs. Only the builder kit is intended for sharing.
