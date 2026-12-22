package local.audio.atmos;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.Spatializer;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static local.audio.atmos.Studio.COPPER;
import static local.audio.atmos.Studio.DIVIDER;
import static local.audio.atmos.Studio.INK;
import static local.audio.atmos.Studio.MUTED;
import static local.audio.atmos.Studio.PANE;
import static local.audio.atmos.Studio.SECONDARY;
import static local.audio.atmos.Studio.TYPE_CAPTION;
import static local.audio.atmos.Studio.TYPE_ITEM;
import static local.audio.atmos.Studio.TYPE_OVERLINE;
import static local.audio.atmos.Studio.TYPE_SCREEN;
import static local.audio.atmos.Studio.WHITE;
import static local.audio.atmos.Studio.ease;
import static local.audio.atmos.Studio.medium;
import static local.audio.atmos.Studio.styleSwitch;

public final class SettingsActivity extends Activity {
    private Dialog helpDialog;
    private static final int REQ_NOTIFICATIONS = 101;
    private static final String REPO_URL = "https://github.com/boyuanx/oppo-dolby-atmos";
    private static final String REPO_LABEL = "github.com/boyuanx/oppo-dolby-atmos";
    private static final Set<SettingsActivity> activities = new HashSet<>();
    private Switch manage;
    private TextView detail;
    private Switch notifySwitch, lowPowerSwitch;
    private TextView notifyDetail;
    private TextView batteryDetail;
    private boolean updatingSwitches;
    private LinearLayout diagRow;
    private ImageView diagChevron;
    private LinearLayout diagPanel;
    private boolean diagExpanded;
    private TextView diagDecoder, diagSpatial, diagEq, diagStream, diagRoute;

