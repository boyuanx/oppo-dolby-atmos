package local.audio.atmosdrm;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaDrm;
import android.media.UnsupportedSchemeException;
import android.os.Build;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

public final class DrmCapabilities {
    private static final String[] CONTAINER_MIMES = {"audio/mp4", "video/mp4", "video/webm"};
    private static final String[] CODEC_MIMES = {
        "audio/eac3-joc", "audio/eac3", "audio/mp4a-latm", "video/avc"
    };
    private static final Level[] LEVELS = {
        new Level("SW_SECURE_CRYPTO", MediaDrm.SECURITY_LEVEL_SW_SECURE_CRYPTO),
        new Level("SW_SECURE_DECODE", MediaDrm.SECURITY_LEVEL_SW_SECURE_DECODE),
        new Level("HW_SECURE_CRYPTO", MediaDrm.SECURITY_LEVEL_HW_SECURE_CRYPTO),
        new Level("HW_SECURE_DECODE", MediaDrm.SECURITY_LEVEL_HW_SECURE_DECODE),
        new Level("HW_SECURE_ALL", MediaDrm.SECURITY_LEVEL_HW_SECURE_ALL)
    };
    private final Consumer<String> output;

    private static final class Level {
        final String name;
        final int value;

        Level(String name, int value) {
            this.name = name;
            this.value = value;
        }
    }

    public DrmCapabilities(Consumer<String> output) {
        this.output = output;
    }

    public boolean run() {
        emit("probe", "api", Build.VERSION.SDK_INT);
        if (Build.VERSION.SDK_INT < 31) {
            emit("probe_error", "error", "requires_api_31");
            return false;
        }
        probeScheme("Widevine", UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"));
        probeScheme("ClearKey", UUID.fromString("e2719d58-a985-b3c9-781a-b030af78d30e"));
        probeDecoders();
        return true;
    }

    private void probeScheme(String scheme, UUID uuid) {
        boolean supported = query("scheme", scheme, null, null,
                () -> MediaDrm.isCryptoSchemeSupported(uuid));
        MediaDrm drm = null;
        if (supported) {
            try {
                drm = new MediaDrm(uuid);
            } catch (UnsupportedSchemeException | RuntimeException e) {
                emit("drm_open_error", "scheme", scheme, "error", e.getClass().getSimpleName());
            }
        }
        try (MediaDrm plugin = drm) {
            for (String mime : CONTAINER_MIMES) {
                probeMime(scheme, uuid, plugin, mime);
            }
            for (String mime : CODEC_MIMES) {
                probeMime(scheme, uuid, plugin, mime);
            }
        }
    }

    private void probeMime(String scheme, UUID uuid, MediaDrm drm, String mime) {
        query("scheme_mime", scheme, mime, "unspecified",
                () -> MediaDrm.isCryptoSchemeSupported(uuid, mime));
        if (drm != null) {
            query("requires_secure_decoder", scheme, mime, "default",
                    () -> drm.requiresSecureDecoder(mime));
        }
        for (Level level : LEVELS) {
            boolean supported = query("scheme_mime", scheme, mime, level.name,
                    () -> MediaDrm.isCryptoSchemeSupported(uuid, mime, level.value));
            if (supported && drm != null) {
                query("requires_secure_decoder", scheme, mime, level.name,
                        () -> drm.requiresSecureDecoder(mime, level.value));
            }
        }
    }

    private void probeDecoders() {
        MediaCodecInfo[] codecs;
        try {
            codecs = new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos();
        } catch (RuntimeException e) {
            emit("codec_list_error", "error", e.getClass().getSimpleName());
            return;
        }
        for (String mime : CODEC_MIMES) {
            int decoders = 0;
            for (MediaCodecInfo codec : codecs) {
                if (codec.isEncoder()) {
                    continue;
                }
                for (String type : codec.getSupportedTypes()) {
                    if (!mime.equalsIgnoreCase(type)) {
                        continue;
                    }
                    decoders++;
                    probeDecoder(codec, type, mime);
                }
            }
            emit("decoder_count", "mime", mime, "value", decoders);
        }
    }

    private void probeDecoder(MediaCodecInfo codec, String type, String mime) {
        String feature = MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback;
        try {
            MediaCodecInfo.CodecCapabilities capabilities = codec.getCapabilitiesForType(type);
            emit("decoder", "mime", mime, "name", codec.getName(),
                    "secure_playback_supported", capabilities.isFeatureSupported(feature),
                    "secure_playback_required", capabilities.isFeatureRequired(feature));
        } catch (RuntimeException e) {
            emit("decoder", "mime", mime, "name", codec.getName(),
                    "error", e.getClass().getSimpleName());
        }
    }

    private boolean query(String kind, String scheme, String mime, String level,
            BooleanSupplier call) {
        try {
            boolean value = call.getAsBoolean();
            emit(kind, "scheme", scheme, "mime", mime, "level", level, "value", value);
            return value;
        } catch (RuntimeException e) {
            emit(kind, "scheme", scheme, "mime", mime, "level", level,
                    "error", e.getClass().getSimpleName());
            return false;
        }
    }

    private void emit(String kind, Object... fields) {
        JSONObject row = new JSONObject();
        try {
            row.put("kind", kind);
            for (int i = 0; i < fields.length; i += 2) {
                row.put((String) fields[i], fields[i + 1]);
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        output.accept(row.toString());
    }
}
