package com.q25.youtube;

import android.app.Activity;
import android.app.AndroidAppHelper;
import android.app.Application;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * The Q25's app area is 554x530dp, which Android calls landscape. YouTube's phone rules tie fullscreen to landscape, so
 * a fullscreen video can't be swiped away. YouTube's tablet rules (smallest width >= 600dp) allow fullscreen in any
 * orientation. So YouTube is told:
 *  - portrait, everywhere: otherwise tablet + landscape puts the suggestions beside the video;
 *  - 600dp wide, in activities only: YouTube picks its overall phone/tablet form factor from the application's value.
 * Only the values YouTube reads change; which resources Android loads does not. Only framework methods are hooked,
 * because YouTube's own names change with every release.
 */
public final class Hook implements IXposedHookLoadPackage {
  static final int TABLET_DP = 600;

  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static final Set<Class<?>> hooked = ConcurrentHashMap.newKeySet();
  private static boolean installed;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (!lp.packageName.equals("com.google.android.youtube")) return;
    synchronized (Hook.class) {
      if (installed) return;
      installed = true;
    }
    try {
      int read = XposedBridge.hookAllMethods(Resources.class, "getConfiguration", new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
          try {
            boolean ui = isUi((Resources) p.thisObject);
            Configuration c = (Configuration) p.getResult(), f = fake(c, ui);
            if (f != c) { p.setResult(f); report(ui ? "activity" : "app", c, f); }
          } catch (Throwable t) { logOnce("getConfiguration: " + t); }
        }
      }).size();
      // The new configuration is also handed out as an argument when it changes.
      XC_MethodHook arg = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
          try {
            boolean ui = p.thisObject instanceof Activity || p.thisObject instanceof View;
            if (p.args[0] != null) p.args[0] = fake((Configuration) p.args[0], ui);
          } catch (Throwable t) { logOnce("config changed: " + t); }
        }
      };
      int view = XposedBridge.hookAllMethods(View.class, "dispatchConfigurationChanged", arg).size()
          + XposedBridge.hookAllMethods(ViewGroup.class, "dispatchConfigurationChanged", arg).size();
      int callbacks = XposedBridge.hookAllMethods(Class.forName("android.content.ComponentCallbacksController"),
          "dispatchConfigurationChanged", arg).size();
      XC_MethodHook attach = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
          try { hookOverrides(p.thisObject.getClass(), arg); } catch (Throwable t) { logOnce("attach: " + t); }
        }
      };
      int app = XposedBridge.hookAllMethods(Application.class, "attach", attach).size();
      int activity = XposedBridge.hookAllMethods(Activity.class, "attach", attach).size();
      log("loaded in " + lp.processName + ": getConfiguration=" + read + " view=" + view + " callbacks=" + callbacks
          + " app=" + app + " activity=" + activity);
    } catch (Throwable t) { log("install failed: " + t); }
  }

  /** YouTube's own onConfigurationChanged runs before the framework's, so each override is hooked too. */
  private static void hookOverrides(Class<?> c, XC_MethodHook arg) {
    for (; c != null && c != Activity.class && c != Application.class; c = c.getSuperclass()) {
      if (!hooked.add(c)) return;
      XposedBridge.hookAllMethods(c, "onConfigurationChanged", arg);
    }
  }

  private static boolean isUi(Resources r) {
    Application app = AndroidAppHelper.currentApplication();
    return app != null && r != app.getResources() && r != Resources.getSystem();
  }

  /** Always a copy: changing Android's own object would also change which resources it loads. */
  private static Configuration fake(Configuration c, boolean ui) {
    boolean widen = ui && c.smallestScreenWidthDp < TABLET_DP;
    if (c.orientation == Configuration.ORIENTATION_PORTRAIT && !widen) return c;
    Configuration f = new Configuration(c);
    f.orientation = Configuration.ORIENTATION_PORTRAIT;
    if (widen) f.smallestScreenWidthDp = TABLET_DP;
    return f;
  }

  private static void report(String who, Configuration c, Configuration f) {
    if (logged.contains(who)) return;
    logged.add(who);
    log(who + " reads: orientation " + c.orientation + " -> " + f.orientation + ", sw" + c.smallestScreenWidthDp
        + " -> sw" + f.smallestScreenWidthDp);
  }

  static void log(String s) { XposedBridge.log("Q25YouTube: " + s); }
  static void logOnce(String s) { if (logged.add(s)) log(s); }
}
