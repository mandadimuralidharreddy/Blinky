package com.example.blinktv;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/** Transparent, short-lived: asks for screen-capture permission (silent once `appops set ... PROJECT_MEDIA allow` was run) and hands the result to OverlayService. */
public class CaptureActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1); }
        catch (Exception e) { android.util.Log.w("BlinkTV", "capture permission unavailable: " + e); finish(); }
    }
    @Override protected void onActivityResult(int rq, int rc, Intent d) {
        if (rc == RESULT_OK && d != null) startForegroundService(new Intent(this, OverlayService.class).setAction("PROJ").putExtra("code", rc).putExtra("data", d));
        else android.util.Log.w("BlinkTV", "capture permission denied");
        finish();
    }
}
