import android.media.audiofx.AudioEffect;

public class Inventory {
    public static void main(String[] args) {
        AudioEffect.Descriptor[] effects = AudioEffect.queryEffects();
        for (AudioEffect.Descriptor d : effects)
            System.out.println(d.uuid + " " + d.name);
    }
}
