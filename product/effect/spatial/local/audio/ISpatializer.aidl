package local.audio;

import android.hardware.audio.effect.IEffect;

// One worker per client. PCM uses the V3 status, input and output FMQs.
interface ISpatializer {
    String getName();
    IEffect.OpenEffectReturn open(int sampleRate, int channels);
    void setEnabled(boolean enabled);
    void setProfile(int profile);
    void start();
    void stop();
    void close();
}
