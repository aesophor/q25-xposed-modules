package com.q25.settings;

import android.content.ContentResolver;
import android.net.Uri;
import android.provider.Settings;

/** The GPU mode that ksu-module/service.sh has set. Settings and the tile both show this, not what was asked for. */
final class GpuMode {
  static final String DEFAULT = "default", PERFORMANCE = "performance";
  private static final String STATE = "q25_gpu_state";  // "<mode>@<number of the start>"
  static final Uri STATE_URI = Settings.Global.getUriFor(STATE);

  /** DEFAULT, PERFORMANCE, or null if the module isn't running or could not set the clock. */
  static String current(ContentResolver r) {
    String state = Settings.Global.getString(r, STATE), boot = "@" + Settings.Global.getString(r, Settings.Global.BOOT_COUNT);
    if (state == null || !state.endsWith(boot)) return null;
    String mode = state.substring(0, state.length() - boot.length());
    return mode.equals(DEFAULT) || mode.equals(PERFORMANCE) ? mode : null;
  }

  private GpuMode() {}
}
