package local.audio.atmos;

import android.media.audiofx.AudioEffect;
import android.os.IBinder;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.UUID;

/** Controls the shared Dolby spatializer for audio routed through its output. */
final class SpatialProfile {
    static final int UNSET = -1, UNAVAILABLE = -2, FAILED = -3;
    static final int SURROUND = 1, LEVELER = 2, IEQ = 4, COUNT = 8;
    static final int[] IDS = {0, 1, 2, 3, 4, 5, 6, 7};
    private static final UUID DOLBY = UUID.fromString("ccd4cf09-a79d-46c2-9aae-06a1698d6c8f");
    private static final int INCLUDE_LFE = 0x53544c46;
    private static final int BLUETOOTH = 0x53544254;
    private static final int UPMIX_STATUS = 0x53545550;
    private static final int STEREO_BASE = 0x100;
    private static final int POST_MOBILE_BASE = 0x110;
    // Private routing code only. The vendor accepts only the eight profile IDs.
    static final int MOBILE_IEQ = 8;
    static final int METER = 0x53544d54;
    static final int METER_BYTES = 28;
    private static final int LIVE_EQ_METER = 0x53544c51;
    private static final int LIVE_EQ = 0x53544c47;
    private static final int LIVE_EQ_BANDS = 20;
    static final int LIVE_EQ_METER_BYTES = METER_BYTES + Integer.BYTES + LIVE_EQ_BANDS * Short.BYTES;
    // Studio ABI v1 capability bits in the adapter's ELF note (speaker_lfe.cpp).
    private static final int SPEAKER_SWITCHES = 1, NATIVE_ROUTE = 2, LEVEL_METERS = 4;
    private static final int LIVE_EQ_GAINS = 8, STEREO_PROFILES = 16, POST_MOBILE = 32;
    private static final int ALL_CAPABILITIES = 63;
    private static final int NO_NOTE = -1;
    static final String NATIVE_ROUTE_HASH_V13 =
            "8475a8de2fadc9a3753663b302906bdbe62fcdef43ed5dd6d141915a02fa35a7";
    static final String NATIVE_ROUTE_HASH_V12 =
            "c4bc35a666b3c11458ee7fe667ac5c936ec387183fcc882d3aad7e144eb7feee";
    static final String NATIVE_ROUTE_HASH =
            "c95deff5f41961a428a96c08d34f03c1ef30b47886321906c90c6202965fd7c7";
    static final String NATIVE_ROUTE_HASH_V10 =
            "fbb7fd6ff725c2cc2aafba3dc6e9ce8ebd946eec181eca89355ca4450cd23863";
    static final String NATIVE_ROUTE_HASH_V9 =
            "2cf7bc8615d4536b6c0b4047b7aa41bf7b5787866db9a249c101d838ad3a6516";
    static final String NATIVE_ROUTE_HASH_V8 =
            "5e2a969cc3032d0b04cb0365a7add4c9aeec41e3289350f13bf50452f6fff85e";
    static final String NATIVE_ROUTE_HASH_V7 =
            "09a7fa2e73624031d42a219e8d5872bdabdac5cae2274b7a843a187ad49ac5f2";
    static final String NATIVE_ROUTE_HASH_V6 =
            "924078d2ae58825669b810b8f55735a745c6a650455f059641033b847805a9fc";
    static final String NATIVE_ROUTE_HASH_V5 =
            "f2488fbb6d7700811582701ce8a6ba58e174ad99f606d87552cb5a4905f81933";
    static final String NATIVE_ROUTE_HASH_V4 =
            "9677ec88f7957bc857d6bc50b50d4845e7b2cb120f9ed5a39519276ffe8c703d";
    static final String NATIVE_ROUTE_HASH_V3 =
            "955247ec3bb2b69848d940d8fa4716f0e6b526789d5d29468122a5b963e0553a";
    private static final String LEGACY_HASH_1 =
            "23893e9182bbfee05242fab28239e4ff5284cbe0258a2b163b8c6edee28c9ce2";
    private static final String LEGACY_HASH_2 =
            "e116257619de566f0119de1e6bcfaa54df4ad0676375b872a104426f35c5c829";
    private int layout;
    private boolean included;
    private int sent = UNSET, output, sentCapabilities;
    private IBinder audio, flinger, meterAudio;
    private final Path library;
    private Map<String, Object> adapterFile;
    private int capabilities;
    private Object meterProxy;
    private java.lang.reflect.Method meterGet, checkService;
    private int volCachedType = -1;
    private String volCachedAddr = "";
    private boolean volCachedSw;
    private long volCachedAtMs;

