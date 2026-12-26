package com.q25.settings;

import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

/**
 * Quick settings tile that switches USB debugging. Like GpuModeTile, it asks Settings to do it, so it needs no permission
 * of its own. On a locked phone it asks for the unlock first, so nobody else can open adb.
 */
public final class UsbDebuggingTile extends TileService {
  private final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
    @Override public void onChange(boolean self) { show(); }
  };

  @Override public void onStartListening() {
    getContentResolver().registerContentObserver(Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, observer);
    show();
  }

  @Override public void onStopListening() { getContentResolver().unregisterContentObserver(observer); }

  @Override public void onClick() {
    if (isLocked()) unlockAndRun(this::toggle);
    else toggle();
  }

  private void toggle() {
    String on = isOn() ? "0" : "1";
    new Thread(() -> {  // Settings may have to be started first; the observer updates the tile
      try {
        Bundle done = getContentResolver().call(Uri.parse("content://" + Hook.TILE_PROVIDER), Hook.USB_DEBUGGING, on, null);
        if (done == null || !done.getBoolean(Hook.USB_DEBUGGING)) Log.w("Q25Settings", "USB debugging not changed");
      } catch (Exception e) { Log.w("Q25Settings", "USB debugging not changed", e); }
    }, "q25-usb-debugging").start();
  }

  private boolean isOn() { return Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1; }

  private void show() {
    Tile t = getQsTile();
    if (t == null) return;
    t.setState(isOn() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
    t.setSubtitle(null);  // the system shows its own On / Off
    t.updateTile();
  }
}
