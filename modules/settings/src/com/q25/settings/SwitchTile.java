package com.q25.settings;

import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A quick settings tile that switches something this app may not change itself. It asks Settings, where Hook answers, so
 * it needs no permissions.
 */
abstract class SwitchTile extends TileService {
  private static final ExecutorService worker = Executors.newSingleThreadExecutor();  // one change after the other
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ContentObserver observer = new ContentObserver(main) {
    @Override public void onChange(boolean self) { show(); }
  };
  private int pending;  // taps not done yet; main thread only, like wanted
  private boolean wanted;  // what the last of them asked for

  /** Whether it is on, or null if it can't be switched. */
  abstract Boolean isOn();
  /** The setting to watch. */
  abstract Uri uri();
  /** What Hook.hookTiles knows it by. */
  abstract String name();
  abstract String value(boolean on);
  /** Null for the system's own On / Off. */
  abstract String subtitle(Boolean on);

  @Override public void onStartListening() {
    getContentResolver().registerContentObserver(uri(), false, observer);
    show();
  }

  @Override public void onStopListening() { getContentResolver().unregisterContentObserver(observer); }

  @Override public void onClick() { toggle(); }

  final void toggle() {
    Boolean on = shown();
    if (on == null) { show(); return; }
    wanted = !on;
    pending++;
    show();  // at once: Settings may have to be started first
    String value = value(wanted);
    worker.execute(() -> {
      boolean done = ask(value);
      main.post(() -> {
        pending--;
        if (!done) Toast.makeText(this, "Not changed. See the log of Q25Settings.", Toast.LENGTH_LONG).show();
        show();
      });
    });
  }

  private boolean ask(String value) {
    try {
      Bundle b = getContentResolver().call(Uri.parse("content://" + Hook.TILE_PROVIDER), name(), value, null);
      if (b != null && b.getBoolean(name())) return true;
      Log.w("Q25Settings", name() + " not changed");
    } catch (Exception e) { Log.w("Q25Settings", name() + " not changed", e); }
    return false;
  }

  /** After a tap, what it asked for, so that a second tap undoes the first even before that one is done. */
  private Boolean shown() { return pending > 0 ? (Boolean) wanted : isOn(); }

  private void show() {
    Tile t = getQsTile();
    if (t == null) return;
    Boolean on = shown();
    t.setState(on == null ? Tile.STATE_UNAVAILABLE : on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
    t.setSubtitle(subtitle(on));
    t.updateTile();
  }
}
