package com.q25.instagram;

import android.app.Activity;
import android.app.Application;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;

/**
 * Makes Instagram lay out as a tablet (smallest width >= 600dp) by lowering the density of its own resources only.
 * The system density stays as it is. Same method as q25toolbox/tools/metapatch-hook.
 */
final class Tablet implements Application.ActivityLifecycleCallbacks {
  /** 720 px / 192 dpi = 600dp */
  static final int DPI = 192;

  static void install(Application app) {
    apply(app.getResources(), "app");
    app.registerActivityLifecycleCallbacks(new Tablet());
  }

  private static void apply(Resources r, String where) {
    try {
      Configuration c = r.getConfiguration();
      int sys = c.densityDpi, sw = c.smallestScreenWidthDp;  // c is live: updateConfiguration changes it
      if (sys <= DPI) return;
      Configuration n = new Configuration(c);
      n.densityDpi = DPI;
      n.screenWidthDp = c.screenWidthDp * sys / DPI;
      n.screenHeightDp = c.screenHeightDp * sys / DPI;
      n.smallestScreenWidthDp = c.smallestScreenWidthDp * sys / DPI;
      r.updateConfiguration(n, r.getDisplayMetrics());
      Hook.logOnce("tablet " + where + ": " + sys + " -> " + r.getConfiguration().densityDpi + " dpi, sw"
          + sw + " -> sw" + r.getConfiguration().smallestScreenWidthDp);
    } catch (Throwable t) { Hook.logOnce("tablet " + where + ": " + t); }
  }

  @Override public void onActivityPreCreated(Activity a, Bundle b) { apply(a.getResources(), "activity create"); }
  @Override public void onActivityResumed(Activity a) { apply(a.getResources(), "activity resume"); }
  @Override public void onActivityCreated(Activity a, Bundle b) {}
  @Override public void onActivityStarted(Activity a) {}
  @Override public void onActivityPaused(Activity a) {}
  @Override public void onActivityStopped(Activity a) {}
  @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
  @Override public void onActivityDestroyed(Activity a) {}
}
