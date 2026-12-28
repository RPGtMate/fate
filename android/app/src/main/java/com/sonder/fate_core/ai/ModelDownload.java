package com.sonder.fate_core.ai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import com.sonder.fate_core.R;
import java.io.File;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Downloads the models that the user asked for, one after another, also while the app is in the background. What is wanted stands in the
 * preferences ("url:", "hash:", "title:", "metered:" and "job:" with a number of its own), so a download that the system stopped goes on
 * when the app is opened again.
 */
public class ModelDownload extends Service {

    private static final int NOTICE = 7301;
    private static final String CHANNEL = "ai-models";
    /** The file it is busy with and what it does; empty when nothing runs. */
    private static volatile String busy = "", state = "";
    private static volatile boolean running;
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private volatile boolean ended;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("local-ai", Context.MODE_PRIVATE);
    }

    static File partOf(File file) {
        return new File(file.getPath() + ".part");
    }

    static void want(Context context, File file, String url, String hash, String title, boolean metered) {
        String name = file.getName();
        prefs(context).edit().putLong("job:" + name, System.nanoTime()).putString("url:" + name, url).putString("hash:" + name, hash)
            .putString("title:" + name, title).putBoolean("metered:" + name, metered).remove("bad:" + name).commit();
        start(context);
    }

    static void unwant(Context context, String name) {
        prefs(context).edit().remove("job:" + name).remove("url:" + name).remove("hash:" + name).remove("title:" + name).remove("metered:" + name).remove("bad:" + name).commit();
    }

    static boolean isWanted(Context context, String name) {
        return prefs(context).contains("job:" + name);
    }

    /** loading, checking, wifi, network or retry. */
    static String stateOf(String name) {
        return busy.equals(name) ? state : "loading";
    }

    /** Only works while the app is on the screen, which is when it is called. */
    static void start(Context context) {
        if (running) return;
        try {
            ContextCompat.startForegroundService(context, new Intent(context, ModelDownload.class));
        } catch (RuntimeException e) {
            // Not allowed from the background: next time the app is opened.
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTICE, notice("", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTICE, notice("", 0));
        } catch (RuntimeException e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            work.execute(this::all);
        }
        return START_NOT_STICKY;
    }

    /** Android 15 lets such a service run for six hours a day. */
    @Override
    public void onTimeout(int id, int type) {
        ended = true;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        ended = true;
        work.shutdownNow();
        running = false;
        super.onDestroy();
    }

    private String next() {
        for (Map.Entry<String, ?> one : prefs(this).getAll().entrySet()) if (one.getKey().startsWith("job:")) return one.getKey().substring(4);
        return null;
    }

    private void all() {
        PowerManager.WakeLock awake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fate:ai-model");
        awake.setReferenceCounted(false);
        awake.acquire(6 * 3600_000L);
        try {
            for (String name; !ended && (name = next()) != null; ) one(name);
        } catch (InterruptedException e) {
            // The system ends the service; the rest comes when the app is opened again.
        } finally {
            busy = "";
            running = false;
            awake.release();
            stopSelf();
        }
        // Asked for just as the loop ended.
        if (!ended && next() != null) start(getApplicationContext());
    }

    private void one(String name) throws InterruptedException {
        SharedPreferences prefs = prefs(this);
        File dir = getExternalFilesDir("ai");
        long job = prefs.getLong("job:" + name, 0);
        String url = prefs.getString("url:" + name, ""), hash = prefs.getString("hash:" + name, ""), title = prefs.getString("title:" + name, name);
        boolean metered = prefs.getBoolean("metered:" + name, false);
        if (dir == null || url.isEmpty()) {
            unwant(this, name);
            return;
        }
        File file = new File(dir, name), part = partOf(file);
        state = "loading";
        busy = name;
        Resumable.End end = Resumable.get(url, part, hash, new Resumable.Outside() {
            private long asked, told;
            private String obstacle;

            @Override
            public boolean wanted() {
                return !ended && prefs.getLong("job:" + name, 0) == job;
            }

            @Override
            public String obstacle() {
                long now = SystemClock.elapsedRealtime();
                if (asked == 0 || now - asked > 1000) {
                    asked = now;
                    obstacle = ModelDownload.this.obstacle(metered);
                }
                if (now - told > 2000) {
                    told = now;
                    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTICE, notice(title, part.length()));
                }
                return obstacle;
            }

            @Override
            public void now(String is) {
                state = is;
            }

            @Override
            public void pause(long ms) throws InterruptedException {
                for (long left = ms; left > 0 && wanted(); left -= 250) Thread.sleep(250);
            }
        });
        busy = "";
        // Cancelled, or asked for anew: whoever did that has already said what should happen.
        if (end == Resumable.End.STOPPED || prefs.getLong("job:" + name, 0) != job) return;
        boolean good = end == Resumable.End.DONE && part.renameTo(file);
        SharedPreferences.Editor change = prefs.edit().remove("job:" + name);
        if (good) change.putBoolean("ok:" + name, true);
        else change.putString("bad:" + name, end.name());
        change.commit();
    }

    private String obstacle(boolean metered) {
        ConnectivityManager net = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        Network now = net.getActiveNetwork();
        NetworkCapabilities can = now == null ? null : net.getNetworkCapabilities(now);
        if (can == null || !can.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return "network";
        if (metered || can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return null;
        // Android calls a VPN metered even over ordinary Wi-Fi.
        boolean wifi = can.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !can.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        return wifi ? null : "wifi";
    }

    private Notification notice(String title, long done) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "AI", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        return new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.isEmpty() ? getString(R.string.app_name) : title)
            .setContentText(done > 0 ? String.format(java.util.Locale.ROOT, "%.2f GB", done / 1e9) : null)
            .setContentIntent(open == null ? null : PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .build();
    }
}
