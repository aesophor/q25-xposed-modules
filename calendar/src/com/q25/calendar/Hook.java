package com.q25.calendar;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * The Q25's app area is 554x530dp, which Android calls landscape. On a landscape phone Google Calendar loads
 * layout-land/all_in_one, which has no toolbar, and its code hides the menu and most views. So each activity gets a
 * context whose orientation is overridden to portrait. Android then loads the portrait resources, and Calendar's code
 * reads portrait too.
 * The application's own configuration stays real: the home screen widgets compute their size from it.
 * Only framework methods are hooked, because Calendar's own names change with every release.
 */
public final class Hook implements IXposedHookLoadPackage {
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static final Set<Class<?>> hooked = ConcurrentHashMap.newKeySet();
  private static boolean installed;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (!lp.packageName.equals("com.google.android.calendar")) return;
    synchronized (Hook.class) {
      if (installed) return;
      installed = true;
    }
    try {
      // The new configuration is also handed out as an argument when it changes.
      XC_MethodHook arg = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
          try { p.args[0] = portrait((Configuration) p.args[0]); } catch (Throwable t) { logOnce("config changed: " + t); }
        }
      };
      int view = XposedBridge.hookAllMethods(View.class, "dispatchConfigurationChanged", arg).size()
          + XposedBridge.hookAllMethods(ViewGroup.class, "dispatchConfigurationChanged", arg).size();
      int activity = XposedBridge.hookAllMethods(Activity.class, "attach", new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
          try {
            Context c = (Context) p.args[0];
            Configuration o = new Configuration();  // everything unset, so only the orientation is overridden
            o.orientation = Configuration.ORIENTATION_PORTRAIT;
            Context n = c.createConfigurationContext(o);
            p.args[0] = n;
            logOnce("activity orientation: " + c.getResources().getConfiguration().orientation + " -> "
                + n.getResources().getConfiguration().orientation);
          } catch (Throwable t) { logOnce("attach: " + t); }
          try { hookOverrides(p.thisObject.getClass(), arg); } catch (Throwable t) { logOnce("overrides: " + t); }
        }
      }).size();
      log("loaded in " + lp.processName + ": activity=" + activity + " view=" + view);
    } catch (Throwable t) { log("install failed: " + t); }
  }

  /**
   * Calendar's own onConfigurationChanged runs before the framework's, so each override is hooked too.
   * Not with hookAllMethods: it lists every method, which fails on classes that mention types newer than this Android.
   */
  private static void hookOverrides(Class<?> c, XC_MethodHook arg) {
    for (; c != null && c != Activity.class; c = c.getSuperclass()) {
      if (!hooked.add(c)) return;
      try {
        XposedBridge.hookMethod(c.getDeclaredMethod("onConfigurationChanged", Configuration.class), arg);
      } catch (NoSuchMethodException e) { /* not overridden here */ }
    }
  }

  /** Always a copy: the original belongs to Android. */
  private static Configuration portrait(Configuration c) {
    if (c == null || c.orientation == Configuration.ORIENTATION_PORTRAIT) return c;
    Configuration f = new Configuration(c);
    f.orientation = Configuration.ORIENTATION_PORTRAIT;
    return f;
  }

  static void log(String s) { XposedBridge.log("Q25Calendar: " + s); }
  static void logOnce(String s) { if (logged.add(s)) log(s); }
}
