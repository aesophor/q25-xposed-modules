package com.q25.settings;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Starts assets/gpu-mode.sh as root: after a restart, after an update of this app, at every change of the mode, and when
 * Settings or the tile finds it not running. Needs superuser for this app. A second copy of the script ends itself.
 */
public final class GpuModeStarter extends BroadcastReceiver {
  /** From Settings, or from this app. Not exported: other apps can't send it. */
  static void start(Context c) {
    c.sendBroadcast(new Intent().setComponent(new ComponentName("com.q25.settings", GpuModeStarter.class.getName()))
        .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND));
  }

  @Override public void onReceive(Context c, Intent i) {
    PendingResult result = goAsync();
    new Thread(() -> {
      synchronized (GpuModeStarter.class) { try {  // one at a time: they write the same file
        File f = new File(c.getFilesDir(), "gpu-mode.sh");
        try (InputStream in = c.getAssets().open("gpu-mode.sh"); FileOutputStream out = new FileOutputStream(f)) { in.transferTo(out); }
        // The shell gets the text, not the file, which the next start writes again. It is read before su returns.
        Process p = new ProcessBuilder("su", "-c", "S=$(cat " + f + "); BUILD=" + BuildId.ID + " setsid sh -c \"$S\" </dev/null >/dev/null 2>&1 &").start();
        p.getOutputStream().close();
        int code = p.waitFor();
        if (code != 0) Log.w("Q25Settings", "GPU mode not started: su returned " + code);
      } catch (Exception e) {
        Log.w("Q25Settings", "GPU mode not started, no root? " + e);
      } finally { result.finish(); } }
    }, "q25-gpu-mode-start").start();
  }
}
