package local.audio.atmos;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import java.util.List;

/** Main-thread snapshot of the selected media output, including while paused. */
final class OutputSettings {
    private static boolean initialized, wireless;
    private static String label = "Speaker";

    static boolean refresh(Context context) {
        if (!initialized) {
            for (boolean spatial : new boolean[]{false, true})
                migrate(file(context, false, spatial), file(context, true, spatial), spatial);
            initialized = true;
        }
        List<AudioDeviceInfo> devices = context.getSystemService(AudioManager.class)
                .getAudioDevicesForAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA).build());
        // A route can briefly disappear during a handoff. Keep the previous editor.
        if (devices.isEmpty()) return false;
        int type = devices.size() == 1 ? devices.get(0).getType() : -1;
        String next;
        switch (type) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
                next = "Bluetooth"; break;
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE:
                next = "Speaker"; break;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                next = "Wired"; break;
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
                next = "USB"; break;
            default: next = "Other output";
        }
        boolean changed = !next.equals(label);
        label = next;
        wireless = headphoneFor(next);
        return changed;
    }

    static boolean bluetooth() { return wireless; }
    static boolean headphoneFor(String name) {
        return "Bluetooth".equals(name) || "USB".equals(name) || "Wired".equals(name);
    }
    static String label() { return label; }
    static String icon() { return iconFor(label); }

    static String iconFor(String name) {
        if ("Bluetooth".equals(name)) return "output_bluetooth";
        if ("Speaker".equals(name)) return "output_speaker";
        if ("Wired".equals(name)) return "output_wired";
        if ("USB".equals(name)) return "output_usb";
        return "output_other";
    }

    static SharedPreferences file(Context context, boolean bluetooth, boolean spatial) {
        String name = spatial ? "equalizer714" : "equalizer";
        return context.getSharedPreferences(bluetooth ? name + "_bluetooth" : name, Context.MODE_PRIVATE);
    }

    // Snapshot both legacy banks once, before the first edit on either output.
    static void migrate(SharedPreferences source, SharedPreferences target, boolean spatial) {
        if (target.getBoolean("outputInitialized", false)) return;
        SharedPreferences.Editor out = target.edit();
        source.getAll().forEach((key, value) -> {
            if (value instanceof String) out.putString(key, (String) value);
            else if (value instanceof Boolean) out.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) out.putInt(key, (Integer) value);
            else if (value instanceof Long) out.putLong(key, (Long) value);
            else if (value instanceof Float) out.putFloat(key, (Float) value);
        });
        if (!spatial) {
            // Start headphones cleanly on Pure 7.1.4 with all extra Dolby processing off.
            out.remove("spatialProfile")
                    .putBoolean("spatialToggles", true)
                    .putBoolean("spatialSurround", false)
                    .putBoolean("spatialLeveler", false)
                    .putBoolean("spatialIeq", false)
                    .putBoolean("includeLfe", false);
        }
        out.putBoolean("outputInitialized", true).apply();
    }
}
