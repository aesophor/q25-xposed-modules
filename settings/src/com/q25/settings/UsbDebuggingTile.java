package com.q25.settings;

import android.net.Uri;
import android.provider.Settings;

/** Switches USB debugging. On a locked phone it asks for the unlock first, so nobody else can open adb. */
public final class UsbDebuggingTile extends SwitchTile {
  @Override public void onClick() {
    if (isLocked()) unlockAndRun(this::toggle);
    else toggle();
  }

  @Override Boolean isOn() { return Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1; }
  @Override Uri uri() { return Settings.Global.getUriFor(Settings.Global.ADB_ENABLED); }
  @Override String name() { return Hook.USB_DEBUGGING; }
  @Override String value(boolean on) { return on ? "1" : "0"; }
  @Override String subtitle(Boolean on) { return null; }
}
