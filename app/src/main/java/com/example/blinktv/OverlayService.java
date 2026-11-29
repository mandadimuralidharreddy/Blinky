package com.example.blinktv;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.media.AudioManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.widget.TextView;

/**
 * Watches for the YouTube app: when it comes to the foreground, reminders start automatically
 * (full-screen blink banner every INTERVAL_MS); when it leaves, they stop.
 */
public class OverlayService extends Service {
    static final long INTERVAL_MS = 30_000, BANNER_MS = 5_000, POLL_MS = 2_000; // calibration knobs
    static final boolean AUTO_START = true; // true: reminders start by themselves when YouTube opens
    static final String GEMINI_MODEL = "gemini-3.5-flash-lite";
    static final int DOT_PX = 32; // status dot size in pixels, calibration knob
    static final String YOUTUBE_PREFIX = "com.google.android.youtube"; // also covers youtube.tv / tvunplugged

    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private UsageStatsManager usage;
    private Button pill;
    private View banner, pinView;
    private boolean running, wasYoutube, wasActive, offering; // offering = "press OK to restart" window after a stop
    private String fg;
    private long lastPoll;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            showBanner();
            h.postDelayed(hideBanner, BANNER_MS);
            h.postDelayed(this, INTERVAL_MS);
        }
    };
    private final Runnable hideBanner = this::removeBanner;
    private final Runnable hidePill = () -> { offering = false; releaseFocus(); updatePill(); };
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            checkForeground();
            h.postDelayed(this, POLL_MS);
        }
    };

    @Override public int onStartCommand(Intent i, int f, int id) {
        if (pill != null) {
            if (i != null && "TOGGLE".equals(i.getAction())) setRunning(!running);
            return START_STICKY;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("blink", "BlinkBuddy", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "blink").setContentTitle("BlinkBuddy waiting for YouTube")
                .setSmallIcon(android.R.drawable.ic_menu_view).build());
        if (!Settings.canDrawOverlays(this)) { // at boot the permission can show up a few seconds late: retry for a minute
            if (++permTries > 12) { stopSelf(); return START_NOT_STICKY; }
            h.postDelayed(() -> onStartCommand(null, 0, 0), 5_000);
            return START_STICKY;
        }
        wm = getSystemService(WindowManager.class);
        usage = getSystemService(UsageStatsManager.class);
        lastPoll = System.currentTimeMillis() - 3_600_000;

        pill = new Button(this);
        pill.setAllCaps(false); pill.setTextSize(14); pill.setTextColor(0xFFFFFFFF);
        pill.setMinWidth(0); pill.setMinHeight(0); pill.setPadding(0, 0, 0, 0);
        pill.setAlpha(0.5f); // translucent so it never distracts from the video
        pill.setOnClickListener(v -> { boolean was = running; hidePill.run(); if (was) requestStop(); else setRunning(true); });
        // any key except OK hands the remote back to the foreground app
        pill.setOnKeyListener((v, k, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN && k != KeyEvent.KEYCODE_DPAD_CENTER && k != KeyEvent.KEYCODE_ENTER) {
                hidePill.run(); return true;
            }
            return false;
        });
        pill.setVisibility(View.GONE);
        updatePill();
        WindowManager.LayoutParams p = params(DOT_PX, DOT_PX, Gravity.TOP | Gravity.END, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        wm.addView(pill, p);
        h.post(poll);
        return START_STICKY;
    }

    private WindowManager.LayoutParams params(int w, int hgt, int gravity, int flags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, hgt,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = gravity; p.x = 40; p.y = 40;
        return p;
    }

    /** Track the foreground app from usage events; act only when YouTube enters/leaves the foreground. */
    @SuppressWarnings("deprecation")
    private void checkForeground() {
        long now = System.currentTimeMillis();
        UsageEvents ev = usage.queryEvents(lastPoll, now);
        lastPoll = now;
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev != null && ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) fg = e.getPackageName();
            else if (e.getEventType() == UsageEvents.Event.MOVE_TO_BACKGROUND && e.getPackageName().equals(fg)) fg = null;
        }
        boolean yt = fg != null && fg.startsWith(YOUTUBE_PREFIX);
        wasYoutube = yt;
        boolean active = yt && youtubePlaying() && isKids();
        if (active == wasActive) return;
        wasActive = active;
        android.util.Log.i("BlinkTV", "yt=" + yt + " active=" + active);
        setRunning(active && AUTO_START);
    }

    /** True when YouTube's media session is PLAYING (state 3), read from `dumpsys media_session` (needs the DUMP permission, granted via adb).
     *  Falls back to true (= "YouTube is open") if the dump can't be read. ponytail: parses dumpsys text, breaks if the format changes. */
    private boolean youtubePlaying() {
        title = null;
        try {
            Process pr = new ProcessBuilder("dumpsys", "media_session").redirectErrorStream(true).start();
            boolean yt = false, readable = false, playing = false;
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(pr.getInputStream()))) {
                for (String l; (l = r.readLine()) != null; ) {
                    l = l.trim();
                    if (l.startsWith("package=")) { readable = true; yt = l.startsWith("package=" + YOUTUBE_PREFIX); }
                    else if (yt && l.startsWith("metadata:") && l.contains("description=")) title = l.substring(l.indexOf("description=") + 12);
                    else if (yt && l.startsWith("state=PlaybackState {state=")) { playing = l.startsWith("state=PlaybackState {state=3,"); }
                }
            }
            return !readable || playing;
        } catch (Exception e) { return true; }
    }

    private int permTries;
    private String title; // "<title>, <channel>, null" from the media session of the last dump
    private final java.util.Map<String, Boolean> kids = new java.util.HashMap<>();
    private final java.util.Set<String> asking = new java.util.HashSet<>();

    /** Asks Gemini once per title whether the video is for children. Unknown / no key / error = true (keep reminding). */
    private boolean isKids() {
        String t = title;
        if (t == null || BuildConfig.GEMINI_KEY.isEmpty()) return true;
        Boolean k = kids.get(t);
        if (k == null && asking.add(t)) new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                        "https://generativelanguage.googleapis.com/v1beta/models/" + GEMINI_MODEL + ":generateContent").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(8000); c.setReadTimeout(15000);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("x-goog-api-key", BuildConfig.GEMINI_KEY);
                String prompt = "Is this YouTube video (title, channel) made for children? Answer only YES or NO. " + t;
                c.getOutputStream().write(new org.json.JSONObject().put("contents", new org.json.JSONArray().put(new org.json.JSONObject()
                        .put("parts", new org.json.JSONArray().put(new org.json.JSONObject().put("text", prompt))))).toString().getBytes("UTF-8"));
                java.io.InputStream in = c.getResponseCode() < 300 ? c.getInputStream() : null;
                if (in == null) throw new java.io.IOException("HTTP " + c.getResponseCode());
                String body = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A").next();
                String ans = new org.json.JSONObject(body).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                boolean yes = ans.trim().toUpperCase().startsWith("YES");
                android.util.Log.i("BlinkTV", "gemini kids=" + yes);
                h.post(() -> kids.put(t, yes));
            } catch (Exception e) { // treated as kids; retry this title after a minute
                android.util.Log.w("BlinkTV", "gemini failed: " + e);
                h.postDelayed(() -> asking.remove(t), 60_000);
            }
        }).start();
        return k == null || k;
    }

    private void setRunning(boolean on) {
        running = on;
        if (on) { offering = false; releaseFocus(); }
        closePinPad();
        h.removeCallbacks(tick); h.removeCallbacks(hideBanner);
        removeBanner();
        if (on) h.postDelayed(tick, INTERVAL_MS);
        updatePill();
    }

    /** Tiny translucent dot: green = on, red = off; briefly a "Start" prompt right after the user stops. */
    private void updatePill() {
        pill.setVisibility(wasYoutube && running ? View.VISIBLE : View.GONE); // stopped = no floating at all
        pill.setText(""); // tiny status dot: green = on, red = off; its size is the window size (DOT_PX)
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(40);
        g.setColor(running ? 0xFF2E7D32 : 0xFFC62828);
        pill.setBackground(g);
    }

    private void focusPill() { setPillFlags(0); }
    private void releaseFocus() { h.removeCallbacks(hidePill); setPillFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE); }
    private void setPillFlags(int flags) {
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) pill.getLayoutParams();
        p.flags = flags;
        wm.updateViewLayout(pill, p);
    }


    /** Two-tone chime generated as PCM and played as media, so it comes out like YouTube's own audio. */
    private void beep() {
        final int rate = 22050;
        int[] hz = {880, 1320, 880, 1320};
        int per = rate * 15 / 100; // 150 ms per tone
        short[] pcm = new short[per * hz.length];
        for (int i = 0; i < pcm.length; i++) {
            double fade = Math.min(1.0, Math.min(i % per, per - 1 - i % per) / 400.0);
            pcm[i] = (short) (Math.sin(2 * Math.PI * hz[i / per] * i / rate) * 24000 * fade);
        }
        AudioTrack t = new AudioTrack(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                pcm.length * 2, AudioTrack.MODE_STATIC, android.media.AudioManager.AUDIO_SESSION_ID_GENERATE);
        t.write(pcm, 0, pcm.length);
        t.play();
        h.postDelayed(t::release, 1500);
    }

    private void requestStop() {
        if (!Pin.has(this)) setRunning(false); else showPinPad();
    }

    private void showPinPad() {
        if (pinView != null) return;
        h.removeCallbacks(hideBanner); // keep the banner behind the keypad while the PIN is typed
        StringBuilder entry = new StringBuilder();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF202020);
        TextView title = label("PARENTS ONLY", 56, 0xFFFFEB3B);
        TextView hint = label("Enter your 4-digit PIN to stop the reminders.\nMove with the arrow keys, press OK on a number\n(or type with the number keys). Back = cancel.", 26, 0xFFFFFFFF);
        TextView dots = label("_ _ _ _", 64, 0xFFFFFFFF);
        root.addView(title); root.addView(hint); root.addView(dots);
        java.util.function.Consumer<String> press = k -> {
            if (k.equals("Cancel")) { closePinPad(); if (banner != null) h.postDelayed(hideBanner, BANNER_MS); return; }
            if (k.equals("Del")) { if (entry.length() > 0) entry.setLength(entry.length() - 1); }
            else if (entry.length() < Pin.LEN) entry.append(k);
            StringBuilder d = new StringBuilder();
            for (int n = 0; n < Pin.LEN; n++) d.append(n < entry.length() ? "* " : "_ ");
            dots.setText(d);
            if (entry.length() == Pin.LEN) {
                if (Pin.check(this, entry.toString())) { closePinPad(); setRunning(false); }
                else { entry.setLength(0); dots.setText("Wrong PIN, try again"); }
            }
        };
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "Cancel", "0", "Del"};
        Button first = null;
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER);
            for (int c = 0; c < 3; c++) {
                String k = keys[r * 3 + c];
                Button b = new Button(this);
                b.setText(k); b.setTextSize(30); b.setAllCaps(false);
                paint(b, false);
                b.setOnFocusChangeListener((v, f) -> paint(b, f)); // focused key turns yellow
                b.setOnClickListener(v -> press.accept(k));
                b.setOnKeyListener((v, code, e) -> {
                    if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (code == KeyEvent.KEYCODE_BACK) { press.accept("Cancel"); return true; }
                    if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) { press.accept(String.valueOf(code - KeyEvent.KEYCODE_0)); return true; }
                    return false;
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(240, 110);
                lp.setMargins(8, 8, 8, 8);
                row.addView(b, lp);
                if (k.equals("5")) first = b;
            }
            root.addView(row);
        }
        pinView = root;
        wm.addView(pinView, params(-1, -1, Gravity.CENTER, 0));
        first.requestFocus();
    }

    private TextView label(String text, int size, int color) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(size); t.setTextColor(color); t.setGravity(Gravity.CENTER);
        t.setPadding(0, 12, 0, 12);
        return t;
    }

    private void paint(Button b, boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(16);
        g.setColor(focused ? 0xFFFFEB3B : 0xFF424242);
        b.setBackground(g);
        b.setTextColor(focused ? 0xFF000000 : 0xFFFFFFFF);
    }

    private void closePinPad() {
        if (pinView != null) { wm.removeView(pinView); pinView = null; }
    }

    private void showBanner() {
        if (pinView != null) return; // someone is typing the PIN; skip this round
        removeBanner();
        try { beep(); } catch (RuntimeException e) { /* sound is optional, never break the banner */ }
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(0xFFFF6D00);
        ValueAnimator flash = ValueAnimator.ofObject(new ArgbEvaluator(), 0xFFFF6D00, 0xFFD500F9);
        flash.setDuration(500); flash.setRepeatCount(ValueAnimator.INFINITE); flash.setRepeatMode(ValueAnimator.REVERSE);
        flash.addUpdateListener(a -> f.setBackgroundColor((int) a.getAnimatedValue()));
        f.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { flash.start(); }
            @Override public void onViewDetachedFromWindow(View v) { flash.cancel(); }
        });
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL); col.setGravity(Gravity.CENTER);
        col.addView(new EyesView(this), new LinearLayout.LayoutParams(1300, 520));
        TextView t = new TextView(this);
        t.setText("BLINK YOUR EYES!"); t.setTextSize(90); t.setTextColor(0xFFFFFFFF); t.setGravity(Gravity.CENTER);
        t.setShadowLayer(12, 0, 6, 0xFF000000);
        t.animate().scaleX(1.12f).scaleY(1.12f).setDuration(400).withEndAction(new Runnable() { // pulse
            boolean up = true;
            @Override public void run() { up = !up; float s = up ? 1.12f : 1f; t.animate().scaleX(s).scaleY(s).setDuration(400).withEndAction(this); }
        });
        col.addView(t);
        Button stop = new Button(this);
        stop.setText("Parents: stop reminders"); stop.setOnClickListener(v -> requestStop());
        col.addView(stop);
        f.addView(col, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        banner = f;
        wm.addView(banner, params(-1, -1, Gravity.CENTER, 0));
        stop.requestFocus();
    }

    private void removeBanner() {
        if (banner != null) { wm.removeView(banner); banner = null; }
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        removeBanner(); closePinPad();
        if (pill != null) wm.removeView(pill);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
}
