package com.example.runtracker;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int BG = Color.parseColor("#0F1115"), CARD = Color.parseColor("#1A1D24"),
            MUTED = Color.parseColor("#8B93A3"), GREEN = Color.parseColor("#3DDC84"),
            AMBER = Color.parseColor("#FFB020"), RED = Color.parseColor("#FF5D5D");

    private SharedPreferences prefs;
    private boolean km = true;
    private TextView tvDist, tvUnit, tvMeters, tvTime, tvPace, tvPaceLbl, tvGps, tvMsg;
    private Button btnUnit, btnStart, btnPause, btnResume, btnFinish;
    private LinearLayout histBox;
    private TextView histTitle;
    private String shownRuns = null;
    private int lastStatus = TrackerService.IDLE;

    // GPS "warm-up": listen for fixes while idle so the signal is locked before the run starts
    private LocationManager lm;
    private boolean warming = false, askedPermission = false, pendingStart = false;
    private String idleGps = "Getting GPS signal…";
    private int idleGpsState = 0; // 0 searching, 1 good, 2 off/denied
    private final LocationListener warmListener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) {
            float acc = loc.hasAccuracy() ? loc.getAccuracy() : 99f;
            if (acc <= TrackerService.MAX_ACCURACY_M) {
                idleGps = "GPS ready (±" + Math.round(acc) + " m)"; idleGpsState = 1;
            } else {
                idleGps = "Getting GPS signal… (±" + Math.round(acc) + " m)"; idleGpsState = 0;
            }
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) {}
        @Override public void onProviderEnabled(String p) { idleGps = "Getting GPS signal…"; idleGpsState = 0; }
        @Override public void onProviderDisabled(String p) { idleGps = "Location is off – turn it on"; idleGpsState = 2; }
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() { refresh(); handler.postDelayed(this, 500); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("run", MODE_PRIVATE);
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        km = prefs.getBoolean("km", true);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(ticker);
        if (!hasLocationPermission()) {
            if (!askedPermission) { askedPermission = true; requestLocationPermissions(); }
            idleGps = "Allow location to find GPS"; idleGpsState = 2;
        } else {
            startWarmup();
        }
    }

    @Override protected void onPause() {
        handler.removeCallbacks(ticker);
        stopWarmup();
        super.onPause();
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationPermissions() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(p.toArray(new String[0]), 1);
    }

    private void startWarmup() {
        if (warming || TrackerService.status != TrackerService.IDLE || !hasLocationPermission()) return;
        try {
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                idleGps = "Location is off – turn it on"; idleGpsState = 2;
            } else {
                idleGps = "Getting GPS signal…"; idleGpsState = 0;
            }
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, warmListener, Looper.getMainLooper());
            warming = true;
        } catch (SecurityException e) {
            idleGps = "Allow location to find GPS"; idleGpsState = 2;
        }
    }

    private void stopWarmup() {
        if (!warming) return;
        try { lm.removeUpdates(warmListener); } catch (Exception ignored) {}
        warming = false;
    }

    // ---------- UI construction ----------
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView tv(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(sp); t.setTextColor(color); t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text); b.setTextSize(20); b.setTextColor(fg); b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg); d.setCornerRadius(dp(18));
        b.setBackground(d);
        b.setPadding(0, dp(18), 0, dp(18));
        return b;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable();
        d.setColor(CARD); d.setCornerRadius(dp(20));
        l.setBackground(d);
        l.setPadding(dp(14), dp(16), dp(14), dp(16));
        return l;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        sv.addView(root, new ViewGroup.LayoutParams(-1, -2));

        // header
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("Run Tracker", 20, Color.WHITE, true);
        title.setGravity(Gravity.START);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        btnUnit = new Button(this);
        btnUnit.setAllCaps(false); btnUnit.setTextColor(Color.WHITE);
        btnUnit.setOnClickListener(v -> { km = !km; prefs.edit().putBoolean("km", km).apply(); shownRuns = null; refresh(); });
        header.addView(btnUnit, new LinearLayout.LayoutParams(dp(72), dp(44)));
        root.addView(header);

        // main distance card
        LinearLayout main = card();
        tvDist = tv("0.00", 72, Color.WHITE, true);
        tvUnit = tv("kilometres", 16, MUTED, false);
        tvMeters = tv("0.0 m", 14, MUTED, false);
        main.addView(tvDist); main.addView(tvUnit); main.addView(tvMeters);
        LinearLayout.LayoutParams lpMain = new LinearLayout.LayoutParams(-1, -2);
        lpMain.topMargin = dp(12);
        root.addView(main, lpMain);

        // time + pace
        LinearLayout row = new LinearLayout(this);
        LinearLayout c1 = card(), c2 = card();
        tvTime = tv("0:00", 28, Color.WHITE, true);
        tvPace = tv("–:––", 28, Color.WHITE, true);
        tvPaceLbl = tv("AVG PACE /KM", 11, MUTED, false);
        c1.addView(tvTime); c1.addView(tv("TIME", 11, MUTED, false));
        c2.addView(tvPace); c2.addView(tvPaceLbl);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1f);
        l1.rightMargin = dp(6); l2.leftMargin = dp(6);
        row.addView(c1, l1); row.addView(c2, l2);
        LinearLayout.LayoutParams lpRow = new LinearLayout.LayoutParams(-1, -2);
        lpRow.topMargin = dp(12);
        root.addView(row, lpRow);

        tvGps = tv("GPS idle", 14, MUTED, false);
        LinearLayout.LayoutParams lpG = new LinearLayout.LayoutParams(-1, -2);
        lpG.topMargin = dp(14);
        root.addView(tvGps, lpG);
        tvMsg = tv("", 13, AMBER, false);
        root.addView(tvMsg);

        // buttons
        LinearLayout btns = new LinearLayout(this);
        btnStart = button("Start run", GREEN, Color.parseColor("#06210F"));
        btnPause = button("Pause", AMBER, Color.parseColor("#2A1C00"));
        btnResume = button("Resume", GREEN, Color.parseColor("#06210F"));
        btnFinish = button("Finish", RED, Color.parseColor("#2A0000"));
        for (Button x : new Button[]{btnStart, btnPause, btnResume, btnFinish}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.leftMargin = dp(6); p.rightMargin = dp(6);
            btns.addView(x, p);
        }
        LinearLayout.LayoutParams lpB = new LinearLayout.LayoutParams(-1, -2);
        lpB.topMargin = dp(8);
        root.addView(btns, lpB);
        btnStart.setOnClickListener(v -> onStartTapped());
        btnPause.setOnClickListener(v -> send(TrackerService.ACTION_PAUSE, false));
        btnResume.setOnClickListener(v -> send(TrackerService.ACTION_RESUME, false));
        btnFinish.setOnClickListener(v -> send(TrackerService.ACTION_STOP, false));

        // history
        histTitle = tv("PAST RUNS  (long-press to delete)", 12, MUTED, false);
        histTitle.setGravity(Gravity.START);
        LinearLayout.LayoutParams lpH = new LinearLayout.LayoutParams(-1, -2);
        lpH.topMargin = dp(24);
        root.addView(histTitle, lpH);
        histBox = new LinearLayout(this);
        histBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(histBox);

        setContentView(sv);
    }

    // ---------- actions ----------
    private void onStartTapped() {
        tvMsg.setText("");
        if (!hasLocationPermission()) {
            pendingStart = true;
            requestLocationPermissions();
            return;
        }
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            tvMsg.setText("Location is off. Turn it on in Quick Settings, then tap Start.");
            return;
        }
        send(TrackerService.ACTION_START, true);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        boolean start = pendingStart;
        pendingStart = false;
        if (hasLocationPermission()) {
            startWarmup();                 // begin finding GPS right away
            if (start) onStartTapped();    // only auto-start if the user had tapped Start
        } else {
            idleGps = "Allow location to find GPS"; idleGpsState = 2;
            tvMsg.setText("Precise location permission is needed to measure distance.");
        }
    }

    private void send(String action, boolean foreground) {
        Intent i = new Intent(this, TrackerService.class).setAction(action);
        if (foreground) startForegroundService(i); else startService(i);
        handler.postDelayed(this::refresh, 100);
    }

    // ---------- rendering ----------
    private double factor() { return km ? 1000.0 : 1609.344; }

    private static String fmtTime(long ms) {
        long t = ms / 1000, h = t / 3600, m = (t % 3600) / 60, s = t % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s) : String.format(Locale.US, "%d:%02d", m, s);
    }

    private String fmtPace(double distM, long ms) {
        if (distM < 20) return "–:––";
        double spu = (ms / 1000.0) / (distM / factor());
        if (Double.isNaN(spu) || Double.isInfinite(spu) || spu > 5999) return "–:––";
        long total = Math.round(spu);
        return String.format(Locale.US, "%d:%02d", total / 60, total % 60);
    }

    private void refresh() {
        int st = TrackerService.status;
        double dist = TrackerService.distance;
        long ms = TrackerService.elapsedMs();
        String u = km ? "km" : "mi";

        tvDist.setText(String.format(Locale.US, "%.2f", dist / factor()));
        tvUnit.setText(km ? "kilometres" : "miles");
        tvMeters.setText(String.format(Locale.US, "%.1f m", dist));
        tvTime.setText(fmtTime(ms));
        tvPace.setText(fmtPace(dist, ms));
        tvPaceLbl.setText("AVG PACE /" + u.toUpperCase(Locale.US));
        btnUnit.setText(u);
        if (st == TrackerService.IDLE) {
            startWarmup();   // no-op if already listening; also recovers after a run finishes
            tvGps.setText(idleGps);
            tvGps.setTextColor(idleGpsState == 1 ? GREEN : idleGpsState == 2 ? RED : AMBER);
        } else {
            stopWarmup();    // the tracking service now owns the GPS
            tvGps.setText(TrackerService.gpsText);
            tvGps.setTextColor(TrackerService.gpsText.startsWith("GPS good") ? GREEN : AMBER);
        }

        btnStart.setVisibility(st == TrackerService.IDLE ? View.VISIBLE : View.GONE);
        btnPause.setVisibility(st == TrackerService.RUNNING ? View.VISIBLE : View.GONE);
        btnResume.setVisibility(st == TrackerService.PAUSED ? View.VISIBLE : View.GONE);
        btnFinish.setVisibility(st == TrackerService.IDLE ? View.GONE : View.VISIBLE);

        if (lastStatus != TrackerService.IDLE && st == TrackerService.IDLE) {
            tvMsg.setText("Run saved.");
        }
        lastStatus = st;
        renderHistory();
    }

    private void renderHistory() {
        String raw = prefs.getString("runs", "[]");
        String key = raw + km;
        if (key.equals(shownRuns)) return;
        shownRuns = key;
        histBox.removeAllViews();
        try {
            JSONArray arr = new JSONArray(raw);
            histTitle.setVisibility(arr.length() > 0 ? View.VISIBLE : View.GONE);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.getJSONObject(i);
                final long id = r.getLong("id");
                double d = r.getDouble("dist");
                long ms = r.getLong("ms");
                LinearLayout c = card();
                c.setGravity(Gravity.START);
                TextView big = tv(String.format(Locale.US, "%.2f %s", d / factor(), km ? "km" : "mi"), 20, Color.WHITE, true);
                big.setGravity(Gravity.START);
                String date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(r.getLong("date")));
                TextView small = tv(date + "  ·  " + fmtTime(ms) + "  ·  " + fmtPace(d, ms) + " /" + (km ? "km" : "mi"), 13, MUTED, false);
                small.setGravity(Gravity.START);
                c.addView(big); c.addView(small);
                c.setOnLongClickListener(v -> { confirmDelete(id); return true; });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(8);
                histBox.addView(c, lp);
            }
        } catch (Exception e) {
            histTitle.setVisibility(View.GONE);
        }
    }

    private void confirmDelete(final long id) {
        new AlertDialog.Builder(this)
                .setMessage("Delete this run?")
                .setPositiveButton("Delete", (d, w) -> {
                    try {
                        JSONArray old = new JSONArray(prefs.getString("runs", "[]"));
                        JSONArray out = new JSONArray();
                        for (int i = 0; i < old.length(); i++)
                            if (old.getJSONObject(i).getLong("id") != id) out.put(old.get(i));
                        prefs.edit().putString("runs", out.toString()).apply();
                        shownRuns = null; refresh();
                    } catch (Exception ignored) {}
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
