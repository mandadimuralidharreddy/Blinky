package com.example.blinktv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the YouTube watcher after boot / app update (only if overlay permission was granted). */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        android.util.Log.i("BlinkTV", "BootReceiver " + i.getAction());
        c.startForegroundService(new Intent(c, OverlayService.class)); // the service waits for overlay permission itself
    }
}
