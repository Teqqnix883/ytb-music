package com.example.ytmremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String YTM = "com.google.android.apps.youtube.music";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private boolean pc, busy;
    private TextView phoneTab, pcTab, title, artist, status, play;
    private ImageView cover;
    private ProgressBar progress;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (pc) requestPc(null); else showPhone();
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("s", MODE_PRIVATE);
        pc = prefs.getBoolean("pc", false);

        LinearLayout root = column();
        root.setPadding(dp(28), dp(32), dp(28), dp(32));
        root.setFitsSystemWindows(true);

        LinearLayout tabs = row();
        phoneTab = button("Телефон", 15, v -> select(false));
        pcTab = button("ПК", 15, v -> select(true));
        pcTab.setOnLongClickListener(v -> { pcSettings(); return true; });
        tabs.addView(phoneTab, new LinearLayout.LayoutParams(0, dp(44), 1));
        tabs.addView(pcTab, new LinearLayout.LayoutParams(0, dp(44), 1));
        root.addView(tabs, wide(0));

        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setBackground(round(Color.rgb(28, 28, 32), 24));
        cover.setClipToOutline(true);
        root.addView(cover, new LinearLayout.LayoutParams(-1, 0, 1));
        ((LinearLayout.LayoutParams) cover.getLayoutParams()).topMargin = dp(32);

        title = text(22, Color.WHITE);
        artist = text(16, Color.GRAY);
        root.addView(title, wide(28));
        root.addView(artist, wide(6));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        root.addView(progress, wide(20));

        LinearLayout controls = row();
        TextView prev = button("⏮\uFE0E", 30, v -> command("prev"));
        play = button("▶\uFE0E", 34, v -> command("toggle"));
        TextView next = button("⏭\uFE0E", 30, v -> command("next"));
        play.setTextColor(Color.BLACK);
        play.setBackground(round(Color.WHITE, 40));
        controls.addView(prev, new LinearLayout.LayoutParams(0, dp(80), 1));
        controls.addView(play, new LinearLayout.LayoutParams(dp(80), dp(80)));
        controls.addView(next, new LinearLayout.LayoutParams(0, dp(80), 1));
        root.addView(controls, wide(24));

        status = text(13, Color.GRAY);
        status.setOnClickListener(v -> {
            if (pc) pcSettings();
            else if (!hasAccess()) startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            else {
                Intent i = getPackageManager().getLaunchIntentForPackage(YTM);
                if (i != null) startActivity(i);
            }
        });
        root.addView(status, wide(20));

        setContentView(root);
        paintTabs();
    }

    @Override protected void onResume() { super.onResume(); ui.post(tick); }
    @Override protected void onPause() { ui.removeCallbacks(tick); super.onPause(); }
    @Override protected void onDestroy() { net.shutdownNow(); super.onDestroy(); }

    private void select(boolean toPc) {
        pc = toPc;
        prefs.edit().putBoolean("pc", pc).apply();
        paintTabs();
        show("", "", false, 0, null, "");
        if (pc && prefs.getString("host", "").isEmpty()) pcSettings();
    }

    private void paintTabs() {
        for (TextView t : new TextView[]{phoneTab, pcTab}) {
            boolean on = (t == pcTab) == pc;
            t.setBackground(on ? round(Color.rgb(44, 44, 50), 22) : null);
            t.setTextColor(on ? Color.WHITE : Color.GRAY);
        }
    }

    private void command(String cmd) {
        if (pc) { requestPc(cmd); return; }
        MediaController c = controller();
        if (c == null) { status.callOnClick(); return; }
        MediaController.TransportControls t = c.getTransportControls();
        if (cmd.equals("next")) t.skipToNext();
        else if (cmd.equals("prev")) t.skipToPrevious();
        else if (isPlaying(c.getPlaybackState())) t.pause();
        else t.play();
    }

    private boolean hasAccess() {
        String list = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return list != null && list.contains(getPackageName() + "/");
    }

    private MediaController controller() {
        if (!hasAccess()) return null;
        MediaSessionManager m = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        for (MediaController c : m.getActiveSessions(new ComponentName(this, MediaListener.class)))
            if (YTM.equals(c.getPackageName())) return c;
        return null;
    }

    private static boolean isPlaying(PlaybackState s) {
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    private void showPhone() {
        MediaController c = controller();
        if (c == null) {
            show("", "", false, 0, null, hasAccess()
                    ? "Включите трек в YouTube Music. Нажмите, чтобы открыть"
                    : "Нажмите и разрешите доступ к уведомлениям");
            return;
        }
        MediaMetadata m = c.getMetadata();
        PlaybackState s = c.getPlaybackState();
        if (m == null) return;
        long duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        long position = s == null ? 0 : s.getPosition();
        if (isPlaying(s))
            position += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        Bitmap art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        show(m.getString(MediaMetadata.METADATA_KEY_TITLE), m.getString(MediaMetadata.METADATA_KEY_ARTIST),
                isPlaying(s), duration > 0 ? (int) (position * 1000 / duration) : 0, art, "");
    }

    private void requestPc(String cmd) {
        String host = prefs.getString("host", ""), code = prefs.getString("code", "");
        if (host.isEmpty()) { show("", "", false, 0, null, "Нажмите, чтобы подключить ПК"); return; }
        if (cmd == null && busy) return;
        busy = true;
        net.execute(() -> {
            JSONObject json = null;
            String error = "";
            try {
                HttpURLConnection h = (HttpURLConnection)
                        new URL("http://" + host + ":8765/" + (cmd == null ? "state" : cmd)).openConnection();
                h.setConnectTimeout(2000);
                h.setReadTimeout(3000);
                h.setRequestProperty("X-Code", code);
                if (cmd != null) h.setRequestMethod("POST");
                int status = h.getResponseCode();
                if (status == 200) {
                    try (InputStream in = h.getInputStream(); Scanner sc = new Scanner(in, "UTF-8")) {
                        json = new JSONObject(sc.useDelimiter("\\A").next());
                    }
                } else error = status == 403 ? "Неверный код. Нажмите, чтобы исправить"
                        : status == 429 ? "Слишком много попыток. Перезапустите помощника"
                        : "Ошибка на ПК: " + status;
                h.disconnect();
            } catch (Exception e) {
                error = "ПК не отвечает. Проверьте помощника и Wi-Fi";
            }
            JSONObject j = json;
            String message = error;
            ui.post(() -> {
                busy = false;
                if (!pc) return;
                if (j == null) show("", "", false, 0, null, message);
                else if (cmd == null) show(j.optString("title"), j.optString("artist"),
                        j.optBoolean("playing"), j.optInt("progress"), null, "");
            });
        });
    }

    private void pcSettings() {
        LinearLayout box = column();
        box.setPadding(dp(24), dp(8), dp(24), 0);
        EditText host = new EditText(this), code = new EditText(this);
        host.setHint("IP компьютера, например 192.168.0.10");
        code.setHint("Код из окна помощника");
        host.setText(prefs.getString("host", ""));
        code.setText(prefs.getString("code", ""));
        box.addView(host);
        box.addView(code);
        new AlertDialog.Builder(this).setTitle("Подключение к ПК").setView(box)
                .setPositiveButton("Сохранить", (d, w) -> prefs.edit()
                        .putString("host", host.getText().toString().trim())
                        .putString("code", code.getText().toString().trim()).apply())
                .setNegativeButton("Отмена", null).show();
    }

    private void show(String t, String a, boolean playing, int p, Bitmap art, String message) {
        title.setText(t == null || t.isEmpty() ? "Ничего не играет" : t);
        artist.setText(a);
        play.setText(playing ? "⏸\uFE0E" : "▶\uFE0E");
        progress.setProgress(p);
        cover.setImageBitmap(art);
        status.setText(message);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER);
        return l;
    }

    private LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        return p;
    }

    private TextView text(int size, int color) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(size > 13);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private TextView button(String label, int size, View.OnClickListener click) {
        TextView t = text(size, Color.WHITE);
        t.setText(label);
        t.setOnClickListener(click);
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
}
