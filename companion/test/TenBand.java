package local.audio.atmos;

import android.media.audiofx.AudioEffect;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.DynamicsProcessing.Config;
import android.media.audiofx.DynamicsProcessing.Eq;
import android.media.audiofx.DynamicsProcessing.EqBand;
import android.util.Log;

final class TenBand implements AutoCloseable {
    private static final String TAG = "AtmosEQ";
    // EqBand takes upper edges. Use geometric midpoints between octave centers,
    // extending the 16 kHz band to the top of the audible range.
    private static final int[] EDGES = {44, 89, 177, 354, 707, 1414, 2828, 5657, 11314, 20000};
    private final int channels;
    private DynamicsProcessing effect;
    private static final String MIXER = "Atmos EQ Mixer v1";
    private static final String UUID = "e0e6539b-1781-7261-676f-6d7573696340";
    private final int[] inputMb;
    private final int[][] previous;

    static boolean mixerAvailable() {
        try {
            for (AudioEffect.Descriptor d : AudioEffect.queryEffects()) {
                if (UUID.equals(d.uuid.toString()) && MIXER.equals(d.name)) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    TenBand(int session, int count, CurveSettings curve) {
        if (session <= 0) throw new IllegalArgumentException("Expected a playback session");
        if ((count != 2 && count != ChannelMix.CHANNELS) || !mixerAvailable())
            throw new IllegalArgumentException("Unverified multichannel volume handling");
        // Android replicates the template channel across the actual effect channels.
        Config config = new Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                1, true, EDGES.length, false, 0, false, 0, false).setPreferredFrameDuration(80f).build();
        try {
            effect = new DynamicsProcessing(0, session, config);
            channels = effect.getChannelCount();
            if (channels != count) throw new IllegalStateException("Channel count changed");
            if (!MIXER.equals(effect.getDescriptor().name)
                    || !UUID.equals(effect.getDescriptor().uuid.toString()))
                throw new IllegalStateException("Unexpected volume controller");
            inputMb = new int[channels];
            previous = new int[channels][];
            apply(curve);
            if (effect.setEnabled(true) != AudioEffect.SUCCESS || !healthy())
                throw new IllegalStateException("Could not enable EQ");
            Log.i(TAG, "Ten-band EQ attached channels=" + channels);
        } catch (RuntimeException e) {
            close();
            Log.w(TAG, "EQ attach failed: " + e.getClass().getSimpleName());
            throw e;
        }
    }

    int channels() { return channels; }

    boolean healthy() {
        try {
            return effect != null && effect.hasControl() && effect.getEnabled()
                    && effect.getChannelCount() == channels;
        } catch (RuntimeException e) {
            close();
            return false;
        }
    }

    void apply(CurveSettings curve) {
        try {
            if (effect == null || !effect.hasControl() || effect.getChannelCount() != channels)
                throw new IllegalStateException("No EQ control");
            int[][] levels = new int[channels][];
            int[] gain = new int[channels];
            ChannelMix.Effective mix = channels == ChannelMix.CHANNELS
                    ? curve.mix.effective(curve.levels, curve.preamp) : null;
            for (int ch = 0; ch < channels; ch++) {
                levels[ch] = mix == null ? curve.levels : mix.levels(ch);
                gain[ch] = mix == null ? curve.trim() : mix.muted(ch) ? -18000 : mix.trim(ch);
                if (gain[ch] < inputMb[ch] || previous[ch] == null)
                    effect.setInputGainbyChannel(ch, gain[ch] / 100f);
            }
            for (int ch = 0; ch < channels; ch++) {
                if (java.util.Arrays.equals(previous[ch], levels[ch])) continue;
                Eq eq = new Eq(true, true, EDGES.length);
                for (int i = 0; i < EDGES.length; i++)
                    eq.setBand(i, new EqBand(true, EDGES[i], levels[ch][i] / 100f));
                effect.setPreEqByChannelIndex(ch, eq);
            }
            for (int ch = 0; ch < channels; ch++) {
                if (gain[ch] > inputMb[ch]) effect.setInputGainbyChannel(ch, gain[ch] / 100f);
            }
            verify(levels, gain);
            for (int ch = 0; ch < channels; ch++) {
                previous[ch] = levels[ch].clone();
                inputMb[ch] = gain[ch];
            }
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    private void verify(int[][] levelsMb, int[] gain) {
        Config actual = effect.getConfig();
        if (effect.getChannelCount() != channels || !actual.isPreEqInUse()
                || actual.getPreferredFrameDuration() != 80f
                || actual.getPreEqBandCount() != EDGES.length || actual.isMbcInUse()
                || actual.isPostEqInUse() || actual.isLimiterInUse())
            throw mismatch("Unexpected EQ configuration");
        for (int ch = 0; ch < channels; ch++) {
            Eq eq = actual.getPreEqByChannelIndex(ch);
            if (!eq.isInUse() || !eq.isEnabled() || eq.getBandCount() != EDGES.length
                    || actual.getInputGainByChannelIndex(ch) != gain[ch] / 100f)
                throw mismatch("Unexpected EQ channel " + ch);
            for (int i = 0; i < EDGES.length; i++) {
                EqBand band = eq.getBand(i);
                if (!band.isEnabled() || band.getCutoffFrequency() != EDGES[i]
                        || band.getGain() != levelsMb[ch][i] / 100f)
                    throw mismatch("Unexpected EQ channel " + ch + " band " + i);
            }
        }
    }

    private static IllegalStateException mismatch(String detail) {
        Log.w(TAG, "Readback mismatch: " + detail);
        return new IllegalStateException(detail);
    }

    @Override public void close() {
        if (effect != null) {
            try {
                if (effect.hasControl()) effect.setEnabled(false);
            } catch (RuntimeException ignored) {
                // A route change may have destroyed this effect.
            } finally {
                effect.release();
            }
            effect = null;
        }
    }
}
