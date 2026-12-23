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
import java.util.concurrent.atomic.AtomicBoolean;

/** UI lifecycle on main, one serialized private connection to the root owner. */
public final class Monitor extends Service {
    static final String PLAYER = "com.apple.android.music";
    static final int NO_ENGINE = -7;
    static final int CHECKING = -4, MISSING = -3, FAILED = -5, DENIED = -6;
    interface MeterListener {
        void onMeters(int blocks, byte[] rms, byte[] peak, boolean softwareVolume, short[] liveEq);
    }
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean meterPending = new AtomicBoolean();
    // Access only on worker.
    private static final byte[] meterScratch = new byte[SpatialProfile.METER_BYTES];
    private static final byte[] liveEqScratch = new byte[SpatialProfile.LIVE_EQ_METER_BYTES];
    private static volatile Monitor running;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::scan;
    private final Runnable notification = this::updateNotification;
    private final AudioManager.AudioPlaybackCallback callback = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
            scheduleEvent(0);
        }
    };
    private final AudioDeviceCallback routes = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { routeChanged(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { routeChanged(); }
    };

    private void routeChanged() {
        generation++;
        scans.routeChanged(SystemClock.uptimeMillis());
        schedule(0);
    }

    private final ScanSchedule scans = new ScanSchedule();
    private final HandshakeRetry handshake = new HandshakeRetry();
    private int generation, channels, startRetries, overlapRetries, drainingBtRetries;
    private int liveEqUnsupportedGeneration = -1;
    private long liveEqRetryAt;
    private boolean pendingExit;
    private String player = PLAYER;
    // Access only on worker. No APK-side effect is ever created.
    private RootBridge bridge;

    private String codec = "";
    private int sentProfile = SpatialProfile.UNSET;
    private String lastNotifTitle, lastNotifText;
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

    static final int OFF = 0, MOBILE = 1, UPMIX = 2;

    static int stereoEngine(Context context) {
        if (!OutputSettings.bluetooth()) return MOBILE;
        int mode = global(context).getInt("stereoEngine", MOBILE);
        return mode == OFF || mode == UPMIX ? mode : MOBILE;
    }

    static void stereoEngine(Context context, int mode) {
        if (!OutputSettings.bluetooth() || mode < OFF || mode > UPMIX || mode == stereoEngine(context)) return;
        global(context).edit().putInt("stereoEngine", mode).apply();
        refreshProfile();
    }

    static boolean upmixSelected(Context context) {
        return !spatial(context) && stereoEngine(context) == UPMIX;
    }

    static boolean mobileSelected(Context context) {
        return OutputSettings.bluetooth() && !spatial(context) && stereoEngine(context) == MOBILE;
    }

    static boolean mobileIeqActive() {
        Monitor m = running;
        return m != null && m.status > 0 && m.channels == 2 && m.bluetooth && m.direct == 0
                && mobileSelected(m) && intelligentEq(m) && m.sentProfile == SpatialProfile.IEQ;
    }

    static boolean upmixActive() {
        Monitor m = running;
        return m != null && m.status > 0 && m.channels == 2 && m.bluetooth && m.direct == 0
                && upmixSelected(m) && m.sentProfile == profile(m);
    }

    static int profile(SharedPreferences prefs, boolean upmix) {
        if (upmix) {
            int value = prefs.getInt("upmixProfile", 0);
            return SpatialProfile.valid(value) ? value : 0;
        }
        migrateToggles(prefs);
        return SpatialProfile.encode(
                prefs.getBoolean("spatialSurround", false),
                prefs.getBoolean("spatialLeveler", false),
                prefs.getBoolean("spatialIeq", false));
    }

    static int stereoRequest(SharedPreferences prefs, int engine) {
        int stereo = profile(prefs, true);
        if (engine == UPMIX) return stereo;
        if (engine == MOBILE && SpatialProfile.hasIeq(stereo)) return SpatialProfile.MOBILE_IEQ;
        return SpatialProfile.UNSET;
    }

    static int profile(Context context) {
        if (mobileSelected(context)) return profile(global(context), true) & SpatialProfile.IEQ;
        return profile(global(context), upmixSelected(context));
    }

    static boolean surroundBoost(Context context) {
        return SpatialProfile.hasSurround(profile(context));
    }

    static void setSurroundBoost(Context context, boolean enabled) {
        applyDolbyToggles(context, enabled, volumeLeveler(context), intelligentEq(context));
    }

    static boolean volumeLeveler(Context context) {
        return SpatialProfile.hasLeveler(profile(context));
    }

    static void setVolumeLeveler(Context context, boolean enabled) {
        applyDolbyToggles(context, surroundBoost(context), enabled, intelligentEq(context));
    }

    static boolean intelligentEq(Context context) {
        return SpatialProfile.hasIeq(profile(context));
    }

    static void setIntelligentEq(Context context, boolean enabled) {
        applyDolbyToggles(context, surroundBoost(context), volumeLeveler(context), enabled);
    }

    static void applyDolbyToggles(Context context, boolean surround, boolean leveler, boolean ieq) {
        SharedPreferences prefs = global(context);
        int value = SpatialProfile.encode(surround, leveler, ieq);
        if (profile(context) == value) return;
        if (upmixSelected(context) || mobileSelected(context)) {
            // Mobile shares the stereo IEQ bit, leaving the two upmix-only switches intact.
            if (mobileSelected(context))
                value = (profile(prefs, true) & ~SpatialProfile.IEQ) | (value & SpatialProfile.IEQ);
            prefs.edit().putInt("upmixProfile", value).apply();
        } else {
            prefs.edit()
                    .putBoolean("spatialSurround", surround)
                    .putBoolean("spatialLeveler", leveler)
                    .putBoolean("spatialIeq", ieq)
                    .apply();
        }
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
        refreshNotification();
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
        refreshNotification();
    }

    private int direct;
    private int status = CHECKING;
    private volatile boolean lastManaged;

    static SharedPreferences studioSettings(Context context) {
        return context.getSharedPreferences("studio_settings", Context.MODE_PRIVATE);
    }

    static boolean liveEqPossible() {
        Monitor m = running;
        // A module hot swap can leave the same output selected. The existing
        // visible-panel route check will retry without a new background timer.
        return m != null && (m.liveEqUnsupportedGeneration != m.generation
                || android.os.SystemClock.uptimeMillis() >= m.liveEqRetryAt);
    }

    static void pollMeters(int deviceType, String address, boolean meters, boolean liveEq,
                           MeterListener listener) {
        Monitor m = running;
        if (m == null || listener == null || (!meters && !liveEq)
                || !meterPending.compareAndSet(false, true)) return;
        String deviceAddress = address == null ? "" : address;
        int generation = m.generation;
        worker.execute(() -> {
            try {
                if (running != m) return;
                byte[] sample = liveEq ? liveEqScratch : meterScratch;
                int rc = m.bridge == null ? -1
                        : m.bridge.readMeters(deviceType, deviceAddress, meters, liveEq, sample);
                if (rc < 0 && !liveEq) return;
                boolean unsupported = liveEq && m.bridge != null && !m.bridge.liveEqSupported();
                int blocks = rc < 0 ? -1 : (sample[0] & 0xff)
                        | ((sample[1] & 0xff) << 8)
                        | ((sample[2] & 0xff) << 16)
                        | ((sample[3] & 0xff) << 24);
                boolean hasLevels = rc >= 0 && meters;
                byte[] rms = hasLevels ? java.util.Arrays.copyOfRange(sample, 4, 4 + ChannelMix.CHANNELS) : null;
                byte[] peak = hasLevels ? java.util.Arrays.copyOfRange(sample, 16, 16 + ChannelMix.CHANNELS) : null;
                short[] gains = liveEq && !unsupported && rc >= 0 ? SpatialProfile.liveEqGains(sample) : null;
                m.handler.post(() -> {
                    // The software volume flag belongs to the output that was polled.
                    if (running == m && deviceType == OutputSettings.deviceType()
                            && deviceAddress.equals(OutputSettings.deviceAddress())) {
                        boolean current = generation == m.generation;
                        if (current && unsupported) {
                            m.liveEqUnsupportedGeneration = generation;
                            m.liveEqRetryAt = android.os.SystemClock.uptimeMillis() + 30000;
                        }
                        listener.onMeters(blocks, rms, peak, rc == 1, current ? gains : null);
                    }
                });
            } catch (IOException e) {
                m.pipeFailed("Meter", e);
            } catch (RuntimeException ignored) { } finally {
                meterPending.set(false);
            }
        });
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
                } catch (IOException e) {
                    m.pipeFailed("Sound settings", e);
                } catch (RuntimeException e) {
                    if (!m.bridge.exited()) m.disconnect();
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
            m.scans.release();
            m.schedule(0);
            refreshNotification();
        } else if (enabled) {
            context.startForegroundService(new Intent(context, Monitor.class));
        }
    }

    static boolean statusNotification(Context context) {
        return studioSettings(context).getBoolean("statusNotification", false);
    }

    static boolean notificationGranted(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED
                && context.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void setStatusNotification(Context context, boolean enabled) {
        studioSettings(context).edit().putBoolean("statusNotification", enabled).apply();
        refreshNotification();
    }

    // Naming the preset reads the whole library. One queued update covers every edit before it runs.
    static void refreshNotification() {
        Monitor m = running;
        if (m != null && !m.handler.hasCallbacks(m.notification)) m.handler.postDelayed(m.notification, 250);
    }

    static String activePresetName(Context context, boolean spatial) {
        SharedPreferences p = bank(context, spatial);
        CurveSettings curve = new CurveSettings(p);
        try {
            String name = PresetLibrary.load(p).selected(p, curve.hz.length);
            if (name != null) return name;
        } catch (RuntimeException ignored) { }
        return curve.preset == 0 ? "Flat" : "Custom";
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
        } else if (id != m.status) {
            // Any app can send this broadcast. Only the session in use matters here.
            return;
        }
        m.scheduleEvent(100);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel("eq", "Status", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        OutputSettings.refresh(this);
        StatusNotification.Content initial = currentNotificationContent();
        lastNotifTitle = initial.title;
        lastNotifText = initial.text;
        startForeground(1, buildNotification(initial));
        running = this;
        getSystemService(AudioManager.class).registerAudioDeviceCallback(routes, handler);
        getSystemService(AudioManager.class).registerAudioPlaybackCallback(callback, handler);
    }

    private Notification buildNotification(StatusNotification.Content content) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, Panel.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        int icon = getResources().getIdentifier("studio_notify", "drawable", getPackageName());
        return new Notification.Builder(this, "eq")
                .setSmallIcon(icon != 0 ? icon : android.R.drawable.ic_media_play)
                .setColor(Studio.COPPER)
                .setContentTitle(content.title)
                .setContentText(content.text)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
    }

    private StatusNotification.Content currentNotificationContent() {
        if (!statusNotification(this)) {
            return new StatusNotification.Content("Studio", "Running in background");
        }
        boolean spatial = status > 0 ? channels == ChannelMix.CHANNELS : spatial(this);
        return StatusNotification.format(status, enabled(this), manageSystemAudio(this),
                channels, activeTx, surroundBoost(this), volumeLeveler(this),
                spatial ? intelligentEq(this) : upmixActive() && intelligentEq(this) || mobileIeqActive(),
                OutputSettings.label(), activePresetName(this, spatial), upmixActive());
    }

    private void updateNotification() {
        if (running != this) return;
        StatusNotification.Content c = currentNotificationContent();
        if (c.title.equals(lastNotifTitle) && c.text.equals(lastNotifText)) return;
        lastNotifTitle = c.title;
        lastNotifText = c.text;
        getSystemService(NotificationManager.class).notify(1, buildNotification(c));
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
        handshake.reset();
        scans.release();
        schedule(0);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = null;
        getSystemService(AudioManager.class).unregisterAudioPlaybackCallback(callback);
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(routes);
        handler.removeCallbacksAndMessages(null);
        worker.execute(this::disconnect);
        super.onDestroy();
    }

    private void watchHelper() {
        bridge.watchExit(handler::post, () -> {
            android.util.Log.i("AtmosMonitor", "Helper exit detected");
            requestRecoveryScan();
        });
    }

    private void pipeFailed(String operation, IOException failure) {
        android.util.Log.w("AtmosMonitor", operation + " pipe failed (" + failure.getClass().getSimpleName()
                + "), exited=" + bridge.exited());
        handler.post(this::requestRecoveryScan);
    }

    // A scan may already be queued behind the failed read. Only scanFailed
    // may disconnect the established bridge and arm recovery for that scan.
    private void requestRecoveryScan() {
        if (running != this || status == DENIED) return;
        pendingExit = true;
        schedule(0);
    }

    private void disconnect() {
        if (bridge != null) bridge.close();
        bridge = null;
        lastManaged = false;
    }

    // Only a previously working pipe earns a reconnect. A failed launch or
    // first exchange must not cause repeated background su requests.
    static boolean shouldReconnect(boolean established, Exception failure) {
        return established && failure instanceof IOException;
    }

    // A killed owner can leave an enabled insert with no client. AudioFlinger
    // may reject creation, then release the stale insert on the next attempt.
    static final class Recovery {
        private int generation, remaining, lastGeneration, lastPort;
        private InsertIdentity last;

        void remember(int token, int port, InsertIdentity insert) {
            lastPort = port;
            lastGeneration = token;
            last = insert;
        }

        InsertIdentity candidate(int token, int port) {
            if (port <= 0 || port != lastPort) return null;
            return remaining > 0 && token == generation && token == lastGeneration ? last : null;
        }

        void begin(int token) {
            generation = token;
            remaining = 2;
        }

        boolean retry(int token, int result) {
            if (token != generation || result != FAILED || remaining == 0) {
                remaining = 0;
                return false;
            }
            remaining--;
            return true;
        }
    }

    private final Recovery recovery = new Recovery();

    // The handshake proves root access, so a helper that then fails its first
    // exchange is not a denial. Allow a few spaced restarts without a prompt loop.
    static final class HandshakeRetry {
        private static final int[] DELAYS_MS = {1000, 3000};
        // Minimum pause between event-driven restarts once the retries are spent.
        static final int EXHAUSTED_HOLD_MS = 5000;
        private int used;

        static boolean eligible(boolean proven, Exception failure) {
            return proven && failure instanceof IOException;
        }

        /** Delay before the next attempt, or -1 when none are left. */
        int next() { return used < DELAYS_MS.length ? DELAYS_MS[used++] : -1; }

        void reset() { used = 0; }
    }

    private void scanFailed(boolean established, Exception failure, int token) {
        boolean reconnect = shouldReconnect(established, failure);
        // Launch assigns the bridge only after the handshake.
        boolean restart = !reconnect && HandshakeRetry.eligible(bridge != null, failure);
        boolean exited = reconnect && bridge != null && bridge.exited();
        android.util.Log.w("AtmosMonitor", (reconnect ? "Helper disconnected, reconnecting" :
                established ? "Helper scan failed" : restart ? "Helper failed its first exchange" :
                "Helper startup failed") + " (" + failure.getClass().getSimpleName() + ")");
        disconnect();
        handler.post(() -> {
            scans.finish();
            if (running != this) return;
            scans.drop();
            if (!reconnect && !restart) {
                report(DENIED, 0);
                return;
            }
            int delay = reconnect ? (exited ? 0 : 200) : handshake.next();
            recovery.begin(token);
            if (restart) scans.hold(SystemClock.uptimeMillis()
                    + (delay < 0 ? HandshakeRetry.EXHAUSTED_HOLD_MS : delay));
            report(delay < 0 ? FAILED : CHECKING, 0);
            schedule(delay < 0 ? ScanSchedule.FALLBACK_MS : delay);
        });
    }

    private void schedule(long delay) {
        if (status == DENIED || (status == MISSING && delay > 0 && profile(this) < 0 && !manageSystemAudio(this))) return;
        scans.request(SystemClock.uptimeMillis() + delay);
        arm();
    }

    private void scheduleEvent(long delay) {
        if (status == DENIED) return;
        scans.requestEvent(SystemClock.uptimeMillis() + delay);
        arm();
    }

    private void arm() {
        if (!scans.arm()) return;
        handler.removeCallbacks(refresh);
        handler.postAtTime(refresh, scans.due());
    }

    // Playback and device callbacks start the next scan. This only covers a missed one.
    private void scheduleIdle(boolean checkPlayers) {
        schedule(scans.idle(SystemClock.uptimeMillis(),
                checkPlayers && getSystemService(AudioManager.class).isMusicActive()));
    }

    static void update() {
        Monitor m = running;
        if (m != null && m.status != MISSING) m.schedule(45);
        refreshNotification();
    }

    private void scan() {
        if (!scans.fired(SystemClock.uptimeMillis()) || running != this || status == DENIED) return;
        pendingExit = false;
        if (OutputSettings.refresh(this)) {
            generation++;
            sentProfile = SpatialProfile.UNSET;
            Panel.refresh();
            updateNotification();
        }
        boolean manage = manageSystemAudio(this);
        if (!enabled(this)) {
            if (manage || lastManaged) {
                boolean keepManaging = manage;
                int token = generation;
                scans.begin();
                worker.execute(() -> {
                    if (running != this) return;
                    boolean established = bridge != null;
                    try {
                        if (keepManaging) {
                            if (bridge == null) bridge = RootBridge.launch(getPackageCodePath());
                            bridge.profileOnly(SpatialProfile.UNSET, false, true);
                            if (!established) watchHelper();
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
                    } catch (IOException | RuntimeException failure) {
                        if (keepManaging) {
                            scanFailed(established, failure, token);
                            return;
                        }
                        disconnect();
                    }
                    handler.post(() -> {
                        scans.finish();
                        if (running != this) return;
                        handshake.reset();
                        if (token == generation) report(0, 0);
                        if (token != generation) schedule(0);
                        else if (keepManaging) schedule(ScanSchedule.MANAGED_MS);
                        else if (anyEnabled(this)) scheduleIdle(false);
                        else arm();
                    });
                });
                return;
            }
            worker.execute(this::disconnect);
            report(0, 0);
            if (anyEnabled(this)) scheduleIdle(false);
            return;
        }
        scans.begin();
        int token = generation, requested = direct;
        int port = OutputSettings.outputPort();
        InsertIdentity previous = recovery.candidate(token, port);
        boolean outputBluetooth = OutputSettings.bluetooth();
        String target = player;
        CurveSettings stereo = new CurveSettings(bank(this, false));
        // Send both settings on every scan. The helper can see a new track before the editor does.
        int profile = requested == 0 ? profile(global(this), false) : SpatialProfile.UNSET;
        int engine = requested == 0 ? stereoEngine(this) : MOBILE;
        int stereoProfile = requested == 0 && outputBluetooth
                ? stereoRequest(global(this), engine) : SpatialProfile.UNSET;
        boolean ieq = SpatialProfile.hasIeq(profile);
        CurveSettings atmos = ieq
                ? new CurveSettings(new int[10], 0, new ChannelMix(10).encode())
                : new CurveSettings(bank(this, true));
        // A failed single-track probe must not reintroduce speaker widening.
        int wirelessWidth = engine == MOBILE && outputBluetooth ? bluetoothWidth(global(this)) : 0;
        int width = outputBluetooth ? wirelessWidth : txValue(this, "txWidth");
        int bass = engine == MOBILE ? txValue(this, "txBass") : 0;
        boolean lfe = !outputBluetooth && includeLfe(this);
        worker.execute(() -> {
            if (running != this) return;
            int next, count = 0, processed = 0, sent = SpatialProfile.UNSET;
            boolean established = bridge != null;
            InsertIdentity insert;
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
                        ? bridge.sync(uid, requested, stereo, atmos, width, wirelessWidth, bass, profile, lfe, manage, stereoProfile, previous)
                        : bridge.profileOnly(profile, lfe, manage);
                lastManaged = manage;
                if (!established) watchHelper();
                insert = response.insert;
                sent = response.profile;
                next = response.status;
                count = response.channels;
                processed = response.blocks;
                applied = response.txActive;
                supported = response.txAdjustable;
                bt = response.bluetooth;
                format = response.codec;
            } catch (IOException | RuntimeException failure) {
                scanFailed(established, failure, token);
                return;
            }
            final int result = next, layout = count, blocks = processed, profileResult = sent;
            final boolean canAdjust = supported, tx = applied, wireless = bt;
            final String activeCodec = format;
            handler.post(() -> {
                scans.finish();
                if (running != this) return;
                handshake.reset();
                if (result == DENIED) {
                    report(DENIED, 0);
                    scans.drop();
                    return;
                }
                if (result <= 0) scans.stopped();
                if (!enabled(this) || outputBluetooth != OutputSettings.bluetooth()) {
                    overlapRetries = drainingBtRetries = 0;
                    schedule(0);
                    return;
                }
                // The spatializer can wake just after the insert's initial wait.
                // Recheck twice before normal backoff. RootEngine still rejects a
                // matching standby mixer without allocating another effect.
                boolean retryInsert = token == generation && recovery.retry(token, result);
                if (!retryInsert) recovery.remember(token, port, insert);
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
                        : (overlapRetry || retryInsert) ? CHECKING : result;
                if (token == generation) report(display, layout, activeCodec, tx, canAdjust, wireless, profileResult);
                // An event or edit that arrived during this scan keeps its earlier deadline.
                if (pendingExit || token != generation) schedule(0);
                else if (quickRetry || retryInsert) schedule(80);
                else if (overlapRetry) schedule(180);
                else if (drainingBtRetry) schedule(250);
                else if (result > 0) schedule(scans.playing(blocks > 0, java.util.Arrays.asList(
                        result, layout, activeCodec, tx, canAdjust, wireless, profileResult)));
                else if (result == MISSING && profile < 0 && !manage) scans.drop();
                else if (result != 0 && result != MISSING) schedule(2500);
                else if (manage) schedule(ScanSchedule.MANAGED_MS);
                else scheduleIdle(result == 0);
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
        if (status != value || channels != count) liveEqUnsupportedGeneration = -1;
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
        updateNotification();
    }
}
