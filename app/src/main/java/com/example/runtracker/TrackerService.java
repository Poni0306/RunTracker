package com.example.runtracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

/** Foreground service that records GPS fixes and accumulates run distance, even with the screen off. */
public class TrackerService extends Service {
    static final String ACTION_START = "start", ACTION_PAUSE = "pause",
            ACTION_RESUME = "resume", ACTION_STOP = "stop";
    static final int IDLE = 0, RUNNING = 1, PAUSED = 2;

    static final float MAX_ACCURACY_M = 25f;   // ignore fixes worse than this
    static final double MAX_SPEED_MS = 12.0;   // faster than this between fixes = GPS jump
    static final String CHANNEL = "run";

    // State shared with the UI (single process, so plain statics are fine)
    static volatile int status = IDLE;
    static volatile double distance = 0;       // metres
    static volatile long elapsedBase = 0;      // ms accumulated before the current running stretch
    static volatile long startedAt = 0;
    static volatile long runStart = 0;
    static volatile String gpsText = "GPS idle";

    private Location last;
    private LocationManager lm;
    private PowerManager.WakeLock wake;

    static long elapsedMs() {
        return elapsedBase + (status == RUNNING ? System.currentTimeMillis() - startedAt : 0);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Run tracking", NotificationManager.IMPORTANCE_LOW);
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) { stopSelf(); return START_NOT_STICKY; }
        switch (action) {
            case ACTION_START:
                distance = 0; elapsedBase = 0; last = null;
                startedAt = System.currentTimeMillis(); runStart = startedAt;
                status = RUNNING;
                goForeground();
                beginUpdates();
                break;
            case ACTION_PAUSE:
                if (status != RUNNING) break;
                elapsedBase = elapsedMs(); status = PAUSED; last = null;
                endUpdates(); gpsText = "Paused"; refreshNotification();
                break;
            case ACTION_RESUME:
                if (status != PAUSED) break;
                startedAt = System.currentTimeMillis(); status = RUNNING; last = null;
                beginUpdates(); refreshNotification();
                break;
            case ACTION_STOP:
                finishRun();
                break;
        }
        return START_NOT_STICKY;
    }

    private void goForeground() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(1, n);
        }
    }

    private Notification buildNotification() {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        String text = status == PAUSED ? "Paused – " : "";
        text += String.format(java.util.Locale.US, "%.2f km", distance / 1000.0);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle(status == PAUSED ? "Run paused" : "Run in progress")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void refreshNotification() {
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, buildNotification());
    }

    private void beginUpdates() {
        try {
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) { gpsText = "Turn on location (GPS)"; }
            else gpsText = "Searching for GPS…";
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper());
        } catch (SecurityException e) {
            gpsText = "Location permission missing";
        }
        if (wake == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "runtracker:gps");
        }
        if (!wake.isHeld()) wake.acquire(6 * 60 * 60 * 1000L);
    }

    private void endUpdates() {
        try { lm.removeUpdates(listener); } catch (Exception ignored) {}
        if (wake != null && wake.isHeld()) wake.release();
    }

    private final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) {
            if (status != RUNNING) return;
            float acc = loc.hasAccuracy() ? loc.getAccuracy() : 99f;
            if (acc > MAX_ACCURACY_M) { gpsText = "Weak GPS (±" + Math.round(acc) + " m) – waiting"; return; }
            gpsText = "GPS good (±" + Math.round(acc) + " m)";
            if (last == null) { last = loc; return; }
            double d = last.distanceTo(loc);                      // WGS-84 ellipsoid distance
            double dt = (loc.getTime() - last.getTime()) / 1000.0;
            if (dt <= 0) return;
            if (d / dt > MAX_SPEED_MS) { last = loc; return; }   // jump: re-anchor, don't count
            double jitter = Math.max(1.5, Math.min(acc * 0.4, 6)); // ignore drift while standing still
            if (d < jitter) return;
            distance += d;
            last = loc;
            refreshNotification();
        }
        @Override public void onStatusChanged(String provider, int s, Bundle extras) {}
        @Override public void onProviderEnabled(String provider) { if (status == RUNNING) gpsText = "Searching for GPS…"; }
        @Override public void onProviderDisabled(String provider) { if (status == RUNNING) gpsText = "GPS turned off"; }
    };

    private void finishRun() {
        long ms = elapsedMs();
        double dist = distance;
        endUpdates();
        if (dist >= 10) saveRun(dist, ms);
        status = IDLE; distance = 0; elapsedBase = 0; last = null; gpsText = "GPS idle";
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void saveRun(double dist, long ms) {
        try {
            SharedPreferences sp = getSharedPreferences("run", MODE_PRIVATE);
            JSONArray old = new JSONArray(sp.getString("runs", "[]"));
            JSONArray out = new JSONArray();
            JSONObject r = new JSONObject();
            r.put("id", runStart); r.put("date", runStart); r.put("dist", dist); r.put("ms", ms);
            out.put(r);
            for (int i = 0; i < old.length() && i < 199; i++) out.put(old.get(i));
            sp.edit().putString("runs", out.toString()).apply();
        } catch (Exception ignored) {}
    }

    @Override public void onDestroy() {
        endUpdates();
        super.onDestroy();
    }
}
