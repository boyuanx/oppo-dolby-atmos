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
    private final AudioDeviceCallback routes = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { routeChanged(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { routeChanged(); }
    };

    private void routeChanged() {
        generation++;
        schedule(0);
    }

    private int generation, channels, startRetries, overlapRetries, drainingBtRetries;
    private boolean busy, pending;
    private String player = PLAYER;
    // Access only on worker. No APK-side effect is ever created.
    private RootBridge bridge;

    private String codec = "";
    private int sentProfile = SpatialProfile.UNSET;
    static int sentProfile() { return running == null ? SpatialProfile.UNSET : running.sentProfile; }

    private static SharedPreferences migrateToggles(SharedPreferences prefs) {
        if (!prefs.getBoolean("spatialToggles", false)) {
            int legacy = prefs.getInt("spatialProfile", SpatialProfile.UNSET);
            boolean surround = legacy == 1;
            boolean leveler = legacy == 2 || legacy == 3;
            boolean ieq = legacy == 2;
            prefs.edit()
                    .putBoolean("spatialToggles", true)
                    .putBoolean("spatialSurround", surround)
                    .putBoolean("spatialLeveler", leveler)
                    .putBoolean("spatialIeq", ieq)
                    .remove("spatialProfile")
                    .apply();
        }
        return prefs;
    }

    static boolean surroundBoost(Context context) {
        return migrateToggles(global(context)).getBoolean("spatialSurround", false);
    }

    static void setSurroundBoost(Context context, boolean enabled) {
        SharedPreferences prefs = migrateToggles(global(context));
        if (prefs.getBoolean("spatialSurround", false) == enabled) return;
        prefs.edit().putBoolean("spatialSurround", enabled).apply();
        refreshProfile();
    }

    static boolean volumeLeveler(Context context) {
        return migrateToggles(global(context)).getBoolean("spatialLeveler", false);
    }

    static void setVolumeLeveler(Context context, boolean enabled) {
        SharedPreferences prefs = migrateToggles(global(context));
        if (prefs.getBoolean("spatialLeveler", false) == enabled) return;
        prefs.edit().putBoolean("spatialLeveler", enabled).apply();
        refreshProfile();
    }

    static boolean intelligentEq(Context context) {
        return migrateToggles(global(context)).getBoolean("spatialIeq", false);
    }

    static void setIntelligentEq(Context context, boolean enabled) {
        SharedPreferences prefs = migrateToggles(global(context));
        if (prefs.getBoolean("spatialIeq", false) == enabled) return;
        prefs.edit().putBoolean("spatialIeq", enabled).apply();
        refreshProfile();
    }

    static int profile(Context context) {
        SharedPreferences prefs = migrateToggles(global(context));
        return SpatialProfile.encode(
                prefs.getBoolean("spatialSurround", false),
                prefs.getBoolean("spatialLeveler", false),
                prefs.getBoolean("spatialIeq", false));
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
    private volatile boolean lastManaged;

    static SharedPreferences studioSettings(Context context) {
        return context.getSharedPreferences("studio_settings", Context.MODE_PRIVATE);
    }

    static void openColorOsSoundEffects(Context context, Runnable onFailure) {
        String apk = context.getPackageCodePath();
        Handler main = new Handler(Looper.getMainLooper());
        worker.execute(() -> {
            boolean ok = false;
            Monitor m = running;
            if (m != null && m.bridge != null) {
                try {
                    ok = m.bridge.openSoundEffects();
                } catch (IOException | RuntimeException e) {
                    m.disconnect();
                }
            } else {
                try (RootBridge temp = RootBridge.launch(apk)) {
                    ok = temp.openSoundEffects();
                } catch (IOException | RuntimeException ignored) { }
            }
            if (!ok) main.post(onFailure);
        });
    }

    static boolean manageSystemAudio(Context context) {
        return studioSettings(context).getBoolean("manageSystemAudio", false);
    }

    static void setManageSystemAudio(Context context, boolean enabled) {
        studioSettings(context).edit().putBoolean("manageSystemAudio", enabled).apply();
        Monitor m = running;
        if (m != null) {
            m.generation++;
            if (m.status == DENIED) m.report(CHECKING, 0);
            m.schedule(0);
        } else if (enabled) {
            context.startForegroundService(new Intent(context, Monitor.class));
        }
    }

    static SharedPreferences global(Context context) {
        return OutputSettings.file(context, OutputSettings.bluetooth(), false);
    }

    static boolean spatial(Context context) {
        return global(context).getBoolean("spatialLayout", false);
    }

    static SharedPreferences prefs(Context context) {
        return bank(context, spatial(context));
    }

    static SharedPreferences bank(Context context, boolean spatial) {
        return bank(context, spatial, OutputSettings.bluetooth());
    }

    static SharedPreferences bank(Context context, boolean spatial, boolean bluetooth) {
        SharedPreferences stereo = OutputSettings.file(context, bluetooth, false);
        SharedPreferences atmos = OutputSettings.file(context, bluetooth, true);
        PresetLibrary.seedSpatial(stereo, atmos);
        return spatial ? atmos : stereo;
    }

    static boolean enabled(Context context) {
        return global(context).getBoolean("enabled", true);
    }

    static boolean anyEnabled(Context context) {
        return OutputSettings.file(context, false, false).getBoolean("enabled", true)
                || OutputSettings.file(context, true, false).getBoolean("enabled", true)
                || manageSystemAudio(context);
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
        OutputSettings.refresh(this);
        running = this;
        getSystemService(AudioManager.class).registerAudioDeviceCallback(routes, handler);
        getSystemService(AudioManager.class).registerAudioPlaybackCallback(callback, handler);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!anyEnabled(this)) {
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
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(routes);
        handler.removeCallbacksAndMessages(null);
        running = null;
        worker.execute(this::disconnect);
        super.onDestroy();
    }

    private void disconnect() {
        if (bridge != null) bridge.close();
        bridge = null;
        lastManaged = false;
    }

    private void schedule(long delay) {
        if (status == DENIED || (status == MISSING && delay > 0 && profile(this) < 0 && !manageSystemAudio(this))) return;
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
        if (running != this || status == DENIED || busy) return;
        if (OutputSettings.refresh(this)) {
            generation++;
            sentProfile = SpatialProfile.UNSET;
            Panel.refresh();
        }
        boolean manage = manageSystemAudio(this);
        if (!enabled(this)) {
            if (manage || lastManaged) {
                boolean keepManaging = manage;
                int token = generation;
                busy = true;
                worker.execute(() -> {
                    int next = 0;
                    try {
                        if (keepManaging) {
                            if (bridge == null) bridge = RootBridge.launch(getPackageCodePath());
                            bridge.profileOnly(SpatialProfile.UNSET, false, true);
                            lastManaged = true;
                        } else if (bridge != null) {
                            try {
                                bridge.profileOnly(SpatialProfile.UNSET, false, false);
                            } finally {
                                disconnect();
                            }
                        } else {
                            lastManaged = false;
                        }
                    } catch (IOException | RuntimeException denied) {
                        disconnect();
                        if (keepManaging) next = DENIED;
                    }
                    final int state = next;
                    handler.post(() -> {
                        busy = false;
                        if (running != this) return;
                        if (state == DENIED || token == generation) report(state, 0);
                        boolean rerun = token != generation || pending;
                        pending = false;
                        if (rerun) schedule(0);
                        else if (keepManaging && state != DENIED) schedule(5000);
                        else if (anyEnabled(this) && state != DENIED) schedule(2000);
                    });
                });
                return;
            }
            worker.execute(this::disconnect);
            report(0, 0);
            if (anyEnabled(this)) schedule(2000);
            return;
        }
        busy = true;
        int token = generation, requested = direct;
        boolean outputBluetooth = OutputSettings.bluetooth();
        String target = player;
        CurveSettings stereo = new CurveSettings(bank(this, false));
        boolean ieq = requested == 0 && intelligentEq(this);
        CurveSettings atmos = ieq
                ? new CurveSettings(new int[10], 0, new ChannelMix(10).encode())
                : new CurveSettings(bank(this, true));
        // A failed single-track probe must not reintroduce speaker widening.
        int wirelessWidth = outputBluetooth ? bluetoothWidth(global(this)) : 0;
        int width = outputBluetooth ? wirelessWidth : txValue(this, "txWidth");
        int bass = txValue(this, "txBass");
        boolean lfe = !outputBluetooth && includeLfe(this);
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
                        ? bridge.sync(uid, requested, stereo, atmos, width, wirelessWidth, bass, profile, lfe, manage)
                        : bridge.profileOnly(profile, lfe, manage);
                lastManaged = manage;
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
                if (running != this) return;
                if (result == DENIED) {
                    report(DENIED, 0);
                    pending = false;
                    return;
                }
                if (!enabled(this) || outputBluetooth != OutputSettings.bluetooth()) {
                    overlapRetries = drainingBtRetries = 0;
                    pending = false;
                    schedule(0);
                    return;
                }
                // The spatializer can wake just after the insert's initial wait.
                // Recheck twice before normal backoff. RootEngine still rejects a
                // matching standby mixer without allocating another effect.
                if (result != CHECKING) startRetries = 0;
                boolean quickRetry = result == CHECKING && startRetries < 2;
                if (quickRetry) startRetries++;
                if (result != Players.MULTIPLE) overlapRetries = 0;
                boolean overlapRetry = result == Players.MULTIPLE && overlapRetries < 5;
                if (overlapRetry) overlapRetries++;
                boolean btMissing = result > 0 && requested == 0 && outputBluetooth && !wireless;
                if (!btMissing) drainingBtRetries = 0;
                boolean drainingBtRetry = btMissing && drainingBtRetries < 5;
                if (drainingBtRetry) drainingBtRetries++;
                int display = (result == CHECKING && !quickRetry) ? FAILED
                        : overlapRetry ? CHECKING : result;
                if (token == generation) report(display, layout, activeCodec, tx, canAdjust, wireless, profileResult);
                if (token != generation || (pending && (result != MISSING || profile >= 0 || manage))) schedule(0);
                else if (quickRetry) schedule(80);
                else if (overlapRetry) schedule(180);
                else if (drainingBtRetry) schedule(250);
                else if (result != MISSING && (result != 0 || getSystemService(AudioManager.class).isMusicActive()))
                    schedule(result < 0 ? 2500 : 1500);
                else if (manage) schedule(5000);
                else if (profile >= 0) schedule(30000);
                pending = false;
            });
        });
    }

    private void report(int value, int count) {
        report(value, count, "", false, false, false, SpatialProfile.UNSET);
    }

    private void report(int value, int count, String format, boolean tx, boolean canAdjust, boolean wireless, int profileResult) {
        // The new output may have a different last editor even with the same session.
        boolean layoutChanged = value > 0 && (count == 2 || count == ChannelMix.CHANNELS)
                && spatial(this) != (count == ChannelMix.CHANNELS);
        if (!layoutChanged && bluetooth == wireless && status == value && channels == count && activeTx == tx
                && adjustable == canAdjust && codec.equals(format) && sentProfile == profileResult) return;
        sentProfile = profileResult;
        if (layoutChanged)
            global(this).edit().putBoolean("spatialLayout", count == ChannelMix.CHANNELS).apply();
        adjustable = canAdjust;
        bluetooth = wireless;
        activeTx = tx;
        codec = format;
        status = value;
        channels = count;
        Panel.refresh();
        SettingsActivity.refresh();
    }
}
