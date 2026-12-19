package local.audio.atmos;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

import static local.audio.atmos.Studio.COPPER;
import static local.audio.atmos.Studio.INK;
import static local.audio.atmos.Studio.MUTED;
import static local.audio.atmos.Studio.PANE;
import static local.audio.atmos.Studio.WHITE;

public final class SettingsActivity extends Activity {
    private static final Set<SettingsActivity> activities = new HashSet<>();
    private Switch manage;
    private TextView detail;

    static void refresh() {
        for (SettingsActivity activity : activities) activity.updateState();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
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
        title.setTextSize(23);
        title.setTextColor(WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(-.035f);
        title.setPadding(dp(8), 0, 0, 0);
        title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(header, -1, -2);

        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackgroundColor(PANE);
        group.setPadding(dp(18), dp(10), dp(18), dp(12));

        manage = new Switch(this);
        String name = "Manage system audio";
        String subtitle = "Keep Spatial Audio on and OReality off";
        SpannableString text = new SpannableString(name + "\n" + subtitle);
        text.setSpan(new ForegroundColorSpan(MUTED), name.length() + 1, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new RelativeSizeSpan(12f / 14), name.length() + 1, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        manage.setSingleLine(false);
        manage.setText(text);
        manage.setTextColor(WHITE);
        manage.setTextSize(15);
        manage.setMinHeight(dp(56));
        manage.setSwitchPadding(dp(12));
        manage.setThumbTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {}
        }, new int[]{COPPER, MUTED}));
        manage.setTrackTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {}
        }, new int[]{0xff795638, 0xff504b46}));
        manage.setChecked(Monitor.manageSystemAudio(this));
        manage.setOnCheckedChangeListener((button, checked) -> {
            if (checked == Monitor.manageSystemAudio(this)) return;
            Monitor.setManageSystemAudio(this, checked);
            if (!checked && !Monitor.anyEnabled(this)) Monitor.stop(this);
            updateState();
            Panel.refresh();
        });
        group.addView(manage, -1, -2);

        detail = new TextView(this);
        detail.setTextSize(12);
        detail.setTextColor(MUTED);
        detail.setPadding(0, dp(2), 0, dp(4));
        detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        group.addView(detail, -1, -2);
        body.addView(group, -1, -2);

        View divider = new View(this);
        divider.setBackgroundColor(0xff2c2723);
        body.addView(divider, -1, dp(1));

        Button open = new Button(this);
        open.setText("Open ColorOS sound effects");
        open.setTextSize(14);
        open.setTextColor(COPPER);
        open.setAllCaps(false);
        open.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        open.setPadding(dp(18), dp(14), dp(18), dp(14));
        open.setMinHeight(dp(52));
        open.setStateListAnimator(null);
        open.setBackgroundResource(drawable("mode_item"));
        open.setOnClickListener(v -> Monitor.openColorOsSoundEffects(this,
                () -> Toast.makeText(this, "Sound effects settings unavailable", Toast.LENGTH_SHORT).show()));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
        olp.topMargin = dp(12);
        body.addView(open, olp);

        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL));
        setContentView(scroll);
        activities.add(this);
        updateState();
    }

    @Override protected void onResume() {
        super.onResume();
        OutputSettings.refresh(this);
        updateState();
    }

    @Override protected void onDestroy() {
        activities.remove(this);
        super.onDestroy();
    }

    private void updateState() {
        boolean managing = Monitor.manageSystemAudio(this);
        int id = Monitor.state();
        if (manage.isChecked() != managing) manage.setChecked(managing);
        String text;
        if (!managing) text = "Off";
        else if (id == Monitor.DENIED) text = "KernelSU access required";
        else if (id == Monitor.CHECKING) text = "Starting…";
        else text = "Active · " + OutputSettings.label();
        if (!text.contentEquals(detail.getText())) detail.setText(text);
    }

    private int drawable(String name) {
        return getResources().getIdentifier(name, "drawable", getPackageName());
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
}
