import android.media.MediaCodecInfo;
import android.media.MediaCodecList;

// Include aliases and non-regular decoders without imposing a channel count or rate.
public final class AudioInventory {
    public static void main(String[] args) {
        MediaCodecInfo[] codecs = new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos();
        boolean aac = false;
        for (MediaCodecInfo codec : codecs) {
            if (codec.isEncoder()) continue;
            for (String mime : codec.getSupportedTypes()) {
                if (!mime.startsWith("audio/")) continue;
                System.out.println(codec.getName() + " " + mime + " canonical=" + codec.getCanonicalName());
                aac |= mime.equals("audio/mp4a-latm");
            }
        }
        if (!aac) throw new IllegalStateException("Missing AAC control");
    }
}
