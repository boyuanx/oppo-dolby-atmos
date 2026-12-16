package local.audio.ownerlab;

import android.app.Activity;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

public final class Trial extends Activity {
    public static final class Owner extends Service {
        @Override public IBinder onBind(Intent intent) { return new Binder(); }
    }

    private static native boolean attach(IBinder token);
    private static native boolean begin();
    private static native void defer();
    private static native boolean replace(IBinder token);
    private static native boolean check(int deaths, int stale, boolean active, boolean waiting);
    private final Handler handler = new Handler(android.os.Looper.getMainLooper());

    private final class Client implements ServiceConnection {
        IBinder token;
        Runnable ready;
        void start(String name, Runnable callback) {
            ready = callback;
            require(bindIsolatedService(new Intent(Trial.this, Owner.class),
                    BIND_AUTO_CREATE, name, getMainExecutor(), this));
        }
        public void onServiceConnected(ComponentName name, IBinder binder) {
            token = binder;
            ready.run();
        }
        public void onServiceDisconnected(ComponentName name) {
            throw new AssertionError("unexpected disconnect");
        }
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError("owner lifetime");
    }

    private void awaitDeath(Client client, int expected, int stale, boolean active, boolean waiting,
                            int retries, Runnable next) {
        if (!client.token.pingBinder() && check(expected, stale, active, waiting)) {
            Log.i("OwnerLab", "owner gone callbacks=" + expected + " stale=" + stale
                    + " active=" + active + " waiting=" + waiting);
            next.run();
            return;
        }
        require(retries > 0);
        handler.postDelayed(() -> awaitDeath(client, expected, stale, active, waiting, retries - 1, next), 50);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        System.loadLibrary("ownerlab");
        require(begin() && !attach(new Binder()));
        Client first = new Client(), old = new Client(), replacement = new Client();
        first.start("first", () -> {
            require(attach(first.token));
            unbindService(first);
            awaitDeath(first, 1, 0, false, false, 200, () -> old.start("old", () -> {
                require(attach(old.token));
                replacement.start("replacement", () -> {
                    require(!attach(replacement.token));
                    defer();
                    unbindService(old);
                    awaitDeath(old, 1, 0, true, true, 200, () -> {
                        require(replace(replacement.token));
                        awaitDeath(old, 1, 1, true, false, 200, () -> {
                            unbindService(replacement);
                            awaitDeath(replacement, 2, 1, false, false, 200, () -> {
                                Log.i("OwnerLab", "passed");
                                finish();
                            });
                        });
                    });
                });
            }));
        });
    }
}
