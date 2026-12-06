package com.example.blinktv;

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
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.widget.TextView;

/**
 * Watches for the YouTube app: when it comes to the foreground, reminders start automatically
 * (full-screen blink banner every INTERVAL_MS); when it leaves, they stop.
 */
public class OverlayService extends Service {
    static final long INTERVAL_MS = 60_000, BANNER_MS = 10_000, POLL_MS = 2_000; // calibration knobs
    static final boolean AUTO_START = true; // true: reminders start by themselves when YouTube opens
    static final String GEMINI_MODEL = "gemini-3.5-flash-lite";
    static final long ACTIVITY_MS = 10 * 60_000; // watched time before the kid must do the star activity, calibration knob
    static final int DOT_PX = 32; // status dot size in pixels, calibration knob
    static final String YOUTUBE_PREFIX = "com.google.android.youtube"; // also covers youtube.tv / tvunplugged

    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private UsageStatsManager usage;
    private Button pill;
    private View banner, pinView;
    private boolean running, wasYoutube, wasActive, offering; // offering = "press OK to restart" window after a stop
    private android.media.projection.MediaProjection proj; // null until CaptureActivity got the (appop-granted) screen-capture permission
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
        if (i != null && "PROJ".equals(i.getAction())) { // result of CaptureActivity: keep the projection for screenshots
            try {
                proj = getSystemService(android.media.projection.MediaProjectionManager.class).getMediaProjection(i.getIntExtra("code", 0), i.getParcelableExtra("data"));
                proj.registerCallback(new android.media.projection.MediaProjection.Callback() { @Override public void onStop() { proj = null; } }, h);
                android.util.Log.i("BlinkTV", "screen capture ready");
            } catch (Exception e) { android.util.Log.w("BlinkTV", "projection failed: " + e); }
        }
        if (pill != null) {
            if (i != null && "TOGGLE".equals(i.getAction())) setRunning(!running);
            if (i != null && "ACTIVITY".equals(i.getAction())) startActivity(); // test hook from the launcher screen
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
        android.app.job.JobScheduler js = getSystemService(android.app.job.JobScheduler.class);
        if (js.getPendingJob(1) == null) js.schedule(new android.app.job.JobInfo.Builder(1, new android.content.ComponentName(this, KeepAlive.class))
                .setPeriodic(15 * 60_000).setPersisted(true).build()); // restarts us if the firmware killed the service or the boot broadcast was missed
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
        if (proj == null) try { startActivity(new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { android.util.Log.w("BlinkTV", "capture request failed: " + e); }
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
        if (active && running && activityView == null && (playMs += POLL_MS) >= ACTIVITY_MS) startActivity();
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
    private final java.util.Set<String> asking = new java.util.HashSet<>();

    /** Asks Gemini once per title (cached on disk: a title seen before never triggers a call) whether the video is a kids' show (music videos don't count). Unknown / no key / error = true (keep reminding). */
    private boolean isKids() {
        String t = title;
        if (t == null || BuildConfig.GEMINI_KEY.isEmpty()) return true;
        android.content.SharedPreferences cache = getSharedPreferences("remind", MODE_PRIVATE); // survives restarts/reboots; ponytail: grows forever, clear if it ever matters
        Boolean k = cache.contains(t) ? cache.getBoolean(t, true) : null;
        if (k == null && asking.add(t)) new Thread(() -> {
            try {
                Thread.sleep(5000); // let the video get past its intro / loading frame
                String shot = screenshotB64(); // optional extra evidence for Gemini
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                        "https://generativelanguage.googleapis.com/v1beta/models/" + GEMINI_MODEL + ":generateContent").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(8000); c.setReadTimeout(15000);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("x-goog-api-key", BuildConfig.GEMINI_KEY);
                String prompt = "Classify this YouTube video (title, channel). Answer with exactly one word: KIDS if it is a cartoon, show or learning video made for children to watch; MUSIC if it is a music video, song, lyrics or audio-style video; OTHER for anything else. A screenshot of the screen is attached when available; use it too. " + t;
                c.getOutputStream().write(new org.json.JSONObject().put("contents", new org.json.JSONArray().put(new org.json.JSONObject()
                        .put("parts", parts(prompt, shot)))).toString().getBytes("UTF-8"));
                java.io.InputStream in = c.getResponseCode() < 300 ? c.getInputStream() : null;
                if (in == null) throw new java.io.IOException("HTTP " + c.getResponseCode());
                String body = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A").next();
                String ans = new org.json.JSONObject(body).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                boolean yes = ans.trim().toUpperCase().startsWith("KIDS"); // music videos and everything else: no reminders
                android.util.Log.i("BlinkTV", "gemini kids=" + yes + " (" + ans.trim() + ")");
                cache.edit().putBoolean(t, yes).apply();
            } catch (Exception e) { // treated as kids; retry this title after a minute
                android.util.Log.w("BlinkTV", "gemini failed: " + e);
                h.postDelayed(() -> asking.remove(t), 60_000);
            }
        }).start();
        return k == null || k;
    }

    private org.json.JSONArray parts(String prompt, String shotB64) throws org.json.JSONException {
        org.json.JSONArray a = new org.json.JSONArray().put(new org.json.JSONObject().put("text", prompt));
        if (shotB64 != null) a.put(new org.json.JSONObject().put("inline_data", new org.json.JSONObject().put("mime_type", "image/jpeg").put("data", shotB64)));
        return a;
    }

    /** Grabs one frame of the screen (needs the MediaProjection from CaptureActivity), half size JPEG as base64; null when unavailable. Blocking: call off the main thread. */
    private String screenshotB64() {
        android.media.projection.MediaProjection mp = proj;
        if (mp == null) return null;
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            int w = dm.widthPixels / 2, hh = dm.heightPixels / 2;
            android.media.ImageReader r = android.media.ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2);
            android.hardware.display.VirtualDisplay vd = mp.createVirtualDisplay("blink", w, hh, dm.densityDpi,
                    android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.getSurface(), null, h);
            android.media.Image img = null;
            for (int n = 0; img == null && n < 30; n++) { img = r.acquireLatestImage(); if (img == null) Thread.sleep(100); }
            vd.release();
            if (img == null) { r.close(); return null; }
            android.media.Image.Plane pl = img.getPlanes()[0];
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(pl.getRowStride() / pl.getPixelStride(), hh, android.graphics.Bitmap.Config.ARGB_8888);
            bm.copyPixelsFromBuffer(pl.getBuffer()); img.close(); r.close();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            android.graphics.Bitmap.createBitmap(bm, 0, 0, w, hh).compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out);
            android.util.Log.i("BlinkTV", "screenshot " + w + "x" + hh + " " + out.size() + " bytes");
            return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            android.util.Log.w("BlinkTV", "screenshot failed: " + e);
            if (e instanceof SecurityException) proj = null; // projection was revoked: ask again at next start
            return null;
        }
    }

    private void setRunning(boolean on) {
        running = on;
        if (on) { offering = false; releaseFocus(); shown = 0; }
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


    private void requestStop() { askPin(() -> setRunning(false)); }

    /** Runs ok now if no PIN is set, otherwise after the parent types the right PIN. */
    private void askPin(Runnable ok) {
        if (!Pin.has(this)) ok.run(); else showPinPad(ok);
    }

    private void showPinPad(Runnable onOk) {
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
                if (Pin.check(this, entry.toString())) { closePinPad(); onOk.run(); }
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

    private long playMs; // YouTube time watched since the last activity
    private View activityView;
    private void media(int code) {
        AudioManager am = getSystemService(AudioManager.class);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    /** Level 1: pause the video and show a pick-a-game menu (see Games); the video resumes when it is won or a parent skips (Back + PIN). */
    private void startActivity() {
        if (pinView != null || activityView != null) return;
        playMs = 0;
        removeBanner();
        android.util.Log.i("BlinkTV", "activity: pausing");
        media(KeyEvent.KEYCODE_MEDIA_PAUSE);
        activityView = Games.choose(this, this::finishActivity, () -> askPin(this::finishActivity));
        wm.addView(activityView, params(-1, -1, Gravity.CENTER, 0));
        activityView.requestFocus();
    }

    private void finishActivity() {
        if (activityView != null) { wm.removeView(activityView); activityView = null; }
        playMs = 0;
        media(KeyEvent.KEYCODE_MEDIA_PLAY);
    }

    private int shown; // banners shown in this run: drives variety, compact mode and the star count
    private static final int[][] THEMES = {{0xFFFFEB3B, 0xFF29B6F6}, {0xFF69F0AE, 0xFFFF4081}, {0xFFFFAB40, 0xFF7C4DFF}}; // text, iris
    private static final String[] MSGS = {"Blink, blink, blink!", "Squeeze those eyes!", "Rest your eyes!", "Flutter, flutter!"};

    /** Dimmed (not opaque) blink exercise. Banners alternate: full-screen (with the parents' stop button), then a small unfocusable card so the show is barely interrupted. */
    private void showBanner() {
        if (pinView != null) return; // someone is typing the PIN; skip this round
        removeBanner();
        int n = shown++;
        boolean full = n % 2 == 0; // alternate: big, small, big, small
        int[] th = THEMES[n % THEMES.length];
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL); col.setGravity(Gravity.CENTER);
        EyesView eyes = new EyesView(this);
        eyes.setIris(th[1]);
        col.addView(eyes, new LinearLayout.LayoutParams(full ? 1300 : 560, full ? 520 : 220));
        TextView t = label(MSGS[n % MSGS.length], full ? 80 : 34, th[0]);
        t.setShadowLayer(12, 0, 6, 0xFF000000);
        TextView cnt = label("Blink 1", full ? 50 : 26, 0xFFFFFFFF);
        eyes.onBlink = c -> cnt.setText("Blink " + c);
        TextView stars = label((n + 1) % 10 == 0 ? "\u2605 Great job! \u2605" : "\u2605 " + (n + 1), full ? 50 : 26, 0xFFFFD600);
        col.addView(t); col.addView(cnt); col.addView(stars);
        Button stop = null;
        if (full) {
            stop = new Button(this);
            stop.setText("Parents: stop reminders"); stop.setOnClickListener(v -> requestStop());
            col.addView(stop);
        }
        View root;
        WindowManager.LayoutParams p;
        if (full) {
            FrameLayout f = new FrameLayout(this);
            f.setBackgroundColor(0xD9000000); // dimmed, the video stays faintly visible
            f.addView(col, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            root = f; p = params(-1, -1, Gravity.CENTER, 0);
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(40); g.setColor(0xE6202020);
            col.setBackground(g); col.setPadding(40, 20, 40, 20);
            root = col;
            p = params(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            p.x = 0; p.y = 80;
        }
        banner = root;
        wm.addView(banner, p);
        if (stop != null) stop.requestFocus();
    }

    private void removeBanner() {
        if (banner != null) { wm.removeView(banner); banner = null; }
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        removeBanner(); closePinPad();
        if (activityView != null) wm.removeView(activityView);
        if (pill != null) wm.removeView(pill);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
}