    SpatialProfile() {
        this(Paths.get("/vendor/lib64/soundfx/libstudiolfe.so"));
    }

    SpatialProfile(Path library) {
        this.library = library;
    }

    // Recheck identity on each use so a module hot-swap invalidates the cached capabilities.
    int adapterCapabilities() {
        try {
            Map<String, Object> file = adapterVersion();
            if (file != null && file.equals(adapterFile)) return capabilities;
            adapterFile = null;
            int detected = readAdapterNote();
            if (detected == NO_NOTE) detected = legacyCapabilities(hashLibrary());
            // Check for a replacement or concurrent in-place write during detection.
            if (file != null && !file.equals(adapterVersion())) return 0;
            capabilities = detected;
            adapterFile = file;
            return capabilities;
        } catch (IOException | java.security.NoSuchAlgorithmException | SecurityException ignored) {
            adapterFile = null;
            return 0;
        }
    }

    private Map<String, Object> adapterVersion() throws IOException {
        try {
            // ctime also changes when an in-place update preserves size and mtime.
            return Files.readAttributes(library, "unix:dev,ino,size,lastModifiedTime,ctime");
        } catch (UnsupportedOperationException | IllegalArgumentException ignored) {
            return null; // No reliable file identity available. Inspect on every use.
        }
    }

