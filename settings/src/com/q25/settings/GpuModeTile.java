package com.q25.settings;

import android.net.Uri;

/** Switches the GPU mode. */
public final class GpuModeTile extends SwitchTile {
  @Override public void onStartListening() {
    super.onStartListening();
    if (isOn() == null) GpuModeStarter.start(this);  // the tile changes once it runs
  }

  @Override Boolean isOn() {
    String mode = GpuMode.current(getContentResolver());
    return mode == null ? null : (Boolean) mode.equals(GpuMode.PERFORMANCE);
  }

  @Override Uri uri() { return GpuMode.STATE_URI; }
  @Override String name() { return Hook.GPU_MODE; }
  @Override String value(boolean on) { return on ? GpuMode.PERFORMANCE : GpuMode.DEFAULT; }
  @Override String subtitle(Boolean on) {
    return on == null ? GpuMode.failed(getContentResolver()) ? "Could not set" : "Needs root" : on ? "Performance" : "Default";
  }
}
