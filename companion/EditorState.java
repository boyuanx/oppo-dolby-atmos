package local.audio.atmos;

import java.util.Arrays;

/** What the editor shows for one shared curve. Built once per edit, without Android views. */
final class EditorState {
    /** Selected preset for this band count, or null when nothing is selected. */
    final String preset;
    final boolean flat, edited;
    final boolean canUpdate, canRevert, canSave;

    private EditorState(String preset, boolean flat, boolean edited,
            boolean canUpdate, boolean canRevert, boolean canSave) {
        this.preset = preset;
        this.flat = flat;
        this.edited = edited;
        this.canUpdate = canUpdate;
        this.canRevert = canRevert;
        this.canSave = canSave;
    }

    static EditorState of(CurveSettings current, String name, CurveSettings saved,
            boolean manual, boolean intelligent) {
        boolean editable = !manual && !intelligent;
        boolean selected = name != null && saved != null;
        boolean differs = selected && !same(current, saved);
        // Older presets lack the Dolby values. Offer Update even before an edit.
        boolean upgrade = selected && ((current.surround >= 0 && saved.surround < 0)
                || (current.dolbySurround >= 0 && saved.dolbySurround < 0));
        return new EditorState(selected ? name : null,
                !intelligent && !selected && current.preset == 0,
                !intelligent && differs,
                editable && (differs || upgrade),
                editable && differs,
                editable && !selected && customized(current));
    }

    // Stereo snapshots always carry the Mobile sliders and 7.1.4 snapshots never do.
    static boolean spatial(CurveSettings shared) {
        return shared.surround < 0;
    }

    /** The engine reserves headroom for the loudest channel of a 7.1.4 mix, playing or not. */
    static int headroom(CurveSettings shared) {
        return spatial(shared) ? shared.mix.effective(shared.levels, shared.preamp).sharedTrim()
                : shared.trim();
    }

    // Values the saved preset omits don't count as edits.
    static boolean same(CurveSettings current, CurveSettings saved) {
        return current.preamp == saved.preamp && Arrays.equals(current.levels, saved.levels)
                && (saved.surround < 0
                    || (current.surround == saved.surround && current.bass == saved.bass))
                && (saved.dolbySurround < 0 || (current.dolbySurround == saved.dolbySurround
                    && current.dolbyLeveler == saved.dolbyLeveler))
                && sameMix(current.mix, saved.mix, current.hz.length);
    }

    private static boolean sameMix(ChannelMix a, ChannelMix b, int bands) {
        for (int ch = 0; ch < ChannelMix.CHANNELS; ch++) {
            if (a.attenuation(ch) != b.attenuation(ch) || a.muted(ch) != b.muted(ch)) return false;
            for (int i = 0; i < bands; i++) if (a.overlay(ch, i) != b.overlay(ch, i)) return false;
        }
        return true;
    }

    private static boolean customized(CurveSettings curve) {
        if (curve.preamp != 0) return true;
        for (int mb : curve.levels) if (mb != 0) return true;
        if (!spatial(curve)) return curve.surround > 0 || curve.bass > 0;
        return curve.dolbySurround == 1 || curve.dolbyLeveler == 1
                || !sameMix(curve.mix, new ChannelMix(curve.hz.length), curve.hz.length);
    }
}