    private int readAdapterNote() throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(library.toFile(), "r")) {
            long size = file.length();
            if (size < 64) return NO_NOTE;
            ByteBuffer elf = readAt(file, 0, 64);
            // ELF64, little-endian, current version, AArch64 shared object.
            if (elf.getInt(0) != 0x464c457f || elf.get(4) != 2 || elf.get(5) != 1 || elf.get(6) != 1
                    || elf.getShort(16) != 3 || elf.getShort(18) != 183 || elf.getInt(20) != 1
                    || elf.getShort(52) != 64 || elf.getShort(54) != 56) return NO_NOTE;
            long table = elf.getLong(32);
            int count = Short.toUnsignedInt(elf.getShort(56));
            if (count > 128 || table < 64 || table > size - count * 56L) return NO_NOTE;
            int found = NO_NOTE;
            for (int i = 0; i < count; i++) {
                ByteBuffer header = readAt(file, table + i * 56L, 56);
                if (header.getInt(0) != 4) continue; // PT_NOTE
                long offset = header.getLong(8), length = header.getLong(32);
                if (length < 0 || length > 16384 || offset < 0 || offset > size - length) return NO_NOTE;
                ByteBuffer notes = readAt(file, offset, (int) length);
                while (notes.hasRemaining()) {
                    if (notes.remaining() < 12) return NO_NOTE;
                    int name = notes.getInt(), desc = notes.getInt(), type = notes.getInt();
                    long nameAligned = (name + 3L) & ~3L, descAligned = (desc + 3L) & ~3L;
                    if (name < 0 || desc < 0 || nameAligned + descAligned > notes.remaining()) return NO_NOTE;
                    int start = notes.position();
                    if (type == 0x53545544 && name == 7 && notes.getLong(start) == 0x00006f6964757453L) {
                        // Owner is "Studio\0". The descriptor is { ABI version, capabilities }.
                        if (found != NO_NOTE || desc != 8 || notes.getInt(start + 8) != 1) return NO_NOTE;
                        found = notes.getInt(start + 12) & ALL_CAPABILITIES;
                    }
                    notes.position(start + (int) (nameAligned + descAligned));
                }
            }
            return found;
        }
    }

    private static ByteBuffer readAt(RandomAccessFile file, long offset, int length) throws IOException {
        byte[] data = new byte[length];
        file.seek(offset);
        file.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private String hashLibrary() throws IOException, java.security.NoSuchAlgorithmException {
        try (java.io.InputStream input = Files.newInputStream(library)) {
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16384];
            for (int n; (n = input.read(buffer)) > 0;) sha.update(buffer, 0, n);
            return String.format("%064x", new java.math.BigInteger(1, sha.digest()));
        }
    }

    static int legacyCapabilities(String hash) {
        int nativeRoute = SPEAKER_SWITCHES | NATIVE_ROUTE;
        int meters = nativeRoute | LEVEL_METERS;
        int liveEq = meters | LIVE_EQ_GAINS;
        switch (hash) {
            case NATIVE_ROUTE_HASH_V13:
            case NATIVE_ROUTE_HASH_V12:
                return liveEq | STEREO_PROFILES | POST_MOBILE;
            case NATIVE_ROUTE_HASH:
                return liveEq | STEREO_PROFILES;
            case NATIVE_ROUTE_HASH_V10:
                return liveEq;
            case NATIVE_ROUTE_HASH_V9:
            case NATIVE_ROUTE_HASH_V8:
            case NATIVE_ROUTE_HASH_V7:
                return meters;
            case NATIVE_ROUTE_HASH_V6:
            case NATIVE_ROUTE_HASH_V5:
            case NATIVE_ROUTE_HASH_V4:
            case NATIVE_ROUTE_HASH_V3:
                return nativeRoute;
            case LEGACY_HASH_1:
            case LEGACY_HASH_2:
                return SPEAKER_SWITCHES;
            default:
                return 0;
        }
    }

    static boolean hasMeter(int capabilities) {
        return (capabilities & LEVEL_METERS) != 0;
    }

    boolean hasMeter() {
        return hasMeter(adapterCapabilities());
    }

    static boolean hasLiveEq(int capabilities) {
        return (capabilities & LIVE_EQ_GAINS) != 0;
    }

    private IBinder serviceBinder(String name) throws ReflectiveOperationException {
        // Cache only the method. A restarted service must supply a fresh binder.
        if (checkService == null)
            checkService = Class.forName("android.os.ServiceManager").getMethod("checkService", String.class);
        return (IBinder) checkService.invoke(null, name);
    }

    boolean readMeters(int capabilities, boolean levels, byte[] out) {
        if (out == null) return false;
        int key;
        if (out.length == LIVE_EQ_METER_BYTES && hasLiveEq(capabilities)) key = levels ? LIVE_EQ_METER : LIVE_EQ;
        else if (out.length == METER_BYTES && levels && hasMeter(capabilities)) key = METER;
        else return false;
        try {
            IBinder binder = serviceBinder("audio");
            if (binder == null) {
                meterAudio = null;
                meterProxy = null;
                meterGet = null;
                return false;
            }
            if (binder != meterAudio || meterProxy == null || meterGet == null) {
                meterAudio = binder;
                Class<?> service = Class.forName("android.media.IAudioService");
                meterProxy = Class.forName("android.media.IAudioService$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
                meterGet = service.getMethod("getSpatializerParameter", int.class, byte[].class);
            }
            java.util.Arrays.fill(out, (byte) 0);
            meterGet.invoke(meterProxy, key, out);
            return true;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            meterAudio = null;
            meterProxy = null;
            meterGet = null;
            return false;
        }
    }

    static short[] liveEqGains(byte[] data) {
        if (data == null || data.length != LIVE_EQ_METER_BYTES) return null;
        ByteBuffer payload = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (payload.getInt(METER_BYTES) != 1) return null;
        payload.position(METER_BYTES + Integer.BYTES);
        short[] gains = new short[LIVE_EQ_BANDS];
        for (int i = 0; i < gains.length; i++) {
            short gain = payload.getShort();
            if (gain < -192 || gain > 576) return null;
            gains[i] = gain;
        }
        return gains;
    }

    boolean isSoftwareVolume(int deviceType, String address) {
        if (deviceType != android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                && deviceType != android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                && deviceType != android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER) {
            return true;
        }
        String addr = address != null ? address : "";
        long now = android.os.SystemClock.uptimeMillis();
        if (deviceType == volCachedType && addr.equals(volCachedAddr) && now - volCachedAtMs < 1000) {
            return volCachedSw;
        }
        boolean sw = false;
        try {
            Object proxy = meterProxy;
            if (proxy == null) {
                IBinder binder = serviceBinder("audio");
                if (binder == null) return false;
                proxy = Class.forName("android.media.IAudioService$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
            }
            Class<?> attrClass = Class.forName("android.media.AudioDeviceAttributes");
            Object attr = attrClass.getConstructor(int.class, int.class, String.class)
                    .newInstance(2 /* ROLE_OUTPUT */, deviceType, addr);
            java.lang.reflect.Method getBehavior = Class.forName("android.media.IAudioService")
                    .getMethod("getDeviceVolumeBehavior", attrClass);
            int behavior = (int) getBehavior.invoke(proxy, attr);
            sw = behavior == 0; // DEVICE_VOLUME_BEHAVIOR_VARIABLE
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            sw = false;
        }
        volCachedType = deviceType;
        volCachedAddr = addr;
        volCachedSw = sw;
        volCachedAtMs = now;
        return sw;
    }

    boolean hasNativeRoute() {
        return (adapterCapabilities() & NATIVE_ROUTE) != 0;
    }

    // Older speaker-only adapters forward unknown vendor parameters to Dolby.
    boolean hasRenderer() {
        return (adapterCapabilities() & SPEAKER_SWITCHES) != 0;
    }

    static int rendererLayout(int channels, boolean nativeRoute) {
        if (channels == 2) return 2;
        if (channels == 12) return nativeRoute ? 12 : 0;
        return 0;
    }

    int bluetoothHint(int channels) {
        return bluetoothHint(channels, adapterCapabilities());
    }

    static boolean validStereo(int value) {
        return valid(value) || value == MOBILE_IEQ;
    }

    static boolean stereoIeq(int value) {
        return value == MOBILE_IEQ || hasIeq(value);
    }

    // The upper flag separates confirmed stereo from a plain 2 / 12 channel hint.
    static int bluetoothHint(int channels, int capabilities, int stereoProfile) {
        return bluetoothHint(channels, capabilities, stereoProfile, 0, 0);
    }

    static int bluetoothHint(int channels, int capabilities, int stereoProfile, int width, int bass) {
        if (channels == 2 && stereoProfile == MOBILE_IEQ && (capabilities & POST_MOBILE) != 0) {
            // The private lease carries both controls, never a vendor profile ID.
            if (!DedicatedEffect.validTx(width, bass)) return 2;
            return POST_MOBILE_BASE | (width << 2) | bass;
        }
        if (channels == 2 && validStereo(stereoProfile) && (capabilities & STEREO_PROFILES) != 0)
            return STEREO_BASE | stereoProfile;
        return bluetoothHint(channels, capabilities);
    }

    /** The adapter answers 0 while it builds the renderer and -1 when none is running. */
    static int stereoPending(int active, boolean repeated) {
        return active != 0 && repeated ? UNAVAILABLE : UNSET;
    }

    static boolean postMobile(int hint) {
        return (hint & ~15) == POST_MOBILE_BASE;
    }

    static boolean sameRenderer(int previous, int next) {
        return previous == next || (postMobile(previous) && postMobile(next));
    }

    static boolean postMobileActive(int hint, int result) {
        return postMobile(hint) && hint != POST_MOBILE_BASE && result == IEQ;
    }

    static boolean isStereoRenderer(int hint) {
        return (hint >= STEREO_BASE && hint <= STEREO_BASE + MOBILE_IEQ) || postMobile(hint);
    }

    static int bluetoothHint(int channels, int capabilities) {
        if ((capabilities & NATIVE_ROUTE) != 0) return rendererLayout(channels, true);
        if ((capabilities & SPEAKER_SWITCHES) != 0) return rendererLayout(channels, false);
        return 0;
    }

    private static boolean supportsLayout(int hint, int capabilities) {
        if (postMobile(hint)) return (capabilities & POST_MOBILE) != 0;
        if (isStereoRenderer(hint)) return (capabilities & STEREO_PROFILES) != 0;
        return bluetoothHint(hint, capabilities) == hint;
    }

    boolean prepareMobile(int nextLayout) {
        // The output lease can outlive the old session and its insert.
        if (isStereoRenderer(layout) && layout != nextLayout) releaseRenderer();
        return !isStereoRenderer(layout) || layout == nextLayout;
    }

    void releaseRenderer() {
        if (layout != 0) send(UNSET, included, 0);
    }

    static int encode(boolean surround, boolean leveler, boolean ieq) {
        return (surround ? SURROUND : 0) | (leveler ? LEVELER : 0) | (ieq ? IEQ : 0);
    }

    static boolean hasSurround(int value) { return valid(value) && (value & SURROUND) != 0; }
    static boolean hasLeveler(int value) { return valid(value) && (value & LEVELER) != 0; }
    static boolean hasIeq(int value) { return valid(value) && (value & IEQ) != 0; }

    static String label(int value) {
        if (!valid(value)) return null;
        if (value == 0) return "standard";
        StringBuilder out = new StringBuilder();
        if ((value & SURROUND) != 0) out.append("surround");
        if ((value & LEVELER) != 0) {
            if (out.length() > 0) out.append('+');
            out.append("leveler");
        }
        if ((value & IEQ) != 0) {
            if (out.length() > 0) out.append('+');
            out.append("ieq");
        }
        return out.toString();
    }

    static String summary(boolean surround, boolean leveler) {
        if (surround && leveler) return "Surround + Level";
        if (surround) return "Surround";
        if (leveler) return "Leveler";
        return "Standard";
    }

    static boolean valid(int value) { return value >= 0 && value < COUNT; }

    static boolean matches(UUID type, UUID uuid, String name, String implementor) {
        return DOLBY.equals(type) && DOLBY.equals(uuid) && "Spatializer".equals(name)
                && "Dolby Laboratories".equals(implementor);
    }

    static boolean available() {
        try {
            for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) {
                if (matches(d.type, d.uuid, d.name, d.implementor)) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    int apply(int value, boolean lfe) {
        return apply(value, lfe, 0);
    }

    int apply(int value, boolean lfe, int channels) {
        if (value != UNSET && !valid(value)) return FAILED;
        int result = send(value, lfe, channels);
        return value == UNSET ? UNSET : result;
    }

    private int send(int value, boolean lfe, int channels) {
        try {
            if (!available()) return sent = UNAVAILABLE;
            IBinder binder = serviceBinder("audio");
            IBinder mixer = serviceBinder("media.audio_flinger");
            if (binder == null || mixer == null) return sent = UNAVAILABLE;
            Class<?> service = Class.forName("android.media.IAudioService");
            Object proxy = Class.forName("android.media.IAudioService$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            int port = (int) service.getMethod("getSpatializerOutput").invoke(proxy);
            if (port <= 0) return sent = UNAVAILABLE;
            int supported = adapterCapabilities();
            if (!supportsLayout(channels, supported)) channels = 0;
            boolean repeated = sameRenderer(layout, channels) && sent >= UNSET;
            boolean changed = output != port || audio != binder || flinger != mixer || sent < UNSET
                    || sentCapabilities != supported;
            if (changed || included != lfe || sent != value || layout != 0 || channels != 0) {
                java.lang.reflect.Method set = service.getMethod("setSpatializerParameter", int.class, byte[].class);
                ByteBuffer data = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder());
                if (value != UNSET && (changed || sent != value))
                    set.invoke(proxy, 0x100, data.putInt(0, value).array());
                if ((supported & SPEAKER_SWITCHES) != 0 && (changed || included != lfe))
                    set.invoke(proxy, INCLUDE_LFE, data.putInt(0, lfe ? 1 : 0).array());
                // Renew only during confirmed playback. The adapter expires stale hints.
                if (channels != 0 || (layout != 0 && supportsLayout(layout, supported)))
                    set.invoke(proxy, BLUETOOTH, data.putInt(0, channels).array());
                layout = channels;
                included = lfe;
                audio = binder;
                flinger = mixer;
                output = port;
                sent = value;
                sentCapabilities = supported;
            }
            if (isStereoRenderer(channels)) {
                // A successful setter does not prove that stereo reached the second renderer.
                byte[] reply = new byte[Integer.BYTES];
                service.getMethod("getSpatializerParameter", int.class, byte[].class)
                        .invoke(proxy, UPMIX_STATUS, reply);
                int active = ByteBuffer.wrap(reply).order(ByteOrder.nativeOrder()).getInt();
                if (active != channels) return stereoPending(active, repeated && !changed);
                return postMobile(active) || active == STEREO_BASE + MOBILE_IEQ ? IEQ : active - STEREO_BASE;
            }
            return sent;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return sent = FAILED;
        }
    }
}
