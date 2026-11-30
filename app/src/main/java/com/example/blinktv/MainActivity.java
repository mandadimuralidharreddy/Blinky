package com.example.blinktv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Launcher screen: grant overlay permission, then show the floating button over YouTube. */
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(80, 80, 80, 80);

        TextView t = new TextView(this);
        t.setTextSize(28);
        t.setGravity(Gravity.CENTER);
        t.setText("BlinkBuddy\n\n1. Allow 'display over other apps'\n2. Show floating button\n3. Open YouTube: reminders start by themselves");
        root.addView(t);

        Button perm = new Button(this); perm.setText("1. Allow overlay permission");
        perm.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) { // some TVs lack this screen
                Toast.makeText(this, "Run: adb shell appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow", Toast.LENGTH_LONG).show();
            }
        });
        Button show = new Button(this); show.setText("2. Show floating button");
        show.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) { Toast.makeText(this, "Grant overlay permission first", Toast.LENGTH_LONG).show(); return; }
            startForegroundService(new Intent(this, OverlayService.class));
            moveTaskToBack(true);
        });
        Button toggle = new Button(this); toggle.setText("3. Start / Stop reminders");
        toggle.setOnClickListener(v -> ifPin(() -> startForegroundService(new Intent(this, OverlayService.class).setAction("TOGGLE"))));
        Button quit = new Button(this); quit.setText("Remove button & stop reminders");
        quit.setOnClickListener(v -> ifPin(() -> stopService(new Intent(this, OverlayService.class))));
        Button pin = new Button(this); pin.setText("Set / change parent PIN");
        pin.setOnClickListener(v -> ifPin(() -> ask("New 4-digit PIN", n -> {
            if (n.length() == Pin.LEN) { Pin.set(this, n); Toast.makeText(this, "PIN saved", Toast.LENGTH_SHORT).show(); }
            else Toast.makeText(this, "PIN must be 4 digits", Toast.LENGTH_SHORT).show();
        })));

        android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        Button sound = new Button(this);
        Runnable label = () -> sound.setText("Chime sound: " + (prefs.getBoolean("sound", true) ? "ON" : "OFF") + " (press to change)");
        label.run();
        sound.setOnClickListener(v -> ifPin(() -> { prefs.edit().putBoolean("sound", !prefs.getBoolean("sound", true)).apply(); label.run(); }));

        root.addView(perm); root.addView(show); root.addView(toggle); root.addView(quit); root.addView(pin); root.addView(sound);
        setContentView(root);
        show.requestFocus();
    }

    /** Run r now if no PIN is set, otherwise only after the correct PIN is typed. */
    private void ifPin(Runnable r) {
        if (!Pin.has(this)) { r.run(); return; }
        ask("Parent PIN", p -> { if (Pin.check(this, p)) r.run(); else Toast.makeText(this, "Wrong PIN", Toast.LENGTH_SHORT).show(); });
    }

    private void ask(String title, java.util.function.Consumer<String> cb) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle(title).setView(e)
                .setPositiveButton("OK", (d, w) -> cb.accept(e.getText().toString())).setNegativeButton("Cancel", null).show();
    }
}