    static void refresh() {
        for (SettingsActivity activity : activities) activity.updateState();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        diagExpanded = state != null && state.getBoolean("diagExpanded");
        OutputSettings.refresh(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        LinearLayout body = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.min(MeasureSpec.getSize(width), dp(480));
                super.onMeasure(MeasureSpec.makeMeasureSpec(limit, MeasureSpec.EXACTLY), height);
            }
        };
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(4), 0, dp(24));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(5), dp(18), dp(12));
        Button back = new Button(this);
        back.setText("←");
        back.setTextSize(22);
        back.setTextColor(WHITE);
        back.setAllCaps(false);
        back.setPadding(0, 0, 0, 0);
        back.setStateListAnimator(null);
        back.setContentDescription("Back");
        back.setBackgroundResource(drawable("studio_tool"));
        back.setOnClickListener(v -> finish());
        header.addView(back, dp(44), dp(44));

        TextView title = new TextView(this);
        title.setText("Settings");
        title.setTextSize(TYPE_SCREEN);
        title.setTextColor(WHITE);
        title.setTypeface(medium());
        title.setLetterSpacing(-.035f);
        title.setPadding(dp(8), 0, 0, 0);
        title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(header, -1, -2);

        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackgroundColor(PANE);
        group.setPadding(dp(18), dp(6), dp(18), dp(6));

        manage = new Switch(this);
        styleSwitch(manage, "Manage system audio", "Keep Spatial Audio on and OReality off",
                getResources().getDisplayMetrics().density);
        manage.setChecked(Monitor.manageSystemAudio(this));
        manage.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitches || checked == Monitor.manageSystemAudio(this)) return;
            Monitor.setManageSystemAudio(this, checked);
            if (!checked && !Monitor.anyEnabled(this)) Monitor.stop(this);
            updateState();
            Panel.refresh();
        });
        group.addView(manage, -1, -2);

        detail = new TextView(this);
        detail.setTextSize(TYPE_CAPTION);
        detail.setTextColor(COPPER);
        detail.setPadding(0, 0, 0, dp(8));
        detail.setVisibility(View.GONE);
        detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        group.addView(detail, -1, -2);

        switchDivider(group);
        lowPowerSwitch = new Switch(this);
        styleSwitch(lowPowerSwitch, "Low power", "Fewer animations and slower visual updates",
                getResources().getDisplayMetrics().density);
        lowPowerSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitches) return;
            Studio.setLowPower(this, checked);
            refresh();
        });
        group.addView(lowPowerSwitch, -1, -2);
        switchDivider(group);

        notifySwitch = new Switch(this);
        styleSwitch(notifySwitch, "Status notification", "Show active audio mode and preset in the shade",
                getResources().getDisplayMetrics().density);
        notifySwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSwitches) return;
            if (checked) {
                if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED) {
                    Monitor.setStatusNotification(this, true);
                    if (!Monitor.notificationGranted(this)) openNotificationSettings();
                    updateState();
                } else {
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                            REQ_NOTIFICATIONS);
                }
            } else {
                Monitor.setStatusNotification(this, false);
                updateState();
            }
        });
        group.addView(notifySwitch, -1, -2);

        notifyDetail = new TextView(this);
        notifyDetail.setTextSize(TYPE_CAPTION);
        notifyDetail.setTextColor(COPPER);
        notifyDetail.setPadding(0, 0, 0, dp(8));
        notifyDetail.setVisibility(View.GONE);
        notifyDetail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        group.addView(notifyDetail, -1, -2);
        body.addView(group, -1, -2);

        LinearLayout systemLinks = new LinearLayout(this);
        systemLinks.setOrientation(LinearLayout.VERTICAL);
        systemLinks.setBackgroundColor(PANE);
        insetDivider(systemLinks);
        batteryDetail = linkRow(systemLinks, "Battery optimization", null, false,
                v -> showTopic("Battery optimization",
                        "To help Studio restore effects when playback changes with the screen off, "
                        + "turn off optimization for Studio only. This may increase battery use.\n\n"
                        + "On ColorOS, also allow background activity. Android’s optimization status "
                        + "doesn’t confirm this separate setting.", true));
        insetDivider(systemLinks);
        linkRow(systemLinks, "ColorOS sound effects", "Open your phone’s sound settings", true,
                v -> Monitor.openColorOsSoundEffects(this, () -> Toast.makeText(this,
                        "Sound effects settings unavailable", Toast.LENGTH_SHORT).show()));
        body.addView(systemLinks, -1, -2);

        LinearLayout learn = section(body, "LEARN MORE");
        topic(learn, "Stereo processing", "Choose how stereo sounds on headphones",
                "With headphones connected, tap the mode beside STEREO."
                + "\n\nOff keeps your manual EQ active and remembers your IEQ choice for later."
                + "\n\nDolby Mobile gives you two sliders. Use Surround to widen the sound and Bass to add low end."
                + "\n\nDolby Atmos creates a virtual surround mix from stereo. The room shows five speakers around you and two overhead. Look for “Upmixed to 5.1.2” during playback to confirm it’s active."
                + "\n\nWhen a native 7.1.4 track plays, Studio switches to its separate Atmos settings automatically.");
        topic(learn, "Dolby Intelligent EQ", "How the EQ follows your music",
                "Tap IEQ to let Dolby adjust the bass, mids and treble as the song plays. Tap it again to go back to your manual EQ."
                + "\n\nDolby Mobile and Dolby Atmos share one IEQ setting for stereo. Choosing a manual stereo preset turns IEQ off for both. Native 7.1.4 remembers its own setting."
                + "\n\nRead the graph from left to right, from bass to treble. Above 0 dB, Dolby boosts those frequencies. Below it, Dolby turns them down."
                + "\n\nThe line shows the combined effect of your Dolby settings. The scale zooms in so you can see small changes.");
        topic(learn, "Dolby processing", "Surround boost, Volume leveler and LFE",
                "For stereo on headphones, choose Dolby Atmos in the STEREO menu to see these controls. For native 7.1.4, tap Dolby. Studio remembers the two sets of controls separately."
                + "\n\nSurround boost makes sounds around you and overhead stand out more."
                + "\n\nVolume leveler narrows the gap between quiet verses and loud choruses. Try it if you often reach for the volume buttons."
                + "\n\nOn your phone’s speakers, turn on Include LFE to hear the low-frequency effects channel when Surround boost is off. This option is hidden on Bluetooth.");
        topic(learn, "7.1.4 visualization", "How to read the speaker map",
                "Picture seven speakers around you and four overhead. The “.1” in 7.1.4 is a separate channel for low-frequency effects, like the rumble of thunder."
                + "\n\nWatch the meters when a drum hits. The bar jumps up and falls back, while the dot holds the peak for a moment. The glow shows the average level of that channel."
                + "\n\nTap 7.1.4 to fold the map away and give the EQ more room.");

        LinearLayout about = section(body, "ABOUT");
        LinearLayout versionRow = new LinearLayout(this);
        versionRow.setOrientation(LinearLayout.HORIZONTAL);
        versionRow.setGravity(Gravity.CENTER_VERTICAL);
        versionRow.setMinimumHeight(dp(52));
        versionRow.setPadding(dp(18), dp(12), dp(18), dp(12));
        TextView versionKey = new TextView(this);
        versionKey.setText("Version");
        versionKey.setTextSize(TYPE_ITEM);
        versionKey.setTextColor(WHITE);
        versionRow.addView(versionKey, new LinearLayout.LayoutParams(0, -2, 1));
        TextView version = new TextView(this);
        version.setText(versionLabel());
        version.setTextSize(TYPE_CAPTION);
        version.setTextColor(MUTED);
        versionRow.addView(version, new LinearLayout.LayoutParams(-2, -2));
        about.addView(versionRow, -1, -2);

        insetDivider(about);

        linkRow(about, "Source code", REPO_LABEL, true, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)));
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show();
            }
        });
        insetDivider(about);

        linkRow(about, "Open source licenses", "Mozilla Public License 2.0", false,
                v -> showLicenses());
        insetDivider(about);

        diagRow = new LinearLayout(this);
        diagRow.setOrientation(LinearLayout.HORIZONTAL);
        diagRow.setGravity(Gravity.CENTER_VERTICAL);
        diagRow.setMinimumHeight(dp(52));
        diagRow.setPadding(dp(18), dp(12), dp(18), dp(12));
        diagRow.setBackground(rowRipple());
        diagRow.setClickable(true);
        diagRow.setFocusable(true);
        diagRow.setOnClickListener(v -> {
            diagExpanded = !diagExpanded;
            showDiagnostics(true);
        });
        TextView diagLabel = new TextView(this);
        diagLabel.setText("Diagnostics");
        diagLabel.setTextSize(TYPE_ITEM);
        diagLabel.setTextColor(WHITE);
        diagRow.addView(diagLabel, new LinearLayout.LayoutParams(0, -2, 1));
        diagChevron = new ImageView(this);
        diagChevron.setImageResource(drawable("studio_chevron"));
        diagChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams dclp = new LinearLayout.LayoutParams(dp(20), dp(20));
        dclp.leftMargin = dp(12);
        diagRow.addView(diagChevron, dclp);
        about.addView(diagRow, -1, -2);

        diagPanel = new LinearLayout(this);
        diagPanel.setOrientation(LinearLayout.VERTICAL);
        diagPanel.setVisibility(View.GONE);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(INK);
        panelBg.setCornerRadius(dp(10));
        panelBg.setStroke(dp(1), DIVIDER);
        diagPanel.setBackground(panelBg);
        diagPanel.setPadding(dp(14), dp(4), dp(14), dp(4));
        diagDecoder = aboutRow(diagPanel, "Atmos decoder", true);
        diagSpatial = aboutRow(diagPanel, "Spatializer", true);
        diagEq = aboutRow(diagPanel, "Equalizer", true);
        diagStream = aboutRow(diagPanel, "Active stream", true);
        diagRoute = aboutRow(diagPanel, "Output route", false);
        LinearLayout.LayoutParams dplp = new LinearLayout.LayoutParams(-1, -2);
        dplp.setMargins(dp(18), dp(2), dp(18), dp(14));
        about.addView(diagPanel, dplp);

        View aboutBottom = new View(this);
        aboutBottom.setBackgroundColor(DIVIDER);
        body.addView(aboutBottom, -1, dp(1));

        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL));
        setContentView(scroll);
        activities.add(this);
        showDiagnostics(false);
        updateState();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("diagExpanded", diagExpanded);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        boolean exempt = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        boolean restricted = getSystemService(ActivityManager.class).isBackgroundRestricted();
        batteryDetail.setText((exempt ? "Off" : "On") + (restricted ? " · Background activity restricted"
                : exempt ? " · Check ColorOS background settings" : " · How to turn it off for Studio"));
        batteryDetail.setTextColor(exempt && !restricted ? MUTED : COPPER);
        OutputSettings.refresh(this);
        updateState();
        if (Monitor.statusNotification(this) && Monitor.notificationGranted(this)) {
            Monitor.refreshNotification();
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            Monitor.setStatusNotification(this, granted);
            if (!granted && !shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)) {
                Toast.makeText(this, "Enable notifications in Android settings", Toast.LENGTH_SHORT).show();
            }
            updateState();
        }
    }

    private void openNotificationSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (ActivityNotFoundException ignored) {
            Toast.makeText(this, "Notification settings unavailable", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onDestroy() {
        if (helpDialog != null) helpDialog.dismiss();
        activities.remove(this);
        super.onDestroy();
    }

    private void updateState() {
        boolean managing = Monitor.manageSystemAudio(this);
        boolean wantNotif = Monitor.statusNotification(this);
        boolean granted = Monitor.notificationGranted(this);
        int id = Monitor.state();
        updatingSwitches = true;
        try {
            if (manage.isChecked() != managing) manage.setChecked(managing);
            lowPowerSwitch.setChecked(Studio.lowPower(this));
            boolean showChecked = wantNotif && granted;
            if (notifySwitch.isChecked() != showChecked) notifySwitch.setChecked(showChecked);
        } finally {
            updatingSwitches = false;
        }
        if (managing && id == Monitor.DENIED) {
            String text = "KernelSU access required";
            if (!text.contentEquals(detail.getText())) detail.setText(text);
            detail.setVisibility(View.VISIBLE);
        } else {
            detail.setVisibility(View.GONE);
        }

        String notifText = null;
        if (wantNotif && !granted) {
            notifText = "Notifications blocked · Tap to open Android settings";
        } else if (!wantNotif && granted) {
            notifText = "Disable in Android notifications to hide now";
        }
        if (notifText != null) {
            if (!notifText.contentEquals(notifyDetail.getText())) notifyDetail.setText(notifText);
            notifyDetail.setOnClickListener(v -> openNotificationSettings());
            notifyDetail.setClickable(true);
            notifyDetail.setFocusable(true);
            notifyDetail.setVisibility(View.VISIBLE);
        } else {
            notifyDetail.setOnClickListener(null);
            notifyDetail.setClickable(false);
            notifyDetail.setFocusable(false);
            notifyDetail.setVisibility(View.GONE);
        }

        if (diagExpanded) updateDiagnostics(id);
    }

    private void showDiagnostics(boolean animate) {
        diagRow.setContentDescription("Diagnostics");
        diagRow.setStateDescription(diagExpanded ? "Expanded" : "Collapsed");
        diagChevron.animate().cancel();
        float target = diagExpanded ? 180f : 0f;
        if (animate && Studio.motionEnabled(this)) {
            diagChevron.animate().rotation(target).setDuration(220).setInterpolator(ease()).start();
        } else {
            diagChevron.setRotation(target);
        }
        diagPanel.animate().cancel();
        if (diagExpanded) {
            updateDiagnostics(Monitor.state());
            diagPanel.setVisibility(View.VISIBLE);
            if (animate && Studio.motionEnabled(this)) {
                diagPanel.setAlpha(0f);
                diagPanel.animate().alpha(1f).setDuration(200).setInterpolator(ease()).start();
            } else {
                diagPanel.setAlpha(1f);
            }
        } else {
            diagPanel.setAlpha(1f);
            diagPanel.setVisibility(View.GONE);
        }
    }

    private void updateDiagnostics(int monitorState) {
        if (diagDecoder == null) return;
        String decoder = atmosDecoderName();
        diagDecoder.setText(decoder != null ? decoder : "Unavailable");
        diagSpatial.setText(spatializerSummary());
        String engine = DedicatedEffect.displayImplementor(DedicatedEffect.implementor());
        diagEq.setText(engine != null ? engine : DedicatedEffect.available() ? "Ready" : "Unavailable");
        String stream;
        if (monitorState > 0) {
            if (Monitor.channels() == ChannelMix.CHANNELS) {
                String codec = Monitor.codec();
                stream = "7.1.4" + (codec.isEmpty() ? "" : "  ·  " + codec);
            } else {
                stream = Monitor.upmixActive() ? "Stereo  ·  Upmixed to 5.1.2"
                        : "Stereo" + (Monitor.txActive() ? "  ·  Dolby Mobile" : "")
                        + (Monitor.mobileIeqActive() ? "  ·  IEQ" : "");
            }
        } else {
            stream = "Idle";
        }
        diagStream.setText(stream);
        diagRoute.setText(OutputSettings.label() + " (type " + OutputSettings.deviceType() + ")");
    }

    private static String atmosDecoderName() {
        try {
            String fallback = null;
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if ("audio/eac3-joc".equalsIgnoreCase(type)) {
                        String name = info.getName();
                        if ("c2.dolby.eac3.decoder.eac3-joc".equals(name)) return name;
                        if (fallback == null) fallback = name;
                    }
                }
            }
            return fallback;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String spatializerSummary() {
        if (!SpatialProfile.available()) return "Unavailable";
        try {
            AudioManager am = getSystemService(AudioManager.class);
            if (am == null) return "Dolby 7.1.4";
            Spatializer sp = am.getSpatializer();
            if (sp == null) return "Dolby 7.1.4";
            String state = !sp.isAvailable() ? "Unavailable" : sp.isEnabled() ? "Enabled" : "Off";
            return "Dolby 7.1.4  ·  " + state;
        } catch (RuntimeException ignored) {
            return "Dolby 7.1.4";
        }
    }

    private LinearLayout section(LinearLayout body, String title) {
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextSize(TYPE_OVERLINE);
        heading.setTextColor(MUTED);
        heading.setLetterSpacing(.14f);
        heading.setPadding(dp(18), dp(24), dp(18), dp(8));
        heading.setAccessibilityHeading(true);
        body.addView(heading, -1, -2);
        View rule = new View(this);
        rule.setBackgroundColor(DIVIDER);
        body.addView(rule, -1, dp(1));
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackgroundColor(PANE);
        body.addView(group, -1, -2);
        return group;
    }

    private void topic(LinearLayout group, String title, String subtitle, String text) {
        if (group.getChildCount() > 0) insetDivider(group);
        linkRow(group, title, subtitle, false, v -> showTopic(title, text));
    }

    private TextView linkRow(LinearLayout group, String title, String subtitle, boolean external,
                         View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(18), dp(10), dp(18), dp(10));
        row.setBackground(rowRipple());
        row.setFocusable(true);
        if (subtitle == null) row.setScreenReaderFocusable(true);
        else row.setContentDescription(title + ", " + subtitle);
        row.setOnClickListener(click);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(TYPE_ITEM);
        name.setTextColor(WHITE);
        labels.addView(name, -1, -2);
        TextView hint = new TextView(this);
        hint.setText(subtitle);
        hint.setTextSize(TYPE_CAPTION);
        hint.setTextColor(MUTED);
        hint.setPadding(0, dp(2), dp(12), 0);
        if (REPO_LABEL.equals(subtitle)) {
            hint.setSingleLine();
            hint.setEllipsize(TextUtils.TruncateAt.END);
        }
        labels.addView(hint, -1, -2);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(drawable(external ? "studio_external" : "studio_chevron"));
        if (!external) arrow.setRotation(-90);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow, dp(20), dp(20));
        group.addView(row, -1, -2);
        return hint;
    }

    private String licenseAsset(String name) throws IOException {
        try (InputStream input = getAssets().open(name)) {
            // Reflow hard-wrapped paragraphs and ASCII borders for narrow screens.
            // Keep the original files in the APK for offline redistribution.
            return new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^\\*+ *| *\\*+$", "")
                    .replaceAll("(?m)^[-=]{3,}$", "")
                    .replaceAll("(?<=\\S)\\n *(?=\\S)", " ")
                    .replaceAll("\\n{3,}", "\n\n");
        }
    }

    private void showLicenses() {
        try {
            showTopic("Open source licenses", licenseAsset("NOTICE.md") + "\n" + licenseAsset("LICENSE"));
        } catch (IOException e) {
            Toast.makeText(this, "Couldn’t open the license. See Source code in About.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showTopic(String title, String text) {
        showTopic(title, text, false);
    }

    private void openBatterySettings(boolean optimization) {
        Intent intent = optimization ? new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, optimization ? "Search phone settings for “Battery optimization”"
                    : "Long press Studio’s icon and choose App info", Toast.LENGTH_LONG).show();
        }
    }

    private void showTopic(String title, String text, boolean battery) {
        if (helpDialog != null) helpDialog.dismiss();
        Dialog dialog = new Dialog(this);
        helpDialog = dialog;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextSize(Studio.TYPE_TITLE);
        heading.setTextColor(WHITE);
        heading.setTypeface(medium());
        heading.setLetterSpacing(-.02f);
        heading.setAccessibilityHeading(true);
        heading.setPadding(dp(6), 0, 0, 0);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = new Button(this);
        close.setText("×");
        close.setTextSize(23);
        close.setTextColor(COPPER);
        close.setPadding(0, 0, 0, 0);
        close.setBackground(rowRipple());
        close.setContentDescription("Close");
        close.setTooltipText("Close");
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, dp(44), dp(44));
        card.addView(header, -1, -2);
        ScrollView scroll = new ScrollView(this);
        TextView explanation = new TextView(this);
        explanation.setText(text);
        explanation.setTextSize(TYPE_ITEM);
        explanation.setTextColor(WHITE);
        explanation.setLineSpacing(dp(3), 1f);
        explanation.setPadding(dp(6), dp(8), dp(6), dp(12));
        if (battery) {
            LinearLayout steps = new LinearLayout(this);
            steps.setOrientation(LinearLayout.VERTICAL);
            steps.addView(explanation, -1, -2);
            insetDivider(steps);
            linkRow(steps, "Battery settings", "Find Studio under All apps. Choose Don’t optimize or tap "
                    + "Allow background usage → Unrestricted.",
                    true, v -> openBatterySettings(true));
            insetDivider(steps);
            linkRow(steps, "Studio app info", "Open Battery usage and turn on Allow background activity.",
                    true, v -> openBatterySettings(false));
            scroll.addView(steps, -1, -2);
        } else {
            scroll.addView(explanation, -1, -2);
        }
        card.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        dialog.setContentView(card);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(PANE);
        surface.setCornerRadius(dp(15));
        surface.setStroke(dp(1), Studio.BORDER);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(surface);
        window.setElevation(dp(12));
        window.setLayout(Math.min(dp(388), getWindow().getDecorView().getWidth() - dp(28)), -2);
        dialog.setOnDismissListener(d -> {
            if (helpDialog == d) helpDialog = null;
        });
        dialog.show();
    }

    private static RippleDrawable rowRipple() {
        return new RippleDrawable(ColorStateList.valueOf(0x26d39960), null,
                new ColorDrawable(0xffffffff));
    }

    private void switchDivider(LinearLayout parent) {
        View rule = new View(this);
        rule.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.topMargin = lp.bottomMargin = dp(4);
        parent.addView(rule, lp);
    }

    private void insetDivider(LinearLayout parent) {
        View rule = new View(this);
        rule.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.leftMargin = dp(18);
        parent.addView(rule, lp);
    }

    private TextView aboutRow(LinearLayout parent, String label, boolean divide) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(36));
        TextView key = new TextView(this);
        key.setText(label);
        key.setTextSize(TYPE_CAPTION);
        key.setTextColor(MUTED);
        row.addView(key, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = new TextView(this);
        value.setTextSize(TYPE_CAPTION);
        value.setTextColor(SECONDARY);
        value.setSingleLine();
        value.setEllipsize(TextUtils.TruncateAt.END);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
        vlp.leftMargin = dp(12);
        row.addView(value, vlp);
        parent.addView(row, -1, -2);
        if (divide) {
            View rule = new View(this);
            rule.setBackgroundColor(0xff2a2724);
            parent.addView(rule, -1, dp(1));
        }
        return value;
    }

    private String versionLabel() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName + " (" + info.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException ignored) {
            return "";
        }
    }

    private int drawable(String name) {
        return getResources().getIdentifier(name, "drawable", getPackageName());
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
}
