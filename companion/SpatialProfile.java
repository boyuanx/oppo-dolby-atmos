package local.audio.atmos;

import android.media.audiofx.AudioEffect;
import android.os.IBinder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;

/** System-wide, not a session effect. Only the matching Dolby implementation accepts this key. */
final class SpatialProfile {
    static final int UNSET = -1, UNAVAILABLE = -2, FAILED = -3;
    static final String[] NAMES = {"Dynamic", "Movie", "Music", "Voice"};
    private static final UUID DOLBY = UUID.fromString("ccd4cf09-a79d-46c2-9aae-06a1698d6c8f");
    private static final int INCLUDE_LFE = 0x53544c46;
    private boolean included;
    private int sent = UNSET, output;
    private IBinder audio, flinger;

    static boolean valid(int value) { return value >= 0 && value < NAMES.length; }

    static boolean matches(UUID type, UUID uuid, String name, String implementor) {
        return DOLBY.equals(type) && DOLBY.equals(uuid) && "Spatializer".equals(name)
                && "Dolby Laboratories".equals(implementor);
    }

    static boolean available() {
        for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) {
            if (matches(d.type, d.uuid, d.name, d.implementor)) return true;
        }
        return false;
    }

    int apply(int value, boolean lfe) {
        if (value != UNSET && !valid(value)) return FAILED;
        int result = send(value, lfe);
        return value == UNSET ? UNSET : result;
    }

    private int send(int value, boolean lfe) {
        try {
            if (!available()) return sent = UNAVAILABLE;
            java.lang.reflect.Method lookup = Class.forName("android.os.ServiceManager")
                    .getMethod("checkService", String.class);
            IBinder binder = (IBinder) lookup.invoke(null, "audio");
            IBinder mixer = (IBinder) lookup.invoke(null, "media.audio_flinger");
            if (binder == null || mixer == null) return sent = UNAVAILABLE;
            Class<?> service = Class.forName("android.media.IAudioService");
            Object proxy = Class.forName("android.media.IAudioService$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            int port = (int) service.getMethod("getSpatializerOutput").invoke(proxy);
            if (port <= 0) return sent = UNAVAILABLE;
            boolean changed = output != port || audio != binder || flinger != mixer || sent < UNSET;
            if (changed || included != lfe || sent != value) {
                java.lang.reflect.Method set = service.getMethod("setSpatializerParameter", int.class, byte[].class);
                ByteBuffer data = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder());
                if (value != UNSET && (changed || sent != value))
                    set.invoke(proxy, 0x100, data.putInt(0, value).array());
                if (changed || included != lfe)
                    set.invoke(proxy, INCLUDE_LFE, data.putInt(0, lfe ? 1 : 0).array());
                included = lfe;
                audio = binder;
                flinger = mixer;
                output = port;
                sent = value;
            }
            return sent;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return sent = FAILED;
        }
    }
}
