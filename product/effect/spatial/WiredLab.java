// Android 17 emulator shell only. Simulate a removable analog headphone jack.
import android.media.AudioDeviceInfo;
import android.os.Build;
import android.os.Process;
import java.lang.reflect.Method;

public final class WiredLab {
    public static void main(String[] args) throws Exception {
        if (Process.myUid() != 2000 || !Build.HARDWARE.startsWith("ranchu")
                || args.length != 1 || !args[0].matches("connect|disconnect|inspect")) {
            throw new IllegalArgumentException("RoomLab shell required");
        }
        Class<?> api = Class.forName("android.media.IAudioService");
        for (Method method : api.getMethods()) {
            if (method.getName().equals("setWiredDeviceConnectionState"))
                System.out.println(method);
        }
        if (args[0].equals("inspect")) return;
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "audio");
        Object audio = Class.forName("android.media.IAudioService$Stub")
                .getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
        Class<?> attr = Class.forName("android.media.AudioDeviceAttributes");
        Object headphones = attr.getConstructor(int.class, int.class, String.class)
                .newInstance(2, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "");
        api.getMethod("setWiredDeviceConnectionState", attr, int.class, String.class)
                .invoke(audio, headphones, args[0].equals("connect") ? 1 : 0, "com.android.shell");
    }
}
