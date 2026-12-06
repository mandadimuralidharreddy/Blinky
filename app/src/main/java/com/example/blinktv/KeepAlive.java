package com.example.blinktv;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Intent;

/** Safety net: every ~15 min (and after reboot) make sure the YouTube watcher service is alive. */
public class KeepAlive extends JobService {
    @Override public boolean onStartJob(JobParameters p) {
        startForegroundService(new Intent(this, OverlayService.class)); // no-op if it is already running
        return false;
    }
    @Override public boolean onStopJob(JobParameters p) { return false; }
}
