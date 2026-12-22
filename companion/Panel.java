package local.audio.atmos;

import android.app.Activity;
import android.app.Dialog;
import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;
import android.content.*;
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
    private LinearLayout gainPanel;
    private SeekBar slider;
    private Button level, band;
    private TextView gain;
    private int activeBand = -1, lastBand;
    private TextView headroom;
    private int viewportHeight;
    private LinearLayout presets;
    private LinearLayout presetBar, inlineBar;
    private boolean presetsIncludeIeq;
    private PresetLibrary savedPresets;
    private Button mode, library;
    private Button updatePreset, revertPreset, saveNewPreset;
    private Button profileToggle;
    private PopupWindow profilePopup;
    private Switch surroundBoost, volumeLeveler, includeLfe;
    private boolean updatingSwitches;
    private TextView profileStatus;
    private static final Object PRESET_FLAT = new Object(), PRESET_INTELLIGENT = new Object();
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
    private int manualGraphScrollX;
    private final Rect graphVisible = new Rect();
    private CurveSettings shared;
    private int direct;
    private boolean manual;
    private int selected = -1;
    private SpeakerMap room;
    private StereoRoom stereoRoom;
    private boolean surround;
    private boolean resumed, roomInitialized, pollRoom, pollLiveEq;
    private int pollGeneration, pollSession, pollDeviceType, pollProfile = SpatialProfile.UNSET;
    private String pollDeviceAddress = "";
    private int lastMeterBlocks = -1;
    private long lastMeterChangeMs;
    private static final int METER_IDLE_MS = 500;
    private Button all, fold;
    private LinearLayout txControls, channel, stereoModes;
    private TextView profileTitle;
    private View stereoDivider;
    private static final String[] ENGINES = {"Off", "Dolby Mobile", "Dolby Atmos"};
    private boolean mobile = true;
    private SeekBar mobileSurround, naturalBass;
    private ImageButton mute, reset;
    private LinearLayout editor;
    private boolean collapsed;
    private FrameLayout plot;
    private PopupWindow picker;
    private FrameLayout roomClip, visualClip;
    private ValueAnimator foldMotion, roomMotion, sliderMotion, lockMotion;
    private float lockBlend;
    private boolean lockedVisual, lockedVisualInitialized;
    private static final PathInterpolator EASE = Studio.ease();

    private void stopLockMotion() {
        if (lockMotion != null) {
            lockMotion.cancel();
            lockMotion = null;
        }
    }

    private void applyLockBlend(float blend) {
        float dim = 1f - 0.62f * blend;
        if (graph != null) graph.setAlpha(graph.isLiveMode() ? graph.liveAlpha() : 1f - 0.68f * blend);
        if (all != null) all.setAlpha(dim);
        if (room != null) room.setAlpha(manual ? dim : 1f);
        if (mute != null) mute.setAlpha(dim);
        if (reset != null) reset.setAlpha(dim);
        if (mode != null) mode.setAlpha(dim);
        if (slider != null) slider.setAlpha(dim);
        if (gain != null) gain.setAlpha(dim);
        if (level != null) level.setAlpha(dim);
        if (band != null) band.setAlpha(dim);
    }

    private void stopSliderMotion() {
        if (sliderMotion != null) {
            sliderMotion.cancel();
            sliderMotion = null;
        }
    }

    private void animateSliderFrom(int from, int to, int duration) {
        stopSliderMotion();
        int clamped = Math.max(slider.getMin(), Math.min(slider.getMax(), from));
        if (clamped != to && Studio.motionEnabled(this)) {
            slider.setProgress(clamped);
            sliderMotion = ValueAnimator.ofInt(clamped, to);
            sliderMotion.setDuration(duration);
            sliderMotion.setInterpolator(EASE);
            sliderMotion.addUpdateListener(a -> slider.setProgress((int) a.getAnimatedValue()));
            sliderMotion.start();
        } else {
            slider.setProgress(to);
        }
    }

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
        applyLaunchIntent(getIntent());
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                viewportHeight = MeasureSpec.getSize(height) - getPaddingTop() - getPaddingBottom();
                super.onMeasure(width, height);
            }

            @Override protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(visibility);
                syncMeterPolling();
            }
        };
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> syncMeterPolling());
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(this::syncMeterPolling);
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
                int fit = Math.max(dp(100), graph.isLiveMode() ? available : Math.min(dp(136), available));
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

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyLaunchIntent(intent);
        if (!manual && Monitor.enabled(this)) start();
        refresh();
    }

    private void applyLaunchIntent(Intent intent) {
        direct = 0;
        String caller = getCallingPackage();
        if (intent != null && AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL.equals(intent.getAction())
                && caller != null && !caller.isEmpty() && !Monitor.PLAYER.equals(caller)) {
            direct = Math.max(0, intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0));
        }
        // An external activity can supply any ID. Only auto-attach to verified Apple Music.
        manual = direct > 0 && !Monitor.authorized(caller, direct);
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
        TextView brand = label(title, "Studio", TYPE_SCREEN, WHITE);
        outputIcon = new ImageView(this);
        outputIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(18), dp(18));
        ilp.leftMargin = dp(10);
        title.addView(outputIcon, ilp);
        brand.setTypeface(medium());
        brand.setLetterSpacing(-.035f);
        status = label(heading, "", TYPE_CAPTION, MUTED);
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

    private void buildSpatialProfile() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setMotionEventSplittingEnabled(false);
        card.setPadding(dp(14), dp(12), dp(14), dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(card);
        profilePopup = new PopupWindow(scroll, -2, -2, true);
        profilePopup.setBackgroundDrawable(menuSurface());
        profilePopup.setElevation(dp(12));
        profilePopup.setOutsideTouchable(true);
        profilePopup.setOnDismissListener(() -> {
            if (resumed) showStatus();
        });
        profileToggle.setOnClickListener(v -> {
            scroll.scrollTo(0, 0);
            LinearLayout bar = (LinearLayout) v.getParent();
            int width = Math.min(dp(360), bar.getWidth() - dp(24));
            profilePopup.setWidth(width);
            profilePopup.showAsDropDown(bar, (bar.getWidth() - width) / 2, dp(2));
            showStatus();
        });

        LinearLayout heading = row(card);
        heading.setPadding(dp(6), dp(2), dp(6), dp(8));
        LinearLayout summary = column(heading);
        weight(summary);
        profileTitle = label(summary, "Dolby processing", TYPE_POPUP_TITLE, WHITE);
        profileTitle.setTypeface(medium());
        profileTitle.setLetterSpacing(-.01f);
        profileTitle.setAccessibilityHeading(true);
        profileStatus = label(summary, "", TYPE_CAPTION, MUTED);
        profileStatus.setPadding(0, dp(2), 0, 0);
        profileStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        View rule = new View(this);
        rule.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(1));
        rlp.leftMargin = dp(6);
        rlp.rightMargin = dp(6);
        rlp.bottomMargin = dp(4);
        card.addView(rule, rlp);

        stereoModes = column(card);
        stereoModes.setVisibility(View.GONE);
        for (int engine = 0; engine < ENGINES.length; engine++) {
            int choice = engine;
            LinearLayout item = row(stereoModes);
            item.setMinimumHeight(dp(50));
            item.setPadding(dp(6), dp(6), dp(6), dp(6));
            item.setFocusable(true);
            item.setBackgroundResource(drawable("mode_item"));
            String name = ENGINES[choice];
            weight(label(item, name, TYPE_ITEM, WHITE));
            item.setContentDescription(choice == Monitor.UPMIX ? name + ", upmix stereo to 5.1.2" : name);
            item.setOnClickListener(v -> {
                if (manual || direct != 0 || Monitor.spatial(this) || !OutputSettings.bluetooth()) return;
                Monitor.stereoEngine(this, choice);
                refresh();
                if (choice != Monitor.UPMIX) profilePopup.dismiss();
            });
        }
        stereoDivider = new View(this);
        stereoDivider.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(rlp);
        dividerParams.topMargin = dp(4);
        card.addView(stereoDivider, dividerParams);

        surroundBoost = dolbySwitch("Surround boost", "Wider surround and height cues");
        surroundBoost.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitches || manual || direct != 0) return;
            Monitor.setSurroundBoost(this, checked);
            refresh();
        });
        card.addView(surroundBoost, -1, -2);

        volumeLeveler = dolbySwitch("Volume leveler", "Even out quiet and loud audio");
        volumeLeveler.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitches || manual || direct != 0) return;
            Monitor.setVolumeLeveler(this, checked);
            refresh();
        });
        card.addView(volumeLeveler, -1, -2);

        includeLfe = dolbySwitch("Include LFE", "Speakers · when Surround boost is off");
        includeLfe.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitches || manual || direct != 0 || checked == Monitor.includeLfe(this)) return;
            Monitor.includeLfe(this, checked);
            refresh();
        });
        card.addView(includeLfe, -1, -2);
    }

    private Switch dolbySwitch(String name, String subtitle) {
        Switch toggle = new Switch(this);
        Studio.styleSwitch(toggle, name, subtitle, getResources().getDisplayMetrics().density);
        toggle.setPadding(dp(6), dp(8), dp(6), dp(8));
        return toggle;
    }

    private boolean hasIeqControl() {
        return surround || (!manual && direct == 0
                && (Monitor.mobileSelected(this) || Monitor.upmixSelected(this)));
    }

    private boolean isIntelligentActive() {
        return hasIeqControl() && !manual && direct == 0 && Monitor.intelligentEq(this);
    }

    private boolean eqLocked() {
        return manual || isIntelligentActive();
    }

    private void showSpatialProfile(boolean on, int monitorState, int engine) {
        boolean upmix = !surround && engine == Monitor.UPMIX;
        boolean processing = surround || upmix;
        if ((stereoModes.getVisibility() == View.GONE) != surround) {
            profilePopup.dismiss();
            stereoModes.setVisibility(surround ? View.GONE : View.VISIBLE);
            profileTitle.setText(surround ? "Dolby processing" : "Stereo processing");
        }
        if (!surround) {
            for (int i = 0; i < stereoModes.getChildCount(); i++) {
                stereoModes.getChildAt(i).setSelected(i == engine);
            }
        }
        stereoDivider.setVisibility(upmix ? View.VISIBLE : View.GONE);
        surroundBoost.setVisibility(processing ? View.VISIBLE : View.GONE);
        volumeLeveler.setVisibility(processing ? View.VISIBLE : View.GONE);
        boolean editable = !manual && direct == 0;
        boolean sb = Monitor.surroundBoost(this);
        boolean lv = Monitor.volumeLeveler(this);
        boolean ieq = Monitor.intelligentEq(this);
        int choice = SpatialProfile.encode(sb, lv, ieq);
        int result = Monitor.sentProfile();
        boolean sent = editable && on && result == choice && (surround || Monitor.upmixActive());
        boolean wireless = OutputSettings.bluetooth();
        updatingSwitches = true;
        try {
            surroundBoost.setEnabled(editable);
            surroundBoost.setChecked(sb);
            volumeLeveler.setEnabled(editable);
            volumeLeveler.setChecked(lv);
            includeLfe.setVisibility(wireless ? View.GONE : View.VISIBLE);
            includeLfe.setEnabled(editable && !wireless);
            includeLfe.setChecked(Monitor.includeLfe(this));
        } finally {
            updatingSwitches = false;
        }

        String text = "";
        // Stereo reports availability in the main subtitle. Keep the engine rows
        // fixed while their options expand below the selected mode.
        if (editable && surround) {
            if (result == SpatialProfile.UNAVAILABLE) text = "Dolby audio is unavailable";
            else if (result == SpatialProfile.FAILED) text = "Couldn’t apply the setting";
            else if (choice != 0 || includeLfe.isChecked()) {
                if (!on) text = "Turn on the equalizer to apply changes";
                else if (monitorState == Monitor.DENIED) text = "Allow access in KernelSU to apply changes";
            }
        }
        if (!text.contentEquals(profileStatus.getText())) profileStatus.setText(text);
        profileStatus.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        if (!editable) profilePopup.dismiss();
        boolean expanded = profilePopup.isShowing();
        String title = surround ? "Dolby · " + SpatialProfile.summary(sb, lv)
                : engine == Monitor.OFF ? "Processing off" : ENGINES[engine];
        String caption = title + (expanded ? "  ▴" : "  ▾");
        if (!caption.contentEquals(profileToggle.getText())) profileToggle.setText(caption);
        profileToggle.setEnabled(editable);
        profileToggle.setSelected(expanded);
        int restingColor = surround ? MUTED : SECONDARY;
        profileToggle.setTextColor(expanded || (surround && sent) ? COPPER : restingColor);
        profileToggle.setContentDescription(title + (text.isEmpty() ? "" : ", " + text)
                + (expanded ? ", collapse" : ", expand"));
    }

    private void buildEditor() {
        buildEditor(false);
    }

    private void buildEditor(boolean animateCurve) {
        int[] prevHz = animateCurve && graph != null ? graph.frequencies() : null;
        float[] prevTotal = animateCurve && graph != null ? graph.captureTotal() : null;
        stopSliderMotion();
        editor.animate().cancel();
        editor.setAlpha(1f);
        editor.setTranslationY(0f);
        editor.removeAllViews();
        presets = null;
        presetBar = null;
        inlineBar = null;
        library = null;
        savedPresets = null;
        updatePreset = revertPreset = saveNewPreset = null;
        mute = reset = null;
        all.setSelected(selected < 0);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setSize(dp(7), dp(7));
        dot.setColor(selected < 0 ? RED : 0xff62605c);
        all.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        if (selected >= 0) channelControls();
        mode = new Button(this);
        mode.setAllCaps(false);
        mode.setTextSize(TYPE_CAPTION);
        mode.setPadding(dp(8), 0, dp(4), 0);
        mode.setMinWidth(0);
        mode.setMinimumWidth(0);
        mode.setStateListAnimator(null);
        mode.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        style(mode, false);
        mode.setOnClickListener(v -> showModes());
        LinearLayout inline;
        if (selected < 0) {
            presetBar = row(editor);
            presetBar.setPadding(dp(14), dp(2), dp(10), 0);
            HorizontalScrollView scroll = new HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setFillViewport(false);
            presets = new LinearLayout(this);
            presets.setGravity(Gravity.CENTER_VERTICAL);
            scroll.addView(presets, -2, dp(44));
            presetBar.addView(scroll, new LinearLayout.LayoutParams(0, dp(44), 1));
            saveNewPreset = inlineAction(presetBar, "Save", COPPER, () -> {
                if (!eqLocked()) savePreset(snapshot(), () -> presetDialog.dismiss());
            });
            saveNewPreset.setPadding(dp(8), 0, dp(8), 0);
            ((LinearLayout.LayoutParams) saveNewPreset.getLayoutParams()).leftMargin = dp(4);
            saveNewPreset.setVisibility(View.GONE);
            LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(-2, dp(40));
            modeLp.leftMargin = dp(4);
            presetBar.addView(mode, modeLp);
            library = inlineAction(presetBar, "⋮", COPPER, this::showPresets);
            library.setTextSize(18);
            library.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(36), dp(36));
            mlp.leftMargin = dp(2);
            library.setLayoutParams(mlp);
            library.setContentDescription("Manage presets");
            library.setTooltipText("Manage presets");
            inlineBar = row(editor);
            inlineBar.setPadding(dp(18), dp(4), dp(18), 0);
            inlineBar.setVisibility(View.GONE);
            inline = inlineBar;
        } else {
            inlineBar = row(editor);
            inlineBar.setPadding(dp(18), 0, dp(18), 0);
            inline = row(inlineBar);
            weight(inline);
            inlineBar.addView(mode, new LinearLayout.LayoutParams(-2, dp(40)));
        }
        updatePreset = inlineAction(inline, "Update", COPPER, this::updateActivePreset);
        updatePreset.setVisibility(View.GONE);
        revertPreset = inlineAction(inline, "Revert", MUTED, this::revertActivePreset);
        revertPreset.setVisibility(View.GONE);
        if (saveNewPreset == null) {
            saveNewPreset = inlineAction(inline, "Save", COPPER, () -> {
                if (!eqLocked()) savePreset(snapshot(), () -> presetDialog.dismiss());
            });
            ((LinearLayout.LayoutParams) saveNewPreset.getLayoutParams()).leftMargin = 0;
            saveNewPreset.setVisibility(View.GONE);
        }
        plot = new FrameLayout(this);
        editor.addView(plot, -1, dp(126));
        gainControls();
        bindCurve(animateCurve, prevHz, prevTotal);
    }

    private Button inlineAction(LinearLayout parent, String title, int color, Runnable click) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(TYPE_CAPTION);
        b.setTextColor(color);
        b.setAllCaps(false);
        b.setSingleLine();
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setStateListAnimator(null);
        b.setBackgroundResource(drawable("mode_item"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(36));
        if (parent.getChildCount() > 0) lp.leftMargin = dp(6);
        parent.addView(b, lp);
        b.setOnClickListener(v -> click.run());
        return b;
    }

    // A mode switch replaces the frequency plot only. The selected speaker and
    // its controls stay mounted while the matching settings bank is rebound.
    private void bindCurve(boolean animate) {
        int[] prevHz = animate && graph != null ? graph.frequencies() : null;
        float[] prevTotal = animate && graph != null ? graph.captureTotal() : null;
        bindCurve(animate, prevHz, prevTotal);
    }

    private void bindCurve(boolean animate, int[] prevHz, float[] prevTotal) {
        int prevProgress = slider != null ? slider.getProgress() : 0;
        boolean prevBandMode = activeBand >= 0;
        boundBank = Monitor.prefs(this);
        model = selected < 0 ? snapshot() : new CurveSettings(boundBank, selected);
        shared = selected < 0 ? null : new CurveSettings(boundBank);
        if (lastBand >= model.hz.length) lastBand = 0;
        if (activeBand >= model.hz.length) activeBand = -1;
        room.update(model);
        showBandCount(isIntelligentActive());
        if (selected < 0) rebuildPresets();
        else {
            try {
                savedPresets = PresetLibrary.load(boundBank);
            } catch (RuntimeException error) {
                savedPresets = null;
            }
        }
        int offset = graphScroll == null ? 0
                : graph.isLiveMode() ? manualGraphScrollX : graphScroll.getScrollX();
        plot.removeAllViews();
        graph = new ResponseView(this, model, shared == null ? null : shared.levels,
                this::edit, i -> selectBand(i, true));
        boolean live = isIntelligentActive();
        graph.setLiveMode(live, ResponseView.LIVE_WAITING);
        graphScroll = null;
        if (model.pro) {
            graphScroll = new HorizontalScrollView(this);
            graphScroll.setFillViewport(true);
            graph.setMinimumWidth(live ? 0 : dp(44 * model.hz.length));
            graphScroll.addView(graph, -2, -1);
            graphScroll.setScrollbarFadingEnabled(false);
            graphScroll.setHorizontalScrollBarEnabled(!live);
            graphScroll.setScrollBarSize(dp(2));
            plot.addView(graphScroll, -1, -1);
            manualGraphScrollX = offset;
            scrollGraph(live);
        } else {
            plot.addView(graph, -1, -1);
        }
        float[] startLevels = animate && prevHz != null
                ? ResponseView.resample(prevHz, prevTotal, model.hz,
                        shared == null ? null : shared.levels, model.pro)
                : null;
        load(false);
        if (startLevels != null) {
            graph.animateFrom(startLevels);
            int target = slider.getProgress();
            int sliderStart;
            if (activeBand >= 0) sliderStart = Math.round(startLevels[activeBand] / 10f);
            else sliderStart = !prevBandMode ? prevProgress : target;
            animateSliderFrom(sliderStart, target, 280);
        } else if (animate && Studio.motionEnabled(this)) {
            plot.animate().cancel();
            plot.setAlpha(0);
            plot.setTranslationY(dp(8));
            plot.animate().alpha(1).translationY(0).setDuration(220).setInterpolator(EASE).start();
        }
    }

    private void scrollGraph(boolean live) {
        HorizontalScrollView viewport = graphScroll;
        viewport.post(() -> {
            if (graphScroll == viewport && graph.isLiveMode() == live)
                viewport.scrollTo(live ? 0 : manualGraphScrollX, 0);
        });
    }

    private void showBandCount(boolean live) {
        mode.setText(live ? "20 bands" : model.hz.length + " bands  ▾");
    }

    private void showGraphMode(boolean live, String empty) {
        if (graph == null) return;
        boolean changed = graph.isLiveMode() != live;
        graph.setLiveMode(live, empty);
        if (live) graph.setAlpha(graph.liveAlpha());
        if (!changed) return;
        showBandCount(live);
        if (!live) graph.setAlpha(1f - 0.68f * lockBlend);
        if (graphScroll != null) {
            if (live) manualGraphScrollX = graphScroll.getScrollX();
            graph.setMinimumWidth(live ? 0 : dp(44 * model.hz.length));
            graphScroll.setHorizontalScrollBarEnabled(!live);
            scrollGraph(live);
        }
    }

    private void showModes() {
        if (picker != null || eqLocked()) return;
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
            TextView name = label(item, names[i], TYPE_ITEM, checked ? WHITE : SECONDARY);
            weight(name);
            label(item, counts[i], TYPE_CAPTION, checked ? COPPER : MUTED);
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
        surface.setStroke(dp(1), BORDER);
        return surface;
    }

    private void switchMode(int index) {
        if (eqLocked()) return;
        boolean advanced = index > 0, pro = index == 2;
        if (model.advanced == advanced && model.pro == pro) return;
        Monitor.changeMode(this, advanced, pro);
        refresh();
    }

    private void presetControls() {
        if (selected < 0) {
            rebuildPresets();
            select();
        } else {
            try {
                savedPresets = PresetLibrary.load(Monitor.prefs(this));
            } catch (RuntimeException error) {
                savedPresets = null;
            }
            updatePresetActions();
        }
    }

    private void rebuildPresets() {
        if (selected >= 0 || presets == null) return;
        presetsIncludeIeq = hasIeqControl();
        presets.removeAllViews();
        Button flatChip = presetChip("Flat");
        flatChip.setTag(PRESET_FLAT);
        flatChip.setOnClickListener(v -> choosePreset(0));
        if (presetsIncludeIeq) {
            Button ieqChip = presetChip("IEQ");
            ieqChip.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable("studio_dolby"), 0, 0, 0);
            ieqChip.setCompoundDrawablePadding(dp(6));
            ieqChip.setCompoundDrawableTintList(ieqChip.getTextColors());
            ieqChip.setTag(PRESET_INTELLIGENT);
            ieqChip.setContentDescription("Dolby Intelligent EQ");
            ieqChip.setEnabled(!manual && direct == 0);
            ieqChip.setOnClickListener(v -> {
                if (manual || direct != 0) return;
                boolean next = !Monitor.intelligentEq(this);
                Monitor.setIntelligentEq(this, next);
                if (next && selected >= 0) {
                    selected = -1;
                    activeBand = -1;
                    buildEditor();
                } else if (selected < 0 && activeBand < 0) {
                    selectBand(-1);
                }
                refresh();
            });
        }
        try {
            savedPresets = PresetLibrary.load(Monitor.prefs(this));
            savedPresets.entries.forEach((name, curve) -> {
                Button b = presetChip(name);
                b.setTag(name);
                b.setContentDescription(name + ", " + curve.hz.length + " bands");
                b.setOnClickListener(v -> applyPreset(savedPresets, name));
            });
        } catch (RuntimeException error) {
            savedPresets = null;
            notice("Couldn't read saved presets");
        }
    }

    private Button presetChip(String name) {
        Button b = chip(presets, name, 40);
        style(b, false);
        b.getLayoutParams().width = ViewGroup.LayoutParams.WRAP_CONTENT;
        b.setSingleLine();
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setMinWidth(dp(58));
        b.setMinimumWidth(dp(58));
        b.setMaxWidth(dp(168));
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setEnabled(!manual);
        return b;
    }

    private static boolean hasCustomEdits(CurveSettings c, boolean spatial) {
        if (c.preamp != 0) return true;
        for (int mb : c.levels) if (mb != 0) return true;
        if (spatial)
            return c.dolbySurround == 1 || c.dolbyLeveler == 1
                    || !c.mix.encode().equals(new ChannelMix(c.hz.length).encode());
        return c.surround > 0 || c.bass > 0;
    }

    private void updatePresetActions() {
        if (updatePreset == null || revertPreset == null || saveNewPreset == null) return;
        boolean canEdit = !manual && !isIntelligentActive();
        CurveSettings current = snapshot();
        String target = savedPresets == null ? null : savedPresets.selected(Monitor.prefs(this), current.hz.length);
        CurveSettings savedCurve = target == null ? null : savedPresets.entries.get(target);
        boolean edited = savedCurve != null && !samePreset(current, savedCurve);
        boolean upgrade = savedCurve != null && (
                (current.surround >= 0 && savedCurve.surround < 0)
                || (current.dolbySurround >= 0 && savedCurve.dolbySurround < 0));
        boolean showUpdate = canEdit && target != null && (edited || upgrade);
        boolean showRevert = canEdit && target != null && edited;
        boolean showSave = canEdit && target == null && hasCustomEdits(current, surround);
        updatePreset.setVisibility(showUpdate ? View.VISIBLE : View.GONE);
        revertPreset.setVisibility(showRevert ? View.VISIBLE : View.GONE);
        saveNewPreset.setVisibility(showSave ? View.VISIBLE : View.GONE);
        if (inlineBar != null)
            inlineBar.setVisibility((selected >= 0 || showUpdate || showRevert)
                    ? View.VISIBLE : View.GONE);
        if (showUpdate) updatePreset.setContentDescription("Update " + target);
        if (showRevert) revertPreset.setContentDescription("Revert to " + target);
        if (showSave) saveNewPreset.setContentDescription("Save current settings as a new preset");
    }

    private void updateActivePreset() {
        if (eqLocked()) return;
        SharedPreferences prefs = Monitor.prefs(this);
        PresetLibrary latest;
        try {
            latest = PresetLibrary.load(prefs);
        } catch (RuntimeException error) {
            notice("Couldn't read saved presets");
            return;
        }
        CurveSettings current = snapshot();
        String target = latest.selected(prefs, current.hz.length);
        if (target == null || !samePreset(current, snapshot()) || !latest.store(prefs, target, current, true))
            notice("Settings changed. Review the preset and try again.");
        else notice("Updated " + target);
        presetControls();
        refresh();
    }

    private void revertActivePreset() {
        if (eqLocked()) return;
        SharedPreferences prefs = Monitor.prefs(this);
        PresetLibrary latest;
        try {
            latest = PresetLibrary.load(prefs);
        } catch (RuntimeException error) {
            notice("Couldn't read saved presets");
            return;
        }
        CurveSettings current = snapshot();
        String target = latest.selected(prefs, current.hz.length);
        if (target == null || !latest.select(prefs, target, bluetoothStereo())) {
            notice("Presets changed. Select a preset again.");
            presetControls();
            return;
        }
        applyPresetProfile(latest.entries.get(target));
        notice("Reverted to " + target);
        Monitor.update();
        bindCurve(true);
        refresh();
    }

    private void applyPresetProfile(CurveSettings curve) {
        if (direct != 0 || !hasIeqControl()) return;
        if (surround && curve != null && curve.dolbySurround >= 0)
            Monitor.applyDolbyToggles(this, curve.dolbySurround == 1, curve.dolbyLeveler == 1, false);
        else Monitor.setIntelligentEq(this, false);
    }

    private void choosePreset(int index) {
        applyPresetProfile(null);
        PresetLibrary.clearSelection(Monitor.prefs(this), model.hz.length);
        model.choose(index);
        Monitor.update();
        load(true);
        refresh();
    }

    private void applyPreset(PresetLibrary saved, String name) {
        if (!saved.select(Monitor.prefs(this), name, bluetoothStereo())) {
            notice("Presets changed. Select a preset again.");
            presetControls();
            return;
        }
        CurveSettings curve = saved.entries.get(name);
        applyPresetProfile(curve);
        boolean sameMode = model != null && model.advanced == curve.advanced && model.pro == curve.pro;
        Monitor.changeMode(this, curve.advanced, curve.pro);
        if (!sameMode) {
            activeBand = -1;
            lastBand = 0;
        }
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
        TextView text = label(heading, title, TYPE_TITLE, WHITE);
        text.setTypeface(medium());
        text.setLetterSpacing(-.02f);
        text.setAccessibilityHeading(true);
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
        if (!resumed) return;
        if (OutputSettings.refresh(this)) {
            showStatus();
            Monitor.update();
        } else syncMeterPolling();
    }

    private final Runnable routePoll = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            refreshRoute();
            status.postDelayed(this, 1000);
        }
    };

    private final Runnable meterPoll = new Runnable() {
        @Override public void run() {
            if (!pollRoom && !pollLiveEq) return;
            if (pollDeviceType != OutputSettings.deviceType()
                    || !pollDeviceAddress.equals(OutputSettings.deviceAddress())
                    || (pollLiveEq && pollProfile != Monitor.sentProfile())) {
                syncMeterPolling();
                return;
            }
            int generation = pollGeneration;
            ResponseView target = graph;
            boolean readLive = pollLiveEq;
            Monitor.pollMeters(pollDeviceType, pollDeviceAddress, pollRoom, readLive,
                    (blocks, rms, peak, swVol, gains) -> {
                        if (generation != pollGeneration) return;
                        long now = android.os.SystemClock.uptimeMillis();
                        if ((rms != null || gains != null) && blocks != lastMeterBlocks) {
                            lastMeterBlocks = blocks;
                            lastMeterChangeMs = now;
                        }
                        if (rms != null && peak != null) {
                            float volDb = swVol ? OutputSettings.volumeDb(Panel.this) : 0f;
                            room.updateMeters(blocks, rms, peak, volDb);
                        }
                        if (readLive) {
                            if (graph == target) {
                                boolean fresh = blocks != 0 && now - lastMeterChangeMs <= METER_IDLE_MS;
                                target.setLiveGains(fresh ? gains : null);
                            }
                            if (!Monitor.liveEqPossible()) syncMeterPolling();
                        }
                    });
            boolean idle = android.os.SystemClock.uptimeMillis() - lastMeterChangeMs > METER_IDLE_MS;
            if (idle && readLive) target.setLiveGains(null);
            status.postDelayed(this, Studio.meterDelayMs(idle, pollRoom, Studio.lowPower(Panel.this)));
        }
    };

    private void syncMeterPolling() {
        if (room == null) return;
        int session = Monitor.state();
        boolean intelligent = graph != null && isIntelligentActive();
        boolean meters = resumed && surround && !collapsed && !manual && session != Monitor.DENIED;
        boolean enabled = intelligent && Monitor.enabled(this);
        boolean playback = enabled && session > 0 && (surround
                ? Monitor.channels() == ChannelMix.CHANNELS
                : Monitor.upmixActive() || Monitor.mobileIeqActive());
        boolean possible = Monitor.liveEqPossible();
        int profile = Monitor.sentProfile();
        boolean live = resumed && playback && possible && SpatialProfile.hasIeq(profile)
                && plot.getWindowVisibility() == View.VISIBLE && plot.isShown()
                && plot.getGlobalVisibleRect(graphVisible);
        String empty = ResponseView.LIVE_WAITING;
        if (!enabled) empty = "Turn on the equalizer to see live EQ";
        else if (session == 0) empty = ResponseView.LIVE_IDLE;
        else if (!playback && surround) empty = "Play Atmos to see live EQ";
        else if (!possible || profile < SpatialProfile.UNSET) empty = "Live data unavailable";
        showGraphMode(intelligent, empty);

        int deviceType = OutputSettings.deviceType();
        String deviceAddress = OutputSettings.deviceAddress();
        boolean sourceChanged = session != pollSession || deviceType != pollDeviceType
                || !deviceAddress.equals(pollDeviceAddress)
                || ((live || pollLiveEq) && profile != pollProfile);
        if (meters == pollRoom && live == pollLiveEq && !sourceChanged) return;
        if (pollRoom && (!meters || sourceChanged)) room.clearMeters();
        if (graph != null && (!live || sourceChanged)) graph.setLiveGains(null);
        pollRoom = meters;
        pollLiveEq = live;
        pollSession = session;
        pollDeviceType = deviceType;
        pollDeviceAddress = deviceAddress;
        pollProfile = profile;
        pollGeneration++;
        lastMeterBlocks = -1;
        lastMeterChangeMs = android.os.SystemClock.uptimeMillis();
        status.removeCallbacks(meterPoll);
        if (pollRoom || pollLiveEq) status.post(meterPoll);
    }

    private final AudioDeviceCallback routes = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { refreshRoute(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { refreshRoute(); }
    };

    private int surroundValue() {
        return bluetoothStereo() ? Monitor.bluetoothWidth(Monitor.global(this)) : Monitor.txValue(this, "txWidth");
    }

    private CurveSettings snapshot() {
        CurveSettings curve = new CurveSettings(Monitor.prefs(this));
        if (Monitor.spatial(this)) {
            if (!manual && direct == 0) {
                curve.dolbySurround = Monitor.surroundBoost(this) ? 1 : 0;
                curve.dolbyLeveler = Monitor.volumeLeveler(this) ? 1 : 0;
            }
        } else {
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
        boolean intelligent = isIntelligentActive();
        CurveSettings current = snapshot();
        String target = saved.selected(prefs, current.hz.length);
        boolean edited = !intelligent && target != null && !samePreset(current, saved.entries.get(target));
        LinearLayout card = sheet(Monitor.spatial(this) ? "7.1.4 presets" : "Stereo presets");
        if (intelligent) {
            if (!saved.entries.isEmpty()) {
                TextView note = label(card, "Saving is unavailable while Intelligent EQ is on.", TYPE_CAPTION, MUTED);
                note.setPadding(dp(6), dp(4), dp(6), dp(8));
            }
        } else {
            Button save = action(row(card), "+  Save as new  ·  " + current.hz.length + " bands",
                    () -> savePreset(current, this::showPresets));
            save.setSelected(true);
        }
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
            String empty = intelligent ? "Turn off Intelligent EQ to save manual presets."
                    : current.surround >= 0 ? "Save the EQ, Surround and Bass together."
                    : "Save the EQ, channel settings and Dolby toggles together.";
            TextView hint = label(list, empty, TYPE_CONTROL, MUTED);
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
            boolean active = !intelligent && name.equals(target);
            label(entry, name, TYPE_ITEM, active ? COPPER : WHITE);
            String state = !active ? "" : edited ? "  ·  Edited" : "  ·  Current";
            String dolby = curve.dolbySurround >= 0
                    ? "  ·  " + SpatialProfile.summary(curve.dolbySurround == 1, curve.dolbyLeveler == 1)
                    : "";
            label(entry, curve.hz.length + " bands" + dolby + state, TYPE_CAPTION, MUTED);
            Button remove = action(bar, "Delete", () -> {
                LinearLayout confirm = sheet("Delete preset?");
                label(confirm, name, TYPE_ITEM, WHITE).setPadding(dp(6), dp(8), dp(6), dp(14));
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
                && (b.dolbySurround < 0 || (a.dolbySurround == b.dolbySurround && a.dolbyLeveler == b.dolbyLeveler))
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
            } catch (RuntimeException error) {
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
            refresh();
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
                documentSpatial ? "Studio 7.1.4 presets.json" : "Studio Stereo presets.json");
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
                        try {
                            PresetLibrary latest = PresetLibrary.load(destination);
                            int added = latest.merge(incoming, spatial);
                            latest.save(destination);
                            if (boundBank == destination) {
                                presetControls();
                                refresh();
                            }
                            int skipped = incoming.entries.size() - added;
                            notice("Imported " + added + (skipped == 0 ? "" : "  ·  Skipped " + skipped + " existing names"));
                        } catch (IllegalArgumentException full) {
                            notice("Too many presets. The limit is " + PresetLibrary.LIMIT);
                        } catch (RuntimeException corrupt) {
                            notice("Couldn't read saved presets");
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
        TextView name = label(bar, SpeakerMap.name(selected), TYPE_TITLE, WHITE);
        name.setTypeface(medium());
        name.setLetterSpacing(-.02f);
        name.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        weight(name);
        mute = tool(bar, "studio_mute", "Mute channel");
        mute.setOnClickListener(v -> {
            if (eqLocked()) return;
            model.mix.setMuted(selected, !model.mix.muted(selected));
            saveChannel();
        });
        reset = tool(bar, "studio_reset", "Reset " + SpeakerMap.name(selected));
        reset.setOnClickListener(v -> {
            if (eqLocked()) return;
            model.mix.setAttenuation(selected, model.preamp = 0);
            model.mix.setMuted(selected, false);
            for (int i = 0; i < model.hz.length; i++) model.mix.setOverlay(selected, i, model.levels[i] = 0);
            saveChannel(true);
        });
    }

    private void saveChannel() {
        saveChannel(false);
    }

    private void saveChannel(boolean animate) {
        model.saveMix();
        Monitor.update();
        room.update(model);
        load(animate);
    }

    private void channelSelector() {
        LinearLayout channelBar = row(body);
        channelBar.setPadding(dp(18), 0, dp(18), 0);
        channelBar.setBackgroundColor(PANE);
        fold = chip(channelBar, "", 44);
        style(fold, false);
        fold.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        fold.setTextSize(TYPE_OVERLINE);
        fold.setLetterSpacing(.14f);
        profileToggle = chip(channelBar, "", 44);
        profileToggle.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
        profileToggle.setPadding(dp(10), 0, dp(10), 0);
        profileToggle.setTextSize(TYPE_CAPTION);
        profileToggle.setSingleLine(true);
        profileToggle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        profileToggle.setBackgroundResource(drawable("mode_item"));
        buildSpatialProfile();
        channel = row(channelBar);
        weight(channel);
        channel.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        all = chip(channel, "All channels", 44);
        all.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
        all.setTextSize(TYPE_CAPTION);
        all.setTextColor(SECONDARY);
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
            syncMeterPolling();
        });
        showMap(false);
    }

    private SeekBar txFader(String title) {
        LinearLayout group = column(txControls);
        weight(group);
        group.setPadding(dp(8), 0, dp(8), 0);
        label(group, title, TYPE_CAPTION, WHITE).setGravity(Gravity.CENTER);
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
        float crop = mobile ? Math.min(0, roomClip.getWidth() * 45f / 420 - dp(66)) : 0;
        float offset = crop * stereoRoom.getAlpha();
        room.setTranslationY(offset);
        stereoRoom.setTranslationY(offset);
    }

    private void switchRoom(boolean spatial, boolean useMobile) {
        stopRoomMotion();
        surround = spatial;
        if (!spatial) mobile = useMobile;
        all.setVisibility(spatial ? View.VISIBLE : View.GONE);
        showMap(false);
        if (roomInitialized) {
            setRoomBlend(stereoRoom.getAlpha());
            updateRoomBlend();
        } else {
            setRoomBlend(spatial ? 0f : 1f);
            roomInitialized = true;
        }
        syncMeterPolling();
    }

    private void updateRoomBlend() {
        if (!roomInitialized) return;
        float target = surround ? 0f : 1f;
        if (collapsed || !Studio.motionEnabled(this)) {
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
        txControls.setVisibility(mobile ? stereoRoom.getVisibility() : View.GONE);
        stereoRoom.setAlpha(stereo);
        txControls.setAlpha(stereo);
        txControls.setTranslationY(dp(66) * (1 - stereo));
        alignRooms();
    }

    private void showMap(boolean animate) {
        if (foldMotion != null) foldMotion.cancel();
        int height = Math.round(body.getWidth() * 360f / 420);
        int collapsedHeight = !surround && mobile ? dp(66) : 0;
        if (animate && height > collapsedHeight && Studio.motionEnabled(this)) {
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
        roomClip.setVisibility(collapsed && (surround || !mobile) ? View.GONE : View.VISIBLE);
        roomClip.setAlpha(1f);
        roomClip.getLayoutParams().height = visualClip.getLayoutParams().height =
                room.getLayoutParams().height = stereoRoom.getLayoutParams().height = -2;
        roomClip.requestLayout();
        syncMeterPolling();
    }

    private void chooseChannel(int channel) {
        if (eqLocked() || !surround) return;
        if (channel == selected) {
            selectBand(-1);
            return;
        }
        boolean changeScope = (selected < 0) != (channel < 0);
        activeBand = -1;
        selected = channel;
        buildEditor(!changeScope);
        showStatus();
        if (changeScope && Studio.motionEnabled(this)) {
            editor.setAlpha(0f);
            editor.setTranslationY(dp(channel < 0 ? 14 : -14));
            editor.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(EASE).start();
        }
    }

    private Button chip(LinearLayout parent, String title, int height) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(TYPE_CONTROL);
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
        if (b.getTag() == PRESET_INTELLIGENT) b.setCompoundDrawableTintList(b.getTextColors());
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
        syncMeterPolling();
        if (Monitor.anyEnabled(this) && !manual) start();
    }

    @Override protected void onPause() {
        resumed = false;
        syncMeterPolling();
        status.removeCallbacks(routePoll);
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(routes);
        profilePopup.dismiss();
        stopSliderMotion();
        stopLockMotion();
        if (lockedVisualInitialized) {
            lockBlend = lockedVisual ? 1f : 0f;
            applyLockBlend(lockBlend);
        }
        stopRoomMotion();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (picker != null) picker.dismiss();
        if (presetDialog != null) presetDialog.dismiss();
        if (foldMotion != null) foldMotion.cancel();
        stopSliderMotion();
        stopLockMotion();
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
        boolean headphones = !spatial && !manual && direct == 0 && OutputSettings.bluetooth();
        int engine = headphones ? Monitor.stereoEngine(this) : Monitor.MOBILE;
        boolean upmix = engine == Monitor.UPMIX;
        boolean useMobile = engine == Monitor.MOBILE;
        if (!roomInitialized || surround != spatial || (!spatial && mobile != useMobile))
            switchRoom(spatial, useMobile);
        channel.setVisibility(spatial ? View.VISIBLE : View.GONE);
        SharedPreferences prefs = Monitor.prefs(this);
        boolean changed = boundBank != prefs;
        if (changed) {
            if (presetDialog != null) presetDialog.dismiss();
            if (picker != null) picker.dismiss();
            activeBand = -1;
            lastBand = 0;
        }
        // Replacing the old controls cancels in-flight drags before changing banks.
        boolean intelligent = isIntelligentActive();
        if (intelligent && picker != null) picker.dismiss();
        if (changed || (!spatial && selected >= 0) || (intelligent && selected >= 0)) {
            selected = activeBand = -1;
            buildEditor();
        }
        boolean advanced = prefs.getBoolean("advanced", false);
        if (model.advanced != advanced || model.pro != (advanced && prefs.getBoolean("pro", false))) {
            activeBand = -1;
            lastBand = 0;
            bindCurve(true);
        }
        boolean locked = manual || intelligent;
        graph.setEnabled(!locked);
        all.setEnabled(!locked);
        room.setEnabled(!locked && spatial);
        if (mute != null) {
            mute.setEnabled(!locked);
            reset.setEnabled(!locked);
        }
        mode.setEnabled(!locked);
        if (library != null) {
            library.setEnabled(!manual);
            library.setAlpha(manual ? 0.38f : 1f);
        }
        boolean on = Monitor.enabled(this) && !manual;
        power.setChecked(on);
        slider.setEnabled(!locked);
        gain.setEnabled(!locked);
        if (level != null) level.setEnabled(!locked);
        band.setEnabled(!locked);
        float targetLock = locked ? 1f : 0f;
        if (!lockedVisualInitialized || !Studio.motionEnabled(this)) {
            stopLockMotion();
            lockBlend = targetLock;
            applyLockBlend(lockBlend);
        } else if (locked != lockedVisual) {
            stopLockMotion();
            if (Math.abs(lockBlend - targetLock) > 0.001f) {
                lockMotion = ValueAnimator.ofFloat(lockBlend, targetLock);
                lockMotion.setDuration(240);
                lockMotion.setInterpolator(EASE);
                lockMotion.addUpdateListener(a -> {
                    lockBlend = (float) a.getAnimatedValue();
                    applyLockBlend(lockBlend);
                });
                lockMotion.start();
            } else {
                lockBlend = targetLock;
                applyLockBlend(lockBlend);
            }
        } else {
            // Preserve any in-flight lockMotion across async Monitor.refreshProfile() or routePoll ticks,
            // while ensuring newly created views (e.g. after bindCurve) receive the current blend.
            applyLockBlend(lockBlend);
        }
        lockedVisual = locked;
        lockedVisualInitialized = true;
        if (presets != null && selected < 0 && presetsIncludeIeq != hasIeqControl()) rebuildPresets();
        if (presets != null) for (int i = 0; i < presets.getChildCount(); i++) {
            View child = presets.getChildAt(i);
            Object tag = child.getTag();
            if (tag == PRESET_INTELLIGENT) {
                child.setEnabled(!manual && direct == 0);
                child.setAlpha(!manual && direct == 0 ? 1f : 0.38f);
            } else {
                child.setEnabled(!manual);
                child.setAlpha(manual ? 0.38f : 1f);
            }
        }
        if (presets != null && selected < 0) select();
        else updatePresetActions();
        int id = Monitor.state();
        boolean bluetooth = OutputSettings.bluetooth();
        profileToggle.setVisibility(spatial || headphones ? View.VISIBLE : View.GONE);
        if (spatial || headphones) showSpatialProfile(on, id, engine);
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
            case 0: text = DedicatedEffect.available() ? "Ready" :
                    "Equalizer unavailable"; break;
            default: text = "Checking Apple Music…";
        }
        boolean stereo = on && id > 0 && Monitor.channels() == 2;
        boolean adjustable = !manual && !spatial && useMobile && (!stereo || Monitor.txAdjustable());
        mobileSurround.setEnabled(adjustable);
        naturalBass.setEnabled(adjustable);
        mobileSurround.setProgress(surroundValue());
        naturalBass.setProgress(Monitor.txValue(this, "txBass"));
        boolean upmixActive = upmix && stereo && Monitor.upmixActive();
        boolean unavailable = upmix && stereo && Monitor.sentProfile() < SpatialProfile.UNSET;
        if (!spatial) stereoRoom.setControls(upmix && !unavailable,
                adjustable ? mobileSurround.getProgress() : 0, adjustable ? naturalBass.getProgress() : 0);
        if (on && id > 0) {
            if (spatial) {
                if ("E-AC-3 JOC".equals(Monitor.codec())) text += "  ·  Dolby Atmos";
            } else if (stereo) {
                if (upmixActive) text += "  ·  Upmixed to 5.1.2";
                else if (unavailable) text += "  ·  Upmix unavailable";
                else if (upmix && !unavailable) text += "  ·  Applying upmix…";
                else if (useMobile && intelligent) {
                    if (Monitor.mobileIeqActive())
                        text += Monitor.txActive() ? "  ·  Dolby Mobile  ·  IEQ" : "  ·  Intelligent EQ";
                    else if (Monitor.sentProfile() < SpatialProfile.UNSET) text += "  ·  IEQ unavailable";
                    else text += "  ·  Applying IEQ…";
                } else if (!adjustable) text += "  ·  EQ only";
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
        syncMeterPolling();
    }

    static String frequency(int hz) {
        if (hz < 1000) return Integer.toString(hz);
        return (hz % 1000 == 0 ? Integer.toString(hz / 1000) : Float.toString(hz / 1000f)) + "k";
    }

    private void load() {
        load(false);
    }

    private void load(boolean animate) {
        selectBand(activeBand, animate);
        if (selected < 0) select();
        else {
            mute.setSelected(model.mix.muted(selected));
            String action = mute.isSelected() ? "Unmute channel" : "Mute channel";
            mute.setContentDescription(action);
            mute.setTooltipText(action);
            updatePresetActions();
        }
        if (animate) graph.animateToModel();
        else graph.syncToModel();
    }

    private void select() {
        if (presets == null) {
            updatePresetActions();
            return;
        }
        boolean intelligent = isIntelligentActive();
        CurveSettings current = snapshot();
        String name = savedPresets == null ? null : savedPresets.selected(Monitor.prefs(this), current.hz.length);
        boolean flat = !intelligent && name == null && model.preset == 0;
        boolean edited = !intelligent && name != null && !samePreset(current, savedPresets.entries.get(name));
        for (int i = 0; i < presets.getChildCount(); i++) {
            Button b = (Button) presets.getChildAt(i);
            Object tag = b.getTag();
            boolean active = tag == PRESET_INTELLIGENT ? intelligent
                    : tag == PRESET_FLAT ? flat
                    : tag instanceof String && !intelligent && tag.equals(name);
            if (tag instanceof String) {
                String title = (String) tag;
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
        updatePresetActions();
    }

    private void revealPreset(View chip) {
        if (!chip.isSelected() || chip.getParent() != presets || presets == null) return;
        HorizontalScrollView scroll = (HorizontalScrollView) presets.getParent();
        int width = scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight();
        int left = scroll.getScrollX();
        if (chip.getLeft() < left) scroll.scrollTo(chip.getLeft(), 0);
        else if (chip.getRight() > left + width) scroll.scrollTo(chip.getRight() - width, 0);
    }

    private void edit(int i, int mb, boolean animate) {
        if (eqLocked() || (selected < 0 && i < 0)) return;
        model.edit(i, mb);
        Monitor.update();
        if (selected < 0) select();
        if (selected >= 0) {
            room.updateChannel(model, selected);
            updatePresetActions();
        }
        if (i != activeBand) selectBand(i, animate);
        else showGain(animate);
        if (animate) graph.animateToModel();
        else graph.syncToModel();
    }

    private void selectBand(int i) {
        selectBand(i, false);
    }

    private void selectBand(int i, boolean animate) {
        if (selected < 0 && i < 0) i = lastBand;
        boolean sameAxis = (activeBand < 0) == (i < 0);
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
        showGain(animate && sameAxis);
    }

    private void showGain() {
        showGain(false);
    }

    private void showGain(boolean animate) {
        int i = activeBand;
        int value = i < 0 ? model.preamp : model.levels[i];
        if (model.pro && selected >= 0) value = Math.max(minimum(i), Math.min(value, slider.getMax() * 10));
        String text = String.format(Locale.US, "%+.1f dB", value / 100f);
        gain.setText(text);
        int target = value / 10;
        if (animate) animateSliderFrom(slider.getProgress(), target, 240);
        else {
            stopSliderMotion();
            slider.setProgress(target);
        }
        slider.setStateDescription(text);
        boolean canReset = !eqLocked() && i >= 0 && value != 0;
        gain.setClickable(canReset);
        gain.setTooltipText(canReset ? "Reset this band" : null);
        gain.setContentDescription(canReset ? text + ", reset " + band.getText() : text);
        if (selected < 0) showTrim();
    }

    private void showTrim() {
        if (headroom == null) return;
        boolean live = isIntelligentActive();
        gainPanel.setVisibility(live ? View.GONE : View.VISIBLE);
        if (live) return;
        headroom.setAlpha(manual ? 0.38f : 1f);
        int trim = model.trim();
        if (Monitor.channels() == ChannelMix.CHANNELS) {
            ChannelMix.Effective mix = model.mix.effective(model.levels, model.preamp);
            trim = mix.sharedTrim();
        }
        if (trim < 0) {
            headroom.setText(String.format(Locale.US, "Headroom %+.1f dB", trim / 100f));
            headroom.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        } else {
            headroom.setText("");
            headroom.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
    }

    private int minimum(int i) {
        if (selected < 0) return -1500;
        if (i < 0) return model.pro ? -6000 - shared.preamp : -6000;
        return model.pro ? Math.max(-1500, -1500 - shared.levels[i]) : -1500;
    }

    private void gainControls() {
        gainPanel = column(editor);
        gainPanel.setPadding(dp(18), 0, dp(18), 0);
        View rule = new View(this);
        rule.setBackgroundColor(DIVIDER);
        gainPanel.addView(rule, -1, dp(1));
        LinearLayout bar = row(gainPanel);
        level = null;
        headroom = null;
        if (selected >= 0) {
            level = chip(bar, "Channel level", 44);
            level.setMinWidth(0);
            level.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
            level.setOnClickListener(v -> {
                if (!eqLocked()) selectBand(-1);
            });
        }
        band = chip(bar, "", 44);
        band.setOnClickListener(v -> selectBand(lastBand));
        band.setMinWidth(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(44));
        lp.leftMargin = selected < 0 ? 0 : dp(17);
        band.setLayoutParams(lp);
        if (selected < 0) {
            headroom = label(bar, "", TYPE_CAPTION, MUTED);
            headroom.setSingleLine();
            headroom.setEllipsize(android.text.TextUtils.TruncateAt.END);
            headroom.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, dp(44), 1);
            hlp.leftMargin = dp(10);
            hlp.rightMargin = dp(8);
            headroom.setLayoutParams(hlp);
        }
        gain = label(bar, "", TYPE_POPUP_TITLE, GAIN);
        gain.setLayoutParams(selected < 0
                ? new LinearLayout.LayoutParams(-2, dp(44))
                : new LinearLayout.LayoutParams(0, dp(44), 1));
        gain.setOnClickListener(v -> {
            if (!eqLocked() && activeBand >= 0 && model.levels[activeBand] != 0) edit(activeBand, 0, true);
        });
        gain.setMinWidth(dp(selected < 0 ? 84 : 88));
        gain.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        slider = new SeekBar(this);
        slider.setSplitTrack(false);
        slider.setThumb(grip(dp(22), dp(32), dp(7)));
        slider.setProgressDrawable(new Studio.Track(getResources().getDisplayMetrics().density));
        slider.setPadding(dp(11), 0, dp(11), 0);
        gainPanel.addView(slider, -1, dp(48));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {
                stopSliderMotion();
                if (graph != null) graph.syncToModel();
            }
            public void onStopTrackingTouch(SeekBar s) {}
            public void onProgressChanged(SeekBar s, int progress, boolean user) {
                if (user && !eqLocked()) edit(activeBand, progress * 10, false);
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
