package local.audio.atmos;

import android.app.Activity;
import android.app.Dialog;
import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.*;
import static local.audio.atmos.Studio.*;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.audiofx.AudioEffect;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class Panel extends Activity {
    private static final Set<Panel> panels = new HashSet<>();
    private CurveSettings model;
    private SeekBar slider;
    private Button level, band;
    private TextView gain;
    private int activeBand = -1, lastBand;
    private TextView headroom;
    private int viewportHeight;
    private LinearLayout presets;
    private PresetLibrary savedPresets;
    private Button mode, library;
    private Button profileToggle;
    private PopupWindow profilePopup;
    private RadioGroup profileChoices;
    private Switch includeLfe;
    private Button leaveProfile;
    private TextView profileStatus;
    private Dialog presetDialog;
    private SharedPreferences boundBank;
    private boolean documentSpatial, documentBluetooth;
    private static final int IMPORT = 31, EXPORT = 32;
    private LinearLayout body;
    private TextView status;
    private ImageView outputIcon;
    private String shownOutputIcon = "";
    private ToggleButton power;
    private ResponseView graph;
    private HorizontalScrollView graphScroll;
    private CurveSettings shared;
    private int direct;
    private boolean manual;
    private int selected = -1;
    private SpeakerMap room;
    private StereoRoom stereoRoom;
    private boolean surround;
    private boolean resumed, roomInitialized;
    private Button all, fold;
    private LinearLayout txControls;
    private SeekBar mobileSurround, naturalBass;
    private ImageButton mute, reset;
    private LinearLayout editor;
    private boolean collapsed;
    private FrameLayout plot;
    private PopupWindow picker;
    private FrameLayout roomClip, visualClip;
    private ValueAnimator foldMotion, roomMotion;
    private static final PathInterpolator EASE = new PathInterpolator(.2f, 0, 0, 1);

    static void refresh() {
        for (Panel panel : panels) panel.showStatus();
        SettingsActivity.refresh();
    }

    static void sessionEnded(int id) {
        if (id <= 0) return;
        for (Panel panel : panels) {
            if (panel.direct == id) {
                panel.direct = 0;
                panel.manual = false;
                panel.getIntent().removeExtra(AudioEffect.EXTRA_AUDIO_SESSION);
            }
        }
        Monitor.ended(id);
        refresh();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        OutputSettings.refresh(this);
        if (state != null) {
            activeBand = state.getInt("band", -1);
            lastBand = state.getInt("last", 0);
            selected = state.getInt("channel", -1);
            collapsed = state.getBoolean("collapsed");
            documentSpatial = state.getBoolean("documentSpatial");
            documentBluetooth = state.getBoolean("documentBluetooth");
        }
        String caller = getCallingPackage();
        if (AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL.equals(getIntent().getAction())
                && caller != null && !caller.isEmpty() && !Monitor.PLAYER.equals(caller)) {
            direct = Math.max(0, getIntent().getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0));
        }
        // An external activity can supply any ID. Only auto-attach to verified Apple Music.
        manual = direct > 0 && !Monitor.authorized(caller, direct);
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                viewportHeight = MeasureSpec.getSize(height) - getPaddingTop() - getPaddingBottom();
                super.onMeasure(width, height);
            }
        };
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setBackgroundColor(INK);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        body = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.min(MeasureSpec.getSize(width), dp(480));
                int exact = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.EXACTLY);
                super.onMeasure(exact, height);
                if (graph == null || viewportHeight <= 0) return;
                int available = viewportHeight - (getMeasuredHeight() - plot.getMeasuredHeight());
                int fit = Math.max(dp(100), Math.min(dp(136), available));
                if (plot.getLayoutParams().height != fit) {
                    plot.getLayoutParams().height = fit;
                    editor.forceLayout();
                    super.onMeasure(exact, height);
                }
            }
        };
        // A second finger must not change the destination of an in-progress edit.
        body.setMotionEventSplittingEnabled(false);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(4));
        buildHeader();
        channelSelector();
        if (state != null && state.containsKey("roomBlend")) {
            setRoomBlend(state.getFloat("roomBlend"));
            roomInitialized = true;
            surround = state.getBoolean("surround");
            all.setVisibility(surround ? View.VISIBLE : View.GONE);
            showMap(false);
        }
        editor = column(body);
        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL));
        setContentView(scroll);
        setResult(RESULT_OK);
        panels.add(this);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (roomInitialized) {
            state.putFloat("roomBlend", stereoRoom.getAlpha());
            state.putBoolean("surround", surround);
        }
        state.putInt("channel", selected);
        state.putInt("band", activeBand);
        state.putInt("last", lastBand);
        state.putBoolean("collapsed", collapsed);
        state.putBoolean("documentSpatial", documentSpatial);
        state.putBoolean("documentBluetooth", documentBluetooth);
        super.onSaveInstanceState(state);
    }

    private void buildHeader() {
        LinearLayout header = row(body);
        header.setPadding(dp(18), dp(5), dp(18), dp(7));
        LinearLayout heading = column(header);
        weight(heading);
        LinearLayout title = row(heading);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = label(title, "Atmos EQ", 23, WHITE);
        outputIcon = new ImageView(this);
        outputIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(18), dp(18));
        ilp.leftMargin = dp(10);
        title.addView(outputIcon, ilp);
        brand.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        brand.setLetterSpacing(-.035f);
        status = label(heading, "", 12, MUTED);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, dp(2), 0, dp(4));
        status.setOnClickListener(v -> {
            if (!manual && Monitor.enabled(this) && Monitor.state() == Monitor.DENIED) start();
        });
        ImageButton settings = new ImageButton(this);
        settings.setContentDescription("Settings");
        settings.setTooltipText("Settings");
        settings.setBackgroundResource(drawable("studio_settings"));
        settings.setElevation(dp(3));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(44), dp(44));
        slp.rightMargin = dp(8);
        header.addView(settings, slp);
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        power = new ToggleButton(this);
        power.setContentDescription("Equalizer");
        power.setTextOff("");
        power.setTextOn("");
        power.setText("");
        power.setStateListAnimator(null);
        power.setBackgroundResource(drawable("studio_power"));
        power.setElevation(dp(3));
        header.addView(power, dp(44), dp(44));
        power.setOnClickListener(v -> {
            boolean on = power.isChecked();
            Monitor.global(this).edit().putBoolean("enabled", on).apply();
            manual = false;
            if (Monitor.anyEnabled(this)) start();
            else Monitor.stop(this);
            refresh();
        });
    }

    private void buildSpatialProfile(LinearLayout bar) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setMotionEventSplittingEnabled(false);
        card.setPadding(dp(6), dp(3), dp(6), dp(3));
        profilePopup = new PopupWindow(card, -2, -2, true);
        profilePopup.setBackgroundDrawable(menuSurface());
        profilePopup.setElevation(dp(12));
        profilePopup.setOutsideTouchable(true);
        profilePopup.setOnDismissListener(() -> {
            if (resumed) showStatus();
        });
        profileToggle.setOnClickListener(v -> {
            int width = Math.min(dp(360), bar.getWidth() - dp(24));
            profilePopup.setWidth(width);
            profilePopup.showAsDropDown(bar, (bar.getWidth() - width) / 2, dp(2));
            showStatus();
        });

        LinearLayout heading = row(card);
        heading.setPadding(dp(7), 0, 0, 0);
        heading.setMinimumHeight(dp(48));
        LinearLayout summary = column(heading);
        weight(summary);
        TextView title = label(summary, "Dolby profile", 14, WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setAccessibilityHeading(true);
        profileStatus = label(summary, "", 12, MUTED);
        profileStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        leaveProfile = new Button(this);
        styleProfileButton(leaveProfile, "Clear", 12);
        leaveProfile.setMinimumWidth(dp(56));
        leaveProfile.setTextColor(new ColorStateList(new int[][]{
                {-android.R.attr.state_enabled}, {}
        }, new int[]{0xff928b85, COPPER}));
        leaveProfile.setContentDescription("Clear saved profile and keep the current Dolby setting");
        leaveProfile.setTooltipText("Forget the saved profile and keep the current sound");
        leaveProfile.setOnClickListener(v -> selectSpatialProfile(SpatialProfile.UNSET));
        heading.addView(leaveProfile, -2, -2);

        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setFillViewport(true);
        card.addView(strip, -1, -2);
        profileChoices = new ProfileChoices();
        profileChoices.setOrientation(RadioGroup.HORIZONTAL);
        profileChoices.setMotionEventSplittingEnabled(false);
        GradientDrawable track = new GradientDrawable();
        track.setColor(INK);
        track.setCornerRadius(dp(9));
        profileChoices.setBackground(new InsetDrawable(track, 0, dp(4), 0, dp(4)));
        strip.addView(profileChoices, -2, -2);
        ColorStateList optionColors = new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {-android.R.attr.state_enabled}, {}
        }, new int[]{0xfff2c295, 0xff928b85, WHITE});
        for (int i = 0; i < SpatialProfile.NAMES.length; i++) {
            int choice = SpatialProfile.IDS[i];
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setButtonDrawable((Drawable) null);
            styleProfileButton(option, SpatialProfile.NAMES[i], 13);
            option.setMinWidth(dp(58));
            option.setMinimumWidth(dp(58));
            option.setTextColor(optionColors);
            option.setOnClickListener(v -> selectSpatialProfile(choice));
            profileChoices.addView(option, new RadioGroup.LayoutParams(-2, -2, 1));
        }

        includeLfe = new Switch(this);
        String name = "Include LFE";
        SpannableString text = new SpannableString(name + "\nSpeakers · Music and Voice");
        text.setSpan(new ForegroundColorSpan(MUTED), name.length() + 1, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new RelativeSizeSpan(12f / 14), name.length() + 1, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        includeLfe.setSingleLine(false);
        includeLfe.setText(text);
        includeLfe.setTextColor(WHITE);
        includeLfe.setTextSize(14);
        includeLfe.setMinHeight(dp(48));
        includeLfe.setPadding(dp(7), dp(4), dp(7), dp(4));
        includeLfe.setSwitchPadding(dp(8));
        includeLfe.setThumbTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {}
        }, new int[]{COPPER, MUTED}));
        includeLfe.setTrackTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {}
        }, new int[]{0xff795638, 0xff504b46}));
        includeLfe.setOnCheckedChangeListener((button, checked) -> {
            if (manual || direct != 0 || checked == Monitor.includeLfe(this)) return;
            Monitor.includeLfe(this, checked);
            refresh();
        });
        card.addView(includeLfe, -1, -2);
    }

    // Draw a single selection behind the radio buttons so their hit areas and focus never move.
    private final class ProfileChoices extends RadioGroup {
        private final GradientDrawable pill = new GradientDrawable();
        private final ValueAnimator motion = ValueAnimator.ofFloat(0, 1);
        private int fromLeft, fromRight, fromAlpha;

        ProfileChoices() {
            super(Panel.this);
            pill.setColor(0xff392d25);
            pill.setStroke(dp(1), 0xff825c40);
            pill.setCornerRadius(dp(7));
            pill.setAlpha(0);
            motion.setInterpolator(EASE);
            motion.addUpdateListener(a -> {
                position(a.getAnimatedFraction());
                invalidate();
            });
            setOnCheckedChangeListener((group, id) -> {
                motion.cancel();
                if (!isShown() || !isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) {
                    position(1);
                    invalidate();
                    return;
                }
                fromLeft = pill.getBounds().left;
                fromRight = pill.getBounds().right;
                fromAlpha = pill.getAlpha();
                motion.setDuration(id == View.NO_ID || fromAlpha == 0 ? 150 : 220);
                motion.start();
            });
        }

        private void position(float fraction) {
            View target = findViewById(getCheckedRadioButtonId());
            if (target != null) {
                int left = target.getLeft() + dp(2);
                int right = target.getRight() - dp(2);
                if (fromAlpha != 0) {
                    left = fromLeft + Math.round((left - fromLeft) * fraction);
                    right = fromRight + Math.round((right - fromRight) * fraction);
                }
                pill.setBounds(left, target.getTop() + dp(6), right, target.getBottom() - dp(6));
            }
            int alpha = target == null ? 0 : 255;
            pill.setAlpha(fromAlpha + Math.round((alpha - fromAlpha) * fraction));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (!motion.isStarted()) position(1);
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            pill.draw(canvas);
            super.dispatchDraw(canvas);
        }

        @Override protected void onDetachedFromWindow() {
            motion.cancel();
            position(1);
            super.onDetachedFromWindow();
        }
    }

    private void styleProfileButton(Button button, String text, int size) {
        button.setText(text);
        button.setTextSize(size);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setBackgroundResource(drawable("profile_option"));
        button.setBackgroundTintList(null);
        button.setPadding(dp(8), dp(4), dp(8), dp(4));
        button.setStateListAnimator(null);
    }

    private void selectSpatialProfile(int choice) {
        if (manual || direct != 0) return;
        Monitor.selectProfile(this, choice);
        refresh();
    }

    private void showSpatialProfile(boolean on, int monitorState) {
        boolean editable = !manual && direct == 0;
        int choice = Monitor.profile(this);
        int index = SpatialProfile.indexOf(choice);
        int result = Monitor.sentProfile();
        boolean sent = editable && on && index >= 0 && result == choice;
        if (index < 0) profileChoices.clearCheck();
        else profileChoices.check(profileChoices.getChildAt(index).getId());
        for (int i = 0; i < profileChoices.getChildCount(); i++)
            profileChoices.getChildAt(i).setEnabled(editable);
        leaveProfile.setVisibility(editable && index >= 0 ? View.VISIBLE : View.GONE);
        boolean wireless = OutputSettings.bluetooth();
        leaveProfile.setText("Clear");
        String action = "Clear saved profile and keep the current Dolby setting";
        leaveProfile.setContentDescription(action);
        leaveProfile.setTooltipText(action);
        includeLfe.setVisibility(wireless ? View.GONE : View.VISIBLE);
        includeLfe.setEnabled(editable && !wireless);
        includeLfe.setChecked(Monitor.includeLfe(this));

        String text = "";
        if (editable && (index >= 0 || includeLfe.isChecked())) {
            if (!on) text = "Turn on the equalizer to apply changes";
            else if (monitorState == Monitor.DENIED) text = "Allow access in KernelSU to apply changes";
            else if (result == SpatialProfile.UNAVAILABLE) text = "Dolby audio is unavailable";
            else if (result == SpatialProfile.FAILED) text = "Couldn’t apply the profile";
        }
        if (!text.contentEquals(profileStatus.getText())) profileStatus.setText(text);
        profileStatus.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        if (!editable) profilePopup.dismiss();
        boolean expanded = profilePopup.isShowing();
        String title = index < 0 ? "Dolby profile" : "Dolby · " + SpatialProfile.NAMES[index];
        String caption = title + (expanded ? "  ▴" : "  ▾");
        if (!caption.contentEquals(profileToggle.getText())) profileToggle.setText(caption);
        profileToggle.setEnabled(editable);
        profileToggle.setSelected(expanded);
        profileToggle.setTextColor(sent || expanded ? COPPER : MUTED);
        profileToggle.setContentDescription(title + (text.isEmpty() ? "" : ", " + text)
                + (expanded ? ", collapse" : ", expand"));
    }

    private void buildEditor() {
        editor.animate().cancel();
        editor.setAlpha(1f);
        editor.setTranslationY(0f);
        editor.removeAllViews();
        presets = null;
        savedPresets = null;
        mute = reset = null;
        all.setSelected(selected < 0);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setSize(dp(7), dp(7));
        dot.setColor(selected < 0 ? RED : 0xff62605c);
        all.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        if (selected >= 0) channelControls();
        LinearLayout title = row(editor);
        title.setPadding(dp(18), 0, dp(18), 0);
        library = chip(title, "Presets  ▾", 44);
        library.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        library.setTextSize(13);
        style(library, false);
        library.setOnClickListener(v -> showPresets());
        mode = chip(title, "", 44);
        mode.setTextSize(12);
        mode.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        style(mode, false);
        mode.setOnClickListener(v -> showModes());
        plot = new FrameLayout(this);
        editor.addView(plot, -1, dp(126));
        gainControls();
        bindCurve(false);
    }

    // A mode switch replaces the frequency plot only. The selected speaker and
    // its controls stay mounted while the matching settings bank is rebound.
    private void bindCurve(boolean animate) {
        boundBank = Monitor.prefs(this);
        model = selected < 0 ? snapshot() : new CurveSettings(boundBank, selected);
        shared = selected < 0 ? null : new CurveSettings(boundBank);
        if (lastBand >= model.hz.length) lastBand = 0;
        if (activeBand >= model.hz.length) activeBand = -1;
        room.update(model);
        mode.setText(model.pro ? "Pro  /  31 bands  ▾" : model.advanced ?
                "Advanced  /  10 bands  ▾" : "Basic  /  5 bands  ▾");
        if (selected < 0) rebuildPresets();
        plot.removeAllViews();
        graph = new ResponseView(this, model, shared == null ? null : shared.levels,
                this::edit, this::selectBand);
        int offset = graphScroll == null ? 0 : graphScroll.getScrollX();
        graphScroll = null;
        if (model.pro) {
            graphScroll = new HorizontalScrollView(this);
            graphScroll.setFillViewport(true);
            graph.setMinimumWidth(dp(44 * model.hz.length));
            graphScroll.addView(graph, -2, -1);
            graphScroll.setScrollbarFadingEnabled(false);
            graphScroll.setScrollBarSize(dp(2));
            plot.addView(graphScroll, -1, -1);
            HorizontalScrollView viewport = graphScroll;
            viewport.post(() -> viewport.scrollTo(offset, 0));
        } else {
            plot.addView(graph, -1, -1);
        }
        load();
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            plot.animate().cancel();
            plot.setAlpha(0);
            plot.setTranslationY(dp(8));
            plot.animate().alpha(1).translationY(0).setDuration(220).setInterpolator(EASE).start();
        }
    }

    private void showModes() {
        if (picker != null || manual) return;
        int current = model.pro ? 2 : model.advanced ? 1 : 0;
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(6), dp(6), dp(6), dp(6));
        String[] names = {"Basic", "Advanced", "Pro"};
        String[] counts = {"5 bands", "10 bands", "31 bands"};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            boolean checked = current == i;
            LinearLayout item = row(list);
            item.setMinimumHeight(dp(54));
            item.setPadding(dp(12), dp(6), dp(12), dp(6));
            item.setFocusable(true);
            item.setSelected(checked);
            item.setContentDescription(names[i] + ", " + counts[i]);
            item.setBackgroundResource(drawable("mode_item"));
            TextView mark = label(item, checked ? "✓" : "", 16, COPPER);
            mark.setWidth(dp(24));
            TextView name = label(item, names[i], 15, checked ? WHITE : 0xffd6d2cd);
            weight(name);
            label(item, counts[i], 12, checked ? COPPER : MUTED);
            item.setOnClickListener(v -> {
                picker.dismiss();
                switchMode(index);
            });
        }
        picker = new PopupWindow(list, Math.min(dp(276), body.getWidth()-dp(32)), -2, true);
        picker.setBackgroundDrawable(menuSurface());
        picker.setElevation(dp(12));
        picker.setOutsideTouchable(true);
        picker.setOnDismissListener(() -> picker = null);
        picker.showAsDropDown(mode, 0, 0, Gravity.END);
    }

    private GradientDrawable menuSurface() {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(PANE);
        surface.setCornerRadius(dp(15));
        surface.setStroke(dp(1), 0xff423a34);
        return surface;
    }

    private void switchMode(int index) {
        boolean advanced = index > 0, pro = index == 2;
        if (model.advanced == advanced && model.pro == pro) return;
        Monitor.changeMode(this, advanced, pro);
        refresh();
    }

    private void presetControls() {
        rebuildPresets();
        if (selected < 0) select();
    }

    private void rebuildPresets() {
        if (selected >= 0) return;
        if (presets == null) {
            HorizontalScrollView scroll = new HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setFillViewport(true);
            scroll.setPadding(dp(12), 0, dp(12), 0);
            presets = new LinearLayout(this);
            scroll.addView(presets);
            editor.addView(scroll, -1, dp(44));
        }
        presets.removeAllViews();
        presetChip("Flat").setOnClickListener(v -> choosePreset(0));
        Button add = presetChip("+");
        add.setMinWidth(dp(44));
        add.setTextSize(21);
        add.setContentDescription("Save current settings as a new preset");
        add.setOnClickListener(v -> savePreset(snapshot(), () -> presetDialog.dismiss()));
        try {
            savedPresets = PresetLibrary.load(Monitor.prefs(this));
            savedPresets.entries.forEach((name, curve) -> {
                Button b = presetChip(name);
                b.setTag(name);
                b.setContentDescription(name + ", " + curve.hz.length + " bands");
                b.setOnClickListener(v -> applyPreset(savedPresets, name));
            });
        } catch (IllegalStateException error) {
            savedPresets = null;
            notice("Couldn't read saved presets");
        }
    }

    private Button presetChip(String name) {
        Button b = chip(presets, name, 44);
        style(b, false);
        b.getLayoutParams().width = ViewGroup.LayoutParams.WRAP_CONTENT;
        b.setSingleLine();
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setMinWidth(dp(88));
        b.setMaxWidth(dp(200));
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setEnabled(!manual);
        return b;
    }

    private void choosePreset(int index) {
        PresetLibrary.clearSelection(Monitor.prefs(this), model.hz.length);
        model.choose(index);
        Monitor.update();
        load();
    }

    private void applyPreset(PresetLibrary saved, String name) {
        if (!saved.select(Monitor.prefs(this), name, bluetoothStereo())) {
            notice("Presets changed. Select a preset again.");
            presetControls();
            return;
        }
        CurveSettings curve = saved.entries.get(name);
        Monitor.changeMode(this, curve.advanced, curve.pro);
        activeBand = -1;
        lastBand = 0;
        bindCurve(true);
        refresh();
    }

    private Button action(LinearLayout bar, String title, Runnable click) {
        Button b = chip(bar, title, 48);
        b.setBackgroundResource(drawable("mode_item"));
        b.setTextColor(COPPER);
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private LinearLayout sheet(String title) {
        if (presetDialog != null) presetDialog.dismiss();
        presetDialog = new Dialog(this);
        presetDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout heading = row(card);
        TextView text = label(heading, title, 20, WHITE);
        text.setPadding(dp(6), 0, 0, 0);
        weight(text);
        Button close = action(heading, "×", () -> presetDialog.dismiss());
        close.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        close.setTextSize(23);
        close.setContentDescription("Close");
        presetDialog.setContentView(card);
        Window window = presetDialog.getWindow();
        window.setBackgroundDrawable(menuSurface());
        window.setLayout(Math.min(dp(388), body.getWidth()-dp(28)), -2);
        return card;
    }

    // A paused player has no live insert. Follow the selected media route until it resumes.
    private boolean bluetoothStereo() {
        return OutputSettings.bluetooth();
    }

    private void refreshRoute() {
        if (resumed && OutputSettings.refresh(this)) {
            showStatus();
            Monitor.update();
        }
    }

    private final Runnable routePoll = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            refreshRoute();
            status.postDelayed(this, 1000);
        }
    };

    private final AudioDeviceCallback routes = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { refreshRoute(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { refreshRoute(); }
    };

    private int surroundValue() {
        return bluetoothStereo() ? Monitor.bluetoothWidth(Monitor.global(this)) : Monitor.txValue(this, "txWidth");
    }

    private CurveSettings snapshot() {
        CurveSettings curve = new CurveSettings(Monitor.prefs(this));
        if (!Monitor.spatial(this)) {
            curve.surround = surroundValue();
            curve.bass = Monitor.txValue(this, "txBass");
        }
        return curve;
    }

    private void showPresets() {
        if (manual) return;
        SharedPreferences prefs = Monitor.prefs(this);
        PresetLibrary saved;
        try {
            saved = PresetLibrary.load(prefs);
        } catch (RuntimeException error) {
            notice("Couldn't read saved presets");
            return;
        }
        CurveSettings current = snapshot();
        String target = saved.selected(prefs, current.hz.length);
        boolean edited = target != null && !samePreset(current, saved.entries.get(target));
        LinearLayout card = sheet(Monitor.spatial(this) ? "7.1.4 presets" : "Stereo presets");
        boolean upgrade = target != null && current.surround >= 0 && saved.entries.get(target).surround < 0;
        if (edited || upgrade) {
            Button update = action(row(card), "Update  ·  " + target, () -> {
                LinearLayout confirm = sheet("Update preset?");
                label(confirm, target, 16, WHITE).setPadding(dp(6), dp(8), dp(6), dp(4));
                label(confirm, current.surround >= 0 ? "Save the current EQ, Surround and Bass settings."
                        : "Replace the saved EQ and all channel settings with your edits.", 14, MUTED)
                        .setPadding(dp(6), 0, dp(6), dp(14));
                LinearLayout actions = row(confirm);
                action(actions, "Cancel", this::showPresets);
                action(actions, "Update", () -> {
                    if (samePreset(current, snapshot()) && saved.store(prefs, target, current, true))
                        notice("Updated " + target);
                    else notice("Settings changed. Review the preset and try again.");
                    presetControls();
                    showPresets();
                });
                presetDialog.show();
            });
            update.setSingleLine();
            update.setEllipsize(android.text.TextUtils.TruncateAt.END);
            update.setContentDescription("Update current preset, " + target);
            update.setSelected(true);
        }
        Button save = action(row(card), "+  Save as new  ·  " + current.hz.length + " bands",
                () -> savePreset(current, this::showPresets));
        save.setSelected(!edited && !upgrade);
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int w, int h) {
                int height = Math.min(dp(312), MeasureSpec.getSize(h));
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
            }
        };
        card.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        if (saved.entries.isEmpty()) {
            TextView hint = label(list, current.surround >= 0 ? "Save the EQ, Surround and Bass together."
                    : "Save the shared EQ, channel curves, levels and mutes together.", 14, MUTED);
            hint.setPadding(dp(6), dp(20), dp(6), dp(20));
        }
        saved.entries.forEach((name, curve) -> {
            LinearLayout bar = row(list);
            LinearLayout entry = column(bar);
            weight(entry);
            entry.setPadding(dp(6), dp(10), dp(6), dp(10));
            entry.setBackgroundResource(drawable("mode_item"));
            entry.setOnClickListener(v -> {
                presetDialog.dismiss();
                applyPreset(saved, name);
            });
            boolean active = name.equals(target);
            label(entry, name, 15, active ? COPPER : WHITE);
            String state = !active ? "" : edited ? "  ·  Edited" : "  ·  Current";
            label(entry, curve.hz.length + " bands" + state, 12, MUTED);
            Button remove = action(bar, "Delete", () -> {
                LinearLayout confirm = sheet("Delete preset?");
                label(confirm, name, 16, WHITE).setPadding(dp(6), dp(8), dp(6), dp(14));
                LinearLayout actions = row(confirm);
                action(actions, "Cancel", this::showPresets);
                action(actions, "Delete", () -> {
                    if (!saved.delete(prefs, name)) notice("Presets changed. Review the list before deleting.");
                    presetControls();
                    showPresets();
                });
                presetDialog.show();
            });
            remove.setTextColor(MUTED);
            remove.setContentDescription("Delete " + name);
            remove.setLayoutParams(new LinearLayout.LayoutParams(dp(62), dp(48)));
        });
        LinearLayout footer = row(card);
        action(footer, "Import", () -> document(IMPORT));
        if (!saved.entries.isEmpty()) action(footer, "Export all", () -> document(EXPORT));
        presetDialog.show();
    }

    private static boolean samePreset(CurveSettings a, CurveSettings b) {
        return a.preamp == b.preamp && Arrays.equals(a.levels, b.levels)
                && (b.surround < 0 || (a.surround == b.surround && a.bass == b.bass))
                && a.mix.encode().equals(b.mix.encode());
    }

    private void savePreset(CurveSettings current, Runnable finish) {
        LinearLayout card = sheet("Save preset");
        EditText input = new EditText(this);
        input.setHint("Preset name");
        input.setTextColor(WHITE);
        input.setHintTextColor(MUTED);
        input.setSingleLine();
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(PresetLibrary.NAME_LENGTH)});
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(COPPER));
        card.addView(input, -1, -2);
        LinearLayout bar = row(card);
        action(bar, "Cancel", finish);
        Button save = action(bar, "Save", () -> {
            String name = input.getText().toString().trim();
            try {
                PresetLibrary.checkName(name);
            } catch (IllegalArgumentException invalid) {
                input.setError("Enter a valid preset name");
                return;
            }
            PresetLibrary latest;
            try {
                latest = PresetLibrary.load(Monitor.prefs(this));
            } catch (IllegalStateException error) {
                notice("Couldn't read saved presets");
                return;
            }
            if (latest.entries.containsKey(name)) {
                input.setError("This name is already in use");
                return;
            }
            if (latest.entries.size() >= PresetLibrary.LIMIT) {
                input.setError("Preset library is full");
                return;
            }
            if (!samePreset(current, snapshot())
                    || !latest.store(Monitor.prefs(this), name, current, false))
                notice("Settings changed. Review the preset and try again.");
            presetControls();
            finish.run();
        });
        input.setOnEditorActionListener((v, id, event) -> save.performClick());
        input.requestFocus();
        presetDialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        presetDialog.show();
    }

    private void notice(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void document(int request) {
        Intent intent = new Intent(request == IMPORT ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        documentSpatial = Monitor.spatial(this);
        documentBluetooth = OutputSettings.bluetooth();
        if (request == EXPORT) intent.putExtra(Intent.EXTRA_TITLE,
                documentSpatial ? "Atmos EQ 7.1.4 presets.json" : "Atmos EQ Stereo presets.json");
        try {
            startActivityForResult(intent, request);
            presetDialog.dismiss();
        } catch (ActivityNotFoundException error) {
            notice("No document picker available");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != IMPORT && request != EXPORT) || result != RESULT_OK || data == null
                || data.getData() == null || !"content".equals(data.getScheme())) return;
        boolean spatial = documentSpatial;
        SharedPreferences destination = Monitor.bank(this, spatial, documentBluetooth);
        new Thread(() -> {
            try {
                if (request == EXPORT) {
                    byte[] bytes = PresetLibrary.load(destination).encode().getBytes(StandardCharsets.UTF_8);
                    try (OutputStream out = getContentResolver().openOutputStream(data.getData(), "wt")) {
                        if (out == null) throw new IOException();
                        out.write(bytes);
                    }
                    runOnUiThread(() -> notice("Presets exported"));
                } else {
                    PresetLibrary incoming;
                    try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                        if (in == null) throw new IOException();
                        incoming = PresetLibrary.read(in);
                    }
                    runOnUiThread(() -> {
                        PresetLibrary latest = PresetLibrary.load(destination);
                        try {
                            int added = latest.merge(incoming, spatial);
                            latest.save(destination);
                            if (boundBank == destination) presetControls();
                            int skipped = incoming.entries.size() - added;
                            notice("Imported " + added + (skipped == 0 ? "" : "  ·  Skipped " + skipped + " existing names"));
                        } catch (IllegalArgumentException full) {
                            notice("Too many presets. The limit is " + PresetLibrary.LIMIT);
                        }
                    });
                }
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> notice(request == IMPORT ? "Couldn't import this preset file" : "Export failed"));
            }
        }, "Preset file").start();
    }

    private int drawable(String name) {
        return getResources().getIdentifier(name, "drawable", getPackageName());
    }

    private ImageButton tool(LinearLayout bar, String icon, String description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(drawable(icon));
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setBackgroundResource(drawable("studio_tool"));
        bar.addView(button, dp(44), dp(44));
        return button;
    }

    private void channelControls() {
        LinearLayout bar = row(editor);
        bar.setPadding(dp(18), dp(3), dp(14), dp(3));
        bar.setBackgroundColor(PANE);
        TextView name = label(bar, SpeakerMap.name(selected), 21, WHITE);
        name.setLetterSpacing(-.025f);
        name.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        weight(name);
        mute = tool(bar, "studio_mute", "Mute channel");
        mute.setOnClickListener(v -> {
            model.mix.setMuted(selected, !model.mix.muted(selected));
            saveChannel();
        });
        reset = tool(bar, "studio_reset", "Reset " + SpeakerMap.name(selected));
        reset.setOnClickListener(v -> {
            model.mix.setAttenuation(selected, model.preamp = 0);
            model.mix.setMuted(selected, false);
            for (int i = 0; i < model.hz.length; i++) model.mix.setOverlay(selected, i, model.levels[i] = 0);
            saveChannel();
        });
    }

    private void saveChannel() {
        model.saveMix();
        Monitor.update();
        room.update(model);
        load();
    }

    private void channelSelector() {
        LinearLayout bar = row(body);
        bar.setPadding(dp(18), 0, dp(18), 0);
        bar.setBackgroundColor(PANE);
        fold = chip(bar, "", 44);
        style(fold, false);
        fold.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        fold.setTextSize(11);
        fold.setLetterSpacing(.14f);
        profileToggle = chip(bar, "", 44);
        profileToggle.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
        profileToggle.setPadding(dp(10), 0, dp(10), 0);
        profileToggle.setTextSize(12);
        profileToggle.setBackgroundResource(drawable("mode_item"));
        buildSpatialProfile(bar);
        LinearLayout channel = row(bar);
        weight(channel);
        channel.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        all = chip(channel, "All channels", 44);
        all.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
        all.setTextSize(12);
        all.setTextColor(0xffd6d2cd);
        all.setBackground(null);
        all.setCompoundDrawablePadding(dp(7));
        all.setOnClickListener(v -> chooseChannel(-1));
        room = new SpeakerMap(this, this::chooseChannel);
        // Clip at the original aspect ratio instead of stretching the room during the fold.
        roomClip = new FrameLayout(this);
        visualClip = new FrameLayout(this);
        visualClip.addView(room, -1, -2);
        stereoRoom = new StereoRoom(this);
        visualClip.addView(stereoRoom, -1, -2);
        roomClip.addView(visualClip, -1, -2);
        txControls = new LinearLayout(this);
        txControls.setBackgroundColor(0xf0141210);
        txControls.setPadding(dp(8), dp(5), dp(8), 0);
        roomClip.addView(txControls, new FrameLayout.LayoutParams(-1, dp(66), Gravity.BOTTOM));
        // Crop the ceiling to keep the listener above the faders at the original aspect ratio.
        stereoRoom.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) ->
                alignRooms());
        mobileSurround = txFader("Surround");
        naturalBass = txFader("Bass");
        room.setVisibility(View.GONE);
        all.setVisibility(View.GONE);
        body.addView(roomClip, -1, -2);
        roomClip.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> updateRoomBlend());
        fold.setOnClickListener(v -> {
            collapsed = !collapsed;
            showMap(true);
            updateRoomBlend();
        });
        showMap(false);
    }

    private SeekBar txFader(String title) {
        LinearLayout group = column(txControls);
        weight(group);
        group.setPadding(dp(8), 0, dp(8), 0);
        label(group, title, 12, WHITE).setGravity(Gravity.CENTER);
        SeekBar fader = new SeekBar(this);
        fader.setContentDescription(title);
        fader.setMax(3);
        fader.setSplitTrack(false);
        fader.setThumb(grip(dp(20), dp(28), dp(6), COPPER));
        fader.setProgressDrawable(new Studio.Steps(getResources().getDisplayMetrics().density));
        fader.setPadding(dp(10), 0, dp(10), 0);
        group.addView(fader, -1, dp(44));
        fader.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
            public void onProgressChanged(SeekBar s, int value, boolean user) {
                s.setStateDescription("Position " + (value + 1) + " of 4");
                if (!user || manual || surround || !s.isEnabled()) return;
                model.surround = mobileSurround.getProgress();
                model.bass = naturalBass.getProgress();
                SharedPreferences.Editor edit = Monitor.global(Panel.this).edit();
                if (s == mobileSurround)
                    edit.putInt(bluetoothStereo() ? "txBluetoothWidth" : "txWidth", value);
                else edit.putInt("txBass", value);
                edit.apply();
                select();
                Monitor.update();
                refresh();
            }
        });
        return fader;
    }

    // Both illustrations share the same perspective. Pan them together while
    // fading the stereo layer over the channel map so the listener stays aligned.
    private void alignRooms() {
        float crop = Math.min(0, roomClip.getWidth() * 45f / 420 - dp(66));
        float offset = crop * stereoRoom.getAlpha();
        room.setTranslationY(offset);
        stereoRoom.setTranslationY(offset);
    }

    private void switchRoom(boolean spatial) {
        stopRoomMotion();
        surround = spatial;
        all.setVisibility(spatial ? View.VISIBLE : View.GONE);
        showMap(false);
        if (roomInitialized) updateRoomBlend();
        else {
            setRoomBlend(spatial ? 0f : 1f);
            roomInitialized = true;
        }
    }

    private void updateRoomBlend() {
        if (!roomInitialized) return;
        float target = surround ? 0f : 1f;
        if (collapsed || !ValueAnimator.areAnimatorsEnabled()) {
            stopRoomMotion();
            setRoomBlend(target);
            return;
        }
        // Oppo's media island takes window focus while the panel stays resumed and visible.
        if (!resumed || roomClip.getWindowVisibility() != View.VISIBLE || !roomClip.isShown() || !roomClip.isLaidOut()
                || stereoRoom.getAlpha() == target || (roomMotion != null && roomMotion.isRunning())) return;
        roomMotion = ValueAnimator.ofFloat(stereoRoom.getAlpha(), target);
        roomMotion.setDuration(340);
        roomMotion.setInterpolator(EASE);
        roomMotion.addUpdateListener(a -> setRoomBlend((float) a.getAnimatedValue()));
        roomMotion.start();
    }

    private void stopRoomMotion() {
        if (roomMotion != null) {
            roomMotion.cancel();
            roomMotion = null;
        }
    }

    private void setRoomBlend(float stereo) {
        room.setVisibility(stereo == 1f ? View.GONE : View.VISIBLE);
        stereoRoom.setVisibility(stereo == 0f ? View.GONE : View.VISIBLE);
        txControls.setVisibility(stereoRoom.getVisibility());
        stereoRoom.setAlpha(stereo);
        txControls.setAlpha(stereo);
        txControls.setTranslationY(dp(66) * (1 - stereo));
        alignRooms();
    }

    private void showMap(boolean animate) {
        if (foldMotion != null) foldMotion.cancel();
        int height = Math.round(body.getWidth() * 360f / 420);
        int collapsedHeight = surround ? 0 : dp(66);
        if (animate && height > collapsedHeight && ValueAnimator.areAnimatorsEnabled()) {
            room.getLayoutParams().height = stereoRoom.getLayoutParams().height = visualClip.getLayoutParams().height = height;
            int start = roomClip.getVisibility() == View.GONE ? 0 : roomClip.getHeight();
            int end = collapsed ? collapsedHeight : height;
            int span = Math.max(1, height - collapsedHeight);
            roomClip.setVisibility(View.VISIBLE);
            visualClip.setVisibility(View.VISIBLE);
            roomClip.setAlpha(1f);
            foldMotion = ValueAnimator.ofInt(start, end);
            foldMotion.setDuration(280);
            foldMotion.setInterpolator(EASE);
            foldMotion.addUpdateListener(animation -> {
                int h = (int) animation.getAnimatedValue();
                roomClip.getLayoutParams().height = h;
                visualClip.setAlpha(Math.max(0f, Math.min(1f, (float) (h - collapsedHeight) / span)));
                if (animation.getAnimatedFraction() == 1f) finishFold();
                roomClip.requestLayout();
            });
            foldMotion.start();
        } else finishFold();
        String layout = surround ? "7.1.4" : "STEREO";
        fold.setText(collapsed ? layout + "  ▾" : layout);
        fold.setContentDescription((collapsed ? "Expand" : "Collapse") + (surround ? " 7.1.4 channel map" : " stereo room"));
    }

    private void finishFold() {
        visualClip.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        visualClip.setAlpha(1f);
        roomClip.setVisibility(collapsed && surround ? View.GONE : View.VISIBLE);
        roomClip.setAlpha(1f);
        roomClip.getLayoutParams().height = visualClip.getLayoutParams().height =
                room.getLayoutParams().height = stereoRoom.getLayoutParams().height = -2;
        roomClip.requestLayout();
    }

    private void chooseChannel(int channel) {
        if (manual || !surround) return;
        if (channel == selected) {
            selectBand(-1);
            return;
        }
        boolean changeScope = (selected < 0) != (channel < 0);
        activeBand = -1;
        selected = channel;
        buildEditor();
        showStatus();
        if (changeScope && ValueAnimator.areAnimatorsEnabled()) {
            editor.setAlpha(0f);
            editor.setTranslationY(dp(channel < 0 ? 14 : -14));
            editor.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(EASE).start();
        }
    }

    private Button chip(LinearLayout parent, String title, int height) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(height), 1);
        if (parent.getChildCount() > 0) lp.leftMargin = dp(5);
        parent.addView(b, lp);
        return b;
    }

    private void style(Button b, boolean selected) {
        b.setSelected(selected);
        android.graphics.drawable.GradientDrawable underline = new android.graphics.drawable.GradientDrawable();
        underline.setColor(selected ? RED : Color.TRANSPARENT);
        android.graphics.drawable.LayerDrawable background = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{underline});
        background.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        background.setLayerHeight(0, dp(2));
        b.setBackground(background);
        b.setTextColor(selected ? WHITE : MUTED);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        OutputSettings.refresh(this);
        status.postDelayed(routePoll, 1000);
        getSystemService(AudioManager.class).registerAudioDeviceCallback(routes, null);
        roomClip.post(this::updateRoomBlend);
        if (editor.getChildCount() == 0) buildEditor();
        else if (boundBank == Monitor.prefs(this)) bindCurve(false);
        showStatus();
        updateRoomBlend();
        if (Monitor.anyEnabled(this) && !manual) start();
    }

    @Override protected void onPause() {
        resumed = false;
        status.removeCallbacks(routePoll);
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(routes);
        profilePopup.dismiss();
        stopRoomMotion();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (picker != null) picker.dismiss();
        if (presetDialog != null) presetDialog.dismiss();
        if (foldMotion != null) foldMotion.cancel();
        stopRoomMotion();
        panels.remove(this);
        super.onDestroy();
    }

    private void start() {
        Intent service = new Intent(this, Monitor.class).putExtra("direct", direct);
        if (direct > 0) service.putExtra("caller", getCallingPackage());
        startForegroundService(service);
    }

    private void showStatus() {
        if (model == null) return;
        String icon = OutputSettings.icon();
        if (!icon.equals(shownOutputIcon)) {
            shownOutputIcon = icon;
            outputIcon.setImageResource(drawable(icon));
            String name = OutputSettings.label();
            outputIcon.setContentDescription(name);
            outputIcon.setTooltipText(name);
        }
        boolean spatial = !manual && Monitor.spatial(this);
        if (!roomInitialized || surround != spatial) switchRoom(spatial);
        SharedPreferences prefs = Monitor.prefs(this);
        boolean changed = boundBank != prefs;
        if (changed) {
            if (presetDialog != null) presetDialog.dismiss();
            if (picker != null) picker.dismiss();
            activeBand = -1;
            lastBand = 0;
        }
        // Replacing the old controls cancels in-flight drags before changing banks.
        if (changed || (!spatial && selected >= 0)) {
            selected = activeBand = -1;
            buildEditor();
        }
        boolean advanced = prefs.getBoolean("advanced", false);
        if (model.advanced != advanced || model.pro != (advanced && prefs.getBoolean("pro", false))) {
            activeBand = -1;
            lastBand = 0;
            bindCurve(true);
        }
        graph.setEnabled(!manual);
        all.setEnabled(!manual);
        room.setEnabled(!manual && spatial);
        if (mute != null) {
            mute.setEnabled(!manual);
            reset.setEnabled(!manual);
        }
        mode.setEnabled(!manual);
        library.setEnabled(!manual);
        boolean on = Monitor.enabled(this) && !manual;
        power.setChecked(on);
        slider.setEnabled(!manual);
        gain.setEnabled(!manual);
        if (level != null) level.setEnabled(!manual);
        band.setEnabled(!manual);
        if (presets != null) for (int i = 0; i < presets.getChildCount(); i++)
            presets.getChildAt(i).setEnabled(!manual);
        int id = Monitor.state();
        boolean bluetooth = OutputSettings.bluetooth();
        profileToggle.setVisibility(spatial ? View.VISIBLE : View.GONE);
        if (spatial) showSpatialProfile(on, id);
        else profilePopup.dismiss();
        String text;
        if (manual) text = "Turn on the equalizer for this player";
        else if (!on) text = "Off  ·  Your settings are saved";
        else if (id > 0) text = direct > 0 ? "Player" : "Apple Music";
        else switch (id) {
            case Monitor.DENIED: text = "KernelSU access required · Retry"; break;
            case Monitor.FAILED: text = "EQ unavailable for this output"; break;
            case Monitor.NO_ENGINE: text = "Equalizer unavailable"; break;
            case Monitor.MISSING: text = "Apple Music isn’t installed"; break;
            case Players.UNAVAILABLE: text = "Can’t check playback"; break;
            case Players.MULTIPLE: text = "Pause other Apple Music playback to use EQ"; break;
            case 0: text = DedicatedEffect.available() ? "Ready  ·  Play a song in Apple Music" :
                    "Equalizer unavailable"; break;
            default: text = "Checking Apple Music…";
        }
        boolean stereo = on && id > 0 && Monitor.channels() == 2;
        boolean adjustable = !manual && !spatial && (!stereo || Monitor.txAdjustable());
        mobileSurround.setEnabled(adjustable);
        naturalBass.setEnabled(adjustable);
        mobileSurround.setProgress(surroundValue());
        naturalBass.setProgress(Monitor.txValue(this, "txBass"));
        stereoRoom.setControls(stereo && !adjustable ? 0 : mobileSurround.getProgress(),
                stereo && !adjustable ? 0 : naturalBass.getProgress());
        if (on && id > 0) {
            if (spatial) {
                if ("E-AC-3 JOC".equals(Monitor.codec())) text += "  ·  Dolby Atmos";
            } else if (stereo) {
                if (!adjustable) text += "  ·  EQ only";
                else if (Monitor.txActive()) text += "  ·  Dolby Mobile";
                else if (bluetooth && mobileSurround.getProgress() == 0) text += "  ·  Surround off";
            }
        }
        if (selected < 0) showTrim();
        boolean retry = on && id == Monitor.DENIED;
        status.setClickable(retry);
        status.setFocusable(retry);
        status.setMinHeight(retry ? dp(32) : 0);
        status.setText(text);
        status.setTextColor(retry ? COPPER : MUTED);
    }

    static String frequency(int hz) {
        if (hz < 1000) return Integer.toString(hz);
        return (hz % 1000 == 0 ? Integer.toString(hz / 1000) : Float.toString(hz / 1000f)) + "k";
    }

    private void load() {
        selectBand(activeBand);
        if (selected < 0) select();
        else {
            mute.setSelected(model.mix.muted(selected));
            String action = mute.isSelected() ? "Unmute channel" : "Mute channel";
            mute.setContentDescription(action);
            mute.setTooltipText(action);
        }
        graph.invalidate();
    }

    private void select() {
        String name = savedPresets == null ? null : savedPresets.selected(Monitor.prefs(this), model.hz.length);
        boolean flat = name == null && model.preset == 0;
        boolean edited = name != null && !samePreset(model, savedPresets.entries.get(name));
        for (int i = 0; i < presets.getChildCount(); i++) {
            Button b = (Button) presets.getChildAt(i);
            boolean active = name == null ? flat && i == 0 : name.equals(b.getTag());
            if (b.getTag() != null) {
                String title = (String) b.getTag();
                String display = active && edited ? "• " + title : title;
                if (!display.contentEquals(b.getText())) {
                    b.setText(display);
                    b.setStateDescription(active && edited ? "Edited" : null);
                }
            }
            if (b.isSelected() == active) continue;
            style(b, active);
            if (active) {
                if (b.isLaidOut()) revealPreset(b);
                else b.addOnLayoutChangeListener((v, l, t, r, bottom, ol, ot, or, ob) -> {
                    if (v.isSelected()) v.post(() -> revealPreset(v));
                });
            }
        }
    }

    private void revealPreset(View chip) {
        if (!chip.isSelected() || chip.getParent() != presets || presets == null) return;
        HorizontalScrollView scroll = (HorizontalScrollView) presets.getParent();
        int width = scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight();
        int left = scroll.getScrollX();
        if (chip.getLeft() < left) scroll.scrollTo(chip.getLeft(), 0);
        else if (chip.getRight() > left + width) scroll.scrollTo(chip.getRight() - width, 0);
    }

    private void edit(int i, int mb) {
        model.edit(i, mb);
        Monitor.update();
        if (selected < 0) select();
        if (selected >= 0) room.updateChannel(model, selected);
        if (i != activeBand) selectBand(i);
        else showGain();
        graph.invalidate();
    }

    private void selectBand(int i) {
        if (selected < 0 && i < 0) i = lastBand;
        activeBand = i;
        if (i >= 0) lastBand = i;
        graph.setSelectedBand(i);
        int hz = model.hz[lastBand];
        band.setText(frequency(hz).replace("k", " k") + (hz < 1000 ? " Hz" : "Hz") + " gain");
        if (level != null) style(level, i < 0);
        if (level != null) style(band, i >= 0);
        else {
            band.setBackground(null);
            band.setTextColor(WHITE);
            band.setClickable(false);
            band.setFocusable(false);
        }
        slider.setContentDescription(i < 0 ? level.getText() : band.getText());
        slider.setMin(minimum(i) / 10);
        slider.setMax(i < 0 ? 0 : model.pro && selected >= 0
                ? Math.min(1500, 1500 - shared.levels[i]) / 10 : 150);
        showGain();
    }

    private void showGain() {
        int i = activeBand;
        int value = i < 0 ? model.preamp : model.levels[i];
        if (model.pro && selected >= 0) value = Math.max(minimum(i), Math.min(value, slider.getMax() * 10));
        String text = String.format(Locale.US, "%+.1f dB", value / 100f);
        gain.setText(text);
        slider.setProgress(value / 10);
        slider.setStateDescription(text);
        boolean canReset = !manual && i >= 0 && value != 0;
        gain.setClickable(canReset);
        gain.setTooltipText(canReset ? "Reset this band" : null);
        gain.setContentDescription(canReset ? text + ", reset " + band.getText() : text);
        if (selected < 0) showTrim();
    }

    private void showTrim() {
        int trim = model.trim();
        if (Monitor.channels() == ChannelMix.CHANNELS) {
            ChannelMix.Effective mix = model.mix.effective(model.levels, model.preamp);
            trim = mix.sharedTrim();
        }
        headroom.setText(String.format(Locale.US, "Auto headroom   ·   Shared input %+.1f dB",
                trim / 100f));
    }

    private int minimum(int i) {
        if (selected < 0) return -1500;
        if (i < 0) return model.pro ? -6000 - shared.preamp : -6000;
        return model.pro ? Math.max(-1500, -1500 - shared.levels[i]) : -1500;
    }

    private void gainControls() {
        LinearLayout controls = column(editor);
        controls.setPadding(dp(18), 0, dp(18), 0);
        View rule = new View(this);
        rule.setBackgroundColor(0xff35312e);
        controls.addView(rule, -1, dp(1));
        LinearLayout bar = row(controls);
        level = null;
        if (selected >= 0) {
            level = chip(bar, "Channel level", 44);
            level.setMinWidth(0);
            level.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
            level.setOnClickListener(v -> selectBand(-1));
        }
        band = chip(bar, "", 44);
        band.setOnClickListener(v -> selectBand(lastBand));
        band.setMinWidth(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(44));
        lp.leftMargin = selected < 0 ? 0 : dp(17);
        band.setLayoutParams(lp);
        gain = label(bar, "", 17, 0xffefbd8b);
        gain.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1));
        gain.setOnClickListener(v -> {
            if (!manual && activeBand >= 0 && model.levels[activeBand] != 0) edit(activeBand, 0);
        });
        gain.setMinWidth(dp(88));
        gain.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        slider = new SeekBar(this);
        slider.setSplitTrack(false);
        slider.setThumb(grip(dp(22), dp(32), dp(7)));
        slider.setProgressDrawable(new Studio.Track(getResources().getDisplayMetrics().density));
        slider.setPadding(dp(11), 0, dp(11), 0);
        controls.addView(slider, -1, dp(48));
        if (selected < 0) headroom = label(controls, "", 12, MUTED);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
            public void onProgressChanged(SeekBar s, int progress, boolean user) {
                if (user) edit(activeBand, progress * 10);
            }
        });
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private LinearLayout column(LinearLayout parent) {
        LinearLayout column = new LinearLayout(this);
        column.setMotionEventSplittingEnabled(false);
        column.setOrientation(LinearLayout.VERTICAL);
        parent.addView(column, -1, -2);
        return column;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setMotionEventSplittingEnabled(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, -1, -2);
        return row;
    }

    private void weight(View v) {
        v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    }

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        parent.addView(v);
        return v;
    }

}
