package com.q25.settings;

import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

/**
 * Quick settings tile that switches the GPU mode. It runs in this module's own app, which may not write the GPU clock,
 * so it asks Settings, where Hook answers.
 */
public final class GpuModeTile extends TileService {
  @Override public void onStartListening() {
    show(isPerformance());
  }

  private boolean isPerformance() {
    return Hook.GPU_PERFORMANCE.equals(Settings.Global.getString(getContentResolver(), Hook.GPU_MODE));
  }

  @Override public void onClick() {
    boolean performance = !isPerformance();  // not from the tile, which can be out of date
    new Thread(() -> {  // Settings may have to be started first
      try {
        Bundle done = getContentResolver().call(Uri.parse("content://" + Hook.TILE_PROVIDER), Hook.GPU_MODE,
            performance ? Hook.GPU_PERFORMANCE : Hook.GPU_DEFAULT, null);
        if (done != null && done.getBoolean(Hook.GPU_MODE)) { show(performance); return; }
        Log.w("Q25Settings", "GPU mode not changed");
      } catch (Exception e) { Log.w("Q25Settings", "GPU mode not changed", e); }
    }, "q25-gpu-mode").start();
  }

  private void show(boolean performance) {
    Tile t = getQsTile();
    if (t == null) return;
    t.setState(performance ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
    t.setSubtitle(performance ? "Performance" : "Default");
    t.updateTile();
  }
}
