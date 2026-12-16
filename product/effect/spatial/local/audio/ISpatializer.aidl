package local.audio;

import android.hardware.audio.effect.IEffect;

// One worker per client. PCM uses the V3 status, input and output FMQs.
interface ISpatializer {
    // Explicit vendor rejection. Missing services and timeouts remain retryable.
    const int INCOMPATIBLE_PLATFORM = 1001;
    String getName();
    IEffect.OpenEffectReturn open(int sampleRate, int channels);
    void setEnabled(boolean enabled);
    void setProfile(int profile);
    void start();
    void stop();
    void close();
    // Registered workers tie their queues to the lifetime of the audio HAL.
    IEffect.OpenEffectReturn openOwned(int sampleRate, int channels, IBinder owner);
}
