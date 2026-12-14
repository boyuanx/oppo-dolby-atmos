# Cross-process lab

Use the disposable ARM64 API 37 AVD named AtmosIntegration on emulator-5584 with networking off. Start with the [native lab inputs](../runtime/README.md) and the [complete store inventories](../evidence/store/results.log) in os3, os4 and oppo. Keep source ROMs, libraries and test media private. The client APK bundles only the three test streams and Java code. Its sole permission is INTERNET for IPv4 loopback.

```sh
bash ipc_lab/build.sh "$LAB"
python3 -B ipc_lab/run.py "$LAB"
```

The host verifies 29 library hashes before copying them. The separate shell worker accepts one connection on a random loopback port, requires EOF and a byte-for-byte fixture match before decoding, returns its process ID and PCM, and exits. Timeout is 30 seconds. The Java app computes SHA-256 over the received bytes. The runner checks distinct PIDs, lengths, lifecycle results and hashes against the earlier in-process run. The negative control uses different data of exactly the same length and requires the worker’s mismatch exit 7. This protocol tests data movement. It cannot be selected by Android MediaCodecList.

## Tail control

Create these inputs beside tone.ec3. The 30 ms marker starts at 980 ms.
```sh
ffmpeg -f lavfi -i 'aevalsrc=if(between(t\,0.98\,1.01)\,0.2*sin(2*PI*997*t)\,0):s=48000:d=1.024' -ac 2 -c:a eac3 -b:a 192k -f eac3 end.ec3
ffmpeg -f lavfi -i anullsrc=r=48000:cl=stereo:d=0.128 -c:a eac3 -b:a 192k -f eac3 pad.ec3
cat end.ec3 pad.ec3 > extended.ec3
```
Use the [store loop](../runtime/store-results.md) for end and extended, naming outputs 3-end.pcm, 4-end.pcm, 3-extended.pcm and 4-extended.pcm. Run `python3 ipc_lab/tail.py "$LAB"` on the collected output. For separate comparisons set LAB_EMPTY_EOS=1 to queue an empty EOS work item or LAB_DRAIN=1 to request a drain after the last packet. Leave both unset for ordinary input.
