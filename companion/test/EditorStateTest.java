package local.audio.atmos;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public final class EditorStateTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static SharedPreferences preferences(Map<String, Object> values, Set<String> writes) {
        return (SharedPreferences) Proxy.newProxyInstance(EditorStateTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class, SharedPreferences.Editor.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("edit") || name.equals("apply")) return proxy;
                    if (name.startsWith("get")) return values.getOrDefault(args[0], args[1]);
                    if (name.startsWith("put")) {
                        values.put((String) args[0], args[1]);
                        writes.add((String) args[0]);
                        return proxy;
                    }
                    if (name.equals("remove")) {
                        values.remove(args[0]);
                        return proxy;
                    }
                    throw new AssertionError(name);
                });
    }

    private static CurveSettings curve(int bands, ChannelMix mix, boolean spatial) {
        CurveSettings curve = new CurveSettings(new int[bands], 0, mix.encode());
        if (spatial) curve.dolbySurround = curve.dolbyLeveler = 0;
        else curve.surround = curve.bass = 0;
        return curve;
    }

    private static CurveSettings curve(boolean spatial) {
        return curve(10, new ChannelMix(), spatial);
    }

    private static void headroom() {
        for (int bands : new int[]{5, 10, 31}) {
            ChannelMix mix = new ChannelMix(bands);
            mix.setOverlay(4, 2, 900);
            // No playback state is involved, so a paused 7.1.4 editor shows the playing value.
            check(EditorState.headroom(curve(bands, mix, true)) == -1000, "Channel boost in 7.1.4");
            check(EditorState.headroom(curve(bands, mix, false)) == 0, "Stereo ignores channel edits");
            check(EditorState.headroom(curve(bands, new ChannelMix(bands), true)) == 0, "Flat 7.1.4");
        }
        CurveSettings shared = curve(true);
        shared.levels[3] = 400;
        check(EditorState.headroom(shared) == -500, "Shared boost");
        shared.preamp = -700;
        check(EditorState.headroom(shared) == -700, "Stored preamp");
    }

    private static EditorState state(CurveSettings current, CurveSettings saved) {
        return EditorState.of(current, saved == null ? null : "Mine", saved, false, false);
    }

    private static void presets() {
        for (boolean spatial : new boolean[]{false, true}) {
            EditorState flat = state(curve(spatial), null);
            check(flat.flat && flat.preset == null && !flat.canSave && !flat.canUpdate, "Flat");

            CurveSettings changed = curve(spatial);
            changed.preset = 3;
            changed.levels[0] = 10;
            EditorState custom = state(changed, null);
            check(!custom.flat && custom.canSave && !custom.canUpdate && !custom.canRevert, "Custom");

            EditorState clean = state(curve(spatial), curve(spatial));
            check("Mine".equals(clean.preset) && !clean.flat && !clean.edited && !clean.canUpdate
                    && !clean.canRevert && !clean.canSave, "Unedited preset");
            EditorState edited = state(changed, curve(spatial));
            check(edited.edited && edited.canUpdate && edited.canRevert && !edited.canSave, "Edited preset");

            EditorState locked = EditorState.of(changed, "Mine", curve(spatial), false, true);
            check(!locked.edited && !locked.canUpdate && !locked.canRevert && !locked.flat, "Intelligent EQ");
            EditorState manual = EditorState.of(changed, "Mine", curve(spatial), true, false);
            check(manual.edited && !manual.canUpdate && !manual.canRevert, "Unattached player");
            check(!EditorState.of(changed, null, null, true, false).canSave, "Unattached custom curve");

            // Older presets lack the Dolby values. They can be upgraded but have nothing to revert.
            CurveSettings old = new CurveSettings(new int[10], 0, new ChannelMix().encode());
            EditorState upgrade = state(curve(spatial), old);
            check(!upgrade.edited && upgrade.canUpdate && !upgrade.canRevert, "Older preset");
        }

        ChannelMix muted = new ChannelMix(), trimmed = new ChannelMix(), overlaid = new ChannelMix();
        muted.setMuted(11, true);
        trimmed.setAttenuation(0, -10);
        overlaid.setOverlay(11, 9, 10);
        for (ChannelMix mix : new ChannelMix[]{muted, trimmed, overlaid}) {
            check(state(curve(10, mix, true), curve(true)).edited, "Channel edit");
            check(state(curve(10, mix, true), null).canSave, "Save channel edits");
            check(!state(curve(10, mix, false), null).canSave, "Stereo has no channel edits to save");
            check(EditorState.same(curve(10, mix, true), curve(10, mix, true)), "Same channel mix");
        }
        CurveSettings bass = curve(false);
        bass.bass = 2;
        check(state(bass, null).canSave && state(bass, curve(false)).edited, "Mobile slider");
        CurveSettings leveler = curve(true);
        leveler.dolbyLeveler = 1;
        check(state(leveler, null).canSave && state(leveler, curve(true)).edited, "Dolby toggle");
        check(!EditorState.same(curve(5, new ChannelMix(5), true), curve(true)), "Band count");
    }

    private static void storage() {
        Map<String, Object> values = new HashMap<>();
        Set<String> writes = new TreeSet<>();
        SharedPreferences prefs = preferences(values, writes);
        CurveSettings model = new CurveSettings(prefs);
        model.edit(1, 250);
        check(values.get("hz230").equals(250) && values.get("preset").equals(3), "Edit reaches preferences");
        check(writes.stream().noneMatch(key -> key.startsWith("custom")), "Write the curve once per edit");
        check(new CurveSettings(prefs).levels[1] == 250, "A new process sees the edit");
        model.choose(3);
        check(model.levels[1] == 250, "Keep the current custom curve");
        model.choose(0);
        check(new CurveSettings(prefs).levels[1] == 0, "Flat");
        model.choose(0);
        model.choose(3);
        check(new CurveSettings(prefs).levels[1] == 250, "Restore the curve that Flat replaced");
    }

    private static void library() {
        Map<String, Object> values = new HashMap<>();
        SharedPreferences prefs = preferences(values, new TreeSet<>());
        PresetLibrary first = PresetLibrary.load(prefs);
        check(first.entries.isEmpty() && first.store(prefs, "One", curve(false), false), "Store");
        PresetLibrary a = PresetLibrary.load(prefs), b = PresetLibrary.load(prefs);
        check(a.entries.get("One") == b.entries.get("One"), "Parse an unchanged library once");
        check(a.delete(prefs, "One") && b.entries.containsKey("One"), "Callers own their entries");
        check(!b.delete(prefs, "One"), "Cached parse keeps stale checks");
        check(PresetLibrary.load(prefs).entries.isEmpty(), "Reload after a change");
        SharedPreferences other = preferences(new HashMap<>(), new TreeSet<>());
        check(first.store(prefs, "Two", curve(true), false) == false, "Reject a stale store");
        check(PresetLibrary.load(other).entries.isEmpty(), "Separate banks");
        values.put("atmosEqPresetsV1", "{");
        for (int i = 0; i < 2; i++) {
            try {
                PresetLibrary.load(prefs);
                throw new AssertionError("Corrupt library accepted");
            } catch (RuntimeException expected) { }
        }
    }

    private static void controls() {
        check(GainActions.step(GainActions.INCREASE, 0, -1500, 1500) == 10, "Up 0.1 dB");
        check(GainActions.step(GainActions.DECREASE, 0, -1500, 1500) == -10, "Down 0.1 dB");
        check(GainActions.step(GainActions.INCREASE, 1495, -1500, 1500) == 1500, "Upper limit");
        check(GainActions.step(GainActions.DECREASE, -6000, -6000, 0) == -6000, "Lower limit");
        check(!GainActions.handles(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD),
                "Leave platform actions alone");

        check(ResponseView.fitLabel(33, 33, 60, 100) == 33, "Default text size");
        check(ResponseView.fitLabel(66, 33, 100, 100) == 66, "Large text with room");
        check(ResponseView.fitLabel(66, 33, 100, 80) == 66 * 80 / 100f, "Shrink to the band spacing");
        check(ResponseView.fitLabel(66, 33, 100, 10) == 33, "Never below the previous size");
        check(ResponseView.fitLabel(28, 33, 100, 10) == 28, "Small text setting");
    }

    private static void volume() {
        OutputSettings.Reading reading = new OutputSettings.Reading();
        int[] reads = {0};
        java.util.function.DoubleSupplier source = () -> -++reads[0];
        check(reading.get(0, source) == -1, "First sample");
        for (int now = 40; now < 250; now += 40) check(reading.get(now, source) == -1, "Reuse");
        check(reading.get(250, source) == -2 && reads[0] == 2, "Refresh after 250 ms");
        reading.invalidate();
        check(reading.get(251, source) == -3, "Route change");
        check(reading.get(520, () -> Double.NEGATIVE_INFINITY) == Float.NEGATIVE_INFINITY, "Mute");
    }

    public static void main(String[] args) {
        headroom();
        presets();
        storage();
        library();
        controls();
        volume();
        System.out.println("Editor state tests passed");
    }
}
