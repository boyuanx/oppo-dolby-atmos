package local.audio.atmos;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.*;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** UI lifecycle on main, one serialized private connection to the root owner. */
public final class Monitor extends Service {
    static final String PLAYER = "com.apple.android.music";
    static final int NO_ENGINE = -7;
    static final int CHECKING = -4, MISSING = -3, FAILED = -5, DENIED = -6;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static Monitor running;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::scan;
    private final AudioManager.AudioPlaybackCallback callback = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
            schedule(0);
        }
    };
    private int generation, channels;
    private boolean busy, pending;
    private String player = PLAYER;
    // Access only on worker. No APK-side effect is ever created.
    private RootBridge bridge;

    private String codec = "";
    private int sentProfile = SpatialProfile.UNSET;
    static int sentProfile() { return running == null ? SpatialProfile.UNSET : running.sentProfile; }
    static int profile(Context context) {
        int value = global(context).getInt("spatialProfile", SpatialProfile.UNSET);
        return SpatialProfile.valid(value) ? value : SpatialProfile.UNSET;
    }

    static void selectProfile(Context context, int value) {
        if (value != SpatialProfile.UNSET && !SpatialProfile.valid(value)) return;
        global(context).edit().putInt("spatialProfile", value).apply();
        refreshProfile();
    }

    static boolean includeLfe(Context context) {
        return global(context).getBoolean("includeLfe", false);
    }

    static void includeLfe(Context context, boolean enabled) {
        global(context).edit().putBoolean("includeLfe", enabled).apply();
        refreshProfile();
    }

    private static void refreshProfile() {
        if (running != null) {
            running.sentProfile = SpatialProfile.UNSET;
            running.generation++;
            running.schedule(0);
        }
    }

    private boolean adjustable;
    static boolean txAdjustable() {
        return running != null && running.status > 0 && running.channels == 2 && running.adjustable;
    }
    private boolean activeTx, bluetooth;
    static boolean bluetooth() { return running != null && running.status > 0 && running.bluetooth; }
    static boolean txActive() { return txAdjustable() && running.activeTx; }

    // Read legacy preset defaults only until the first manual adjustment.
    private static final int[] LEGACY_WIDTH = {1, 2, 3, 1, 2, 0, 2};
    private static final int[] LEGACY_BASS = {1, 2, 2, 2, 3, 1, 2};

    static int txValue(Context context, String key) {
        SharedPreferences settings = global(context);
        int fallback = 0;
        if (settings.contains("txPreset")) {
            int preset = settings.getInt("txPreset", -1);
            if (preset < 0 || preset >= LEGACY_WIDTH.length) return 0;
            fallback = ("txWidth".equals(key) ? LEGACY_WIDTH : LEGACY_BASS)[preset];
        }
        int value = settings.getInt(key, -1);
        return value >= 0 && value <= 3 ? value : fallback;
    }

    static int bluetoothWidth(SharedPreferences settings) {
        int value = settings.getInt("txBluetoothWidth", 0);
        return value >= 0 && value <= 3 ? value : 0;
    }

    static String codec() { return running == null ? "" : running.codec; }

    static int channels() { return running == null ? 0 : running.channels; }

    static boolean authorized(String caller, int session) {
        return running != null && session > 0 && running.direct == session &&
                caller != null && caller.equals(running.player);
    }

    static void changeMode(Context context, boolean advanced, boolean pro) {
        prefs(context).edit().putBoolean("advanced", advanced).putBoolean("pro", pro).apply();
        Monitor m = running;
        if (m == null || m.status == DENIED) return;
        m.generation++;
        m.schedule(0);
    }

    private int direct;
    private int status = CHECKING;

    static SharedPreferences global(Context context) {
        return context.getSharedPreferences("equalizer", MODE_PRIVATE);
    }

    static boolean spatial(Context context) {
        return global(context).getBoolean("spatialLayout", false);
    }

    static SharedPreferences prefs(Context context) {
        return bank(context, spatial(context));
    }

    static SharedPreferences bank(Context context, boolean spatial) {
        SharedPreferences stereo = global(context);
        SharedPreferences atmos = context.getSharedPreferences("equalizer714", MODE_PRIVATE);
        PresetLibrary.seedSpatial(stereo, atmos);
        return spatial ? atmos : stereo;
    }

    static boolean enabled(Context context) {
        return global(context).getBoolean("enabled", true);
    }

    static int state() {
        return running == null ? CHECKING : running.status;
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, Monitor.class));
    }

    static void ended(int id) {
        Monitor m = running;
        if (m == null || id <= 0) return;
        if (id == m.direct) {
            m.direct = 0;
            m.player = PLAYER;
        }
        if (m.status != DENIED) m.schedule(100);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("eq", "Equalizer", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Panel.class),
                PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "eq")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Atmos EQ").setContentText("Following playback · Tap to adjust")
                .setOngoing(true).setContentIntent(open).build());
        running = this;
        getSystemService(AudioManager.class).registerAudioPlaybackCallback(callback, handler);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!enabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        generation++;
        direct = intent == null ? 0 : intent.getIntExtra("direct", 0);
        player = direct > 0 ? intent.getStringExtra("caller") : PLAYER;
        if (status == DENIED) report(CHECKING, 0);
        schedule(0);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        getSystemService(AudioManager.class).unregisterAudioPlaybackCallback(callback);
        handler.removeCallbacksAndMessages(null);
        running = null;
        worker.execute(this::disconnect);
        super.onDestroy();
    }

    private void disconnect() {
        if (bridge != null) bridge.close();
        bridge = null;
    }

    private void schedule(long delay) {
        if (status == DENIED || (status == MISSING && delay > 0 && profile(this) < 0)) return;
        if (busy) {
            pending = true;
            return;
        }
        handler.removeCallbacks(refresh);
        handler.postDelayed(refresh, delay);
    }

    static void update() {
        Monitor m = running;
        if (m != null && m.status != MISSING) m.schedule(45);
    }

    private void scan() {
        if (running != this || !enabled(this) || status == DENIED || busy) return;
        busy = true;
        int token = generation, requested = direct;
        String target = player;
        CurveSettings stereo = new CurveSettings(bank(this, false));
        CurveSettings atmos = new CurveSettings(bank(this, true));
        int width = txValue(this, "txWidth");
        int wirelessWidth = bluetoothWidth(global(this));
        int bass = txValue(this, "txBass");
        boolean lfe = includeLfe(this);
        int profile = requested == 0 ? profile(this) : SpatialProfile.UNSET;
        worker.execute(() -> {
            int next, count = 0, sent = SpatialProfile.UNSET;
            boolean supported = false, applied = false, bt = false;
            String format = "";
            try {
                if (bridge == null) bridge = RootBridge.launch(getPackageCodePath());
                int uid = -1;
                if (target != null) {
                    try {
                        uid = getPackageManager().getPackageUid(target, 0);
                    } catch (PackageManager.NameNotFoundException missing) {
                        // The global profile remains available without a session EQ owner.
                    }
                }
                RootBridge.Reply response = uid >= 10000
                        ? bridge.sync(uid, requested, stereo, atmos, width, wirelessWidth, bass, profile, lfe)
                        : bridge.profileOnly(profile, lfe);
                sent = response.profile;
                next = response.status;
                count = response.channels;
                applied = response.txActive;
                supported = response.txAdjustable;
                bt = response.bluetooth;
                format = response.codec;
            } catch (IOException | RuntimeException denied) {
                disconnect();
                next = DENIED;
            }
            final int result = next, layout = count, profileResult = sent;
            final boolean canAdjust = supported, tx = applied, wireless = bt;
            final String activeCodec = format;
            handler.post(() -> {
                busy = false;
                if (running != this || !enabled(this)) return;
                if (result == DENIED || token == generation) report(result, layout, activeCodec, tx, canAdjust, wireless, profileResult);
                if (token != generation || (pending && (result != MISSING || profile >= 0))) schedule(0);
                else if (result != MISSING && (result != 0 || getSystemService(AudioManager.class).isMusicActive()))
                    schedule(result < 0 ? 2500 : 5000);
                else if (profile >= 0) schedule(30000);
                pending = false;
            });
        });
    }

    private void report(int value, int count) {
        report(value, count, "", false, false, false, SpatialProfile.UNSET);
    }

    private void report(int value, int count, String format, boolean tx, boolean canAdjust, boolean wireless, int profileResult) {
        if (bluetooth == wireless && status == value && channels == count && activeTx == tx
                && adjustable == canAdjust && codec.equals(format) && sentProfile == profileResult) return;
        sentProfile = profileResult;
        // Session gaps during skips must not switch the editor or overwrite its last layout.
        if (value > 0 && (count == 2 || count == ChannelMix.CHANNELS)
                && spatial(this) != (count == ChannelMix.CHANNELS))
            global(this).edit().putBoolean("spatialLayout", count == ChannelMix.CHANNELS).apply();
        adjustable = canAdjust;
        bluetooth = wireless;
        activeTx = tx;
        codec = format;
        status = value;
        channels = count;
        Panel.refresh();
    }
}
