package com.q25.youtube;

import android.app.Activity;
import android.app.AndroidAppHelper;
import android.app.Application;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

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
 * The feed also picks its cards by shape: beside the title if the list is wider than tall, full width if not. The bottom
 * bar shrinks the list from 720x720 to 720x658 whenever it shows, so cards changed size while scrolling. The feed is
 * kept at least as tall as it is wide.
 * Only the values YouTube reads change; which resources Android loads does not. Only framework methods are hooked,
 * because YouTube's own names change with every release.
 */
public final class Hook implements IXposedHookLoadPackage {
  static final int TABLET_DP = 600;

  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static final Set<Class<?>> hooked = ConcurrentHashMap.newKeySet();
  private static boolean installed;
  private static int feedId = -1;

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
      int feed = XposedBridge.hookAllMethods(FrameLayout.class, "onMeasure", new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
          try {
            View v = (View) p.thisObject;
            if (v.getId() != View.NO_ID && v.getId() == feedId(v)) {
              p.args[1] = feedHeight((Integer) p.args[0], (Integer) p.args[1]);
            }
          } catch (Throwable t) { logOnce("feed: " + t); }
        }
      }).size();
      log("loaded in " + lp.processName + ": getConfiguration=" + read + " view=" + view + " callbacks=" + callbacks
          + " app=" + app + " activity=" + activity + " feed=" + feed);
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

  /** The container below YouTube's toolbar; 0 if a release renames it, which turns this fix off. */
  private static int feedId(View v) {
    if (feedId == -1) {
      feedId = v.getResources().getIdentifier("pane_fragment_contents", "id", "com.google.android.youtube");
      if (feedId == 0) logOnce("feed container not found");
    }
    return feedId;
  }

  /** Only a list that the bottom bar made slightly too short; anything shorter is a different layout. */
  private static int feedHeight(int widthSpec, int heightSpec) {
    int w = View.MeasureSpec.getSize(widthSpec), h = View.MeasureSpec.getSize(heightSpec);
    if (View.MeasureSpec.getMode(heightSpec) != View.MeasureSpec.EXACTLY || h >= w || h < w * 0.9f) return heightSpec;
    return View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY);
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
