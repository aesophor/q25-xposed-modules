package com.q25.smartlauncher;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Fixes for the app pages and for Grid properties. HomeLabels has the one for the home screen.
 *
 * Top: an app page is one view, drawerCard (title bar + icons), inside Drawer. The card is only as tall as its content, and
 * Smart Launcher aligns it to the bottom whenever the category bar is at the bottom, with no setting for it. So after
 * each layout of Drawer, the card is moved to the top. Pages that fill the screen and search are already there.
 * The class and the id keep their real names in the release build; the code that picks the alignment does not.
 * StackFromTopOption adds the switch for it to Settings > App page.
 *
 * Grid properties (home screen and app page): whether the screen is portrait or landscape is decided in two ways. The
 * layout compares the width and height of the whole display, so a square is portrait. Settings reads
 * Configuration.orientation, which is landscape, because the status bar makes the 720x720 window wider than tall. So
 * Settings showed the landscape controls: they swap Columns with Rows (if "rotate on place" is on), name the paddings after the wrong sides, or edit
 * values that a portrait layout never reads. On a square display, the settings screen is now told it is portrait.
 */
public final class Hook implements IXposedHookLoadPackage {
  private static final String PKG = "ginlemon.flowerfree";
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static boolean installed;
  private static int cardId;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (!lp.packageName.equals(PKG)) return;
    synchronized (Hook.class) {
      if (installed) return;
      installed = true;
    }
    if (CrashFuse.isBlown(lp.appInfo.dataDir, Looper.getMainLooper().getThread())) { log("off: the launcher crashed twice within 10 minutes"); return; }
    try {
      Class<?> drawer = Class.forName("ginlemon.flower.panels.drawer.view.Drawer", false, lp.classLoader);
      Method onLayout = findOnLayout(drawer);
      XposedBridge.hookMethod(onLayout, new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
          // The method belongs to ConstraintLayout, so every other ConstraintLayout comes through here too.
          if (!drawer.isInstance(p.thisObject)) return;
          try { moveToTop((ViewGroup) p.thisObject); } catch (Throwable t) { logOnce("layout: " + t); }
          try { LayoutOrientation.seenDrawer((ViewGroup) p.thisObject); } catch (Throwable t) { logOnce("columns: " + t); }
        }
      });
      log("loaded in " + lp.processName + ": " + onLayout);
    } catch (Throwable t) { log("install failed: " + t); }
    try { StackFromTopOption.install(lp); } catch (Throwable t) { log("option install failed: " + t); }
    try { HomeLabels.install(lp.classLoader); } catch (Throwable t) { log("labels install failed: " + t); }
    try { AppPageLabels.install(lp.classLoader); } catch (Throwable t) { log("app page labels install failed: " + t); }
    try { ReattachCrash.install(lp.classLoader); } catch (Throwable t) { log("reattach install failed: " + t); }
    try { fixGridSettings(lp.classLoader); } catch (Throwable t) { log("grid settings install failed: " + t); }
  }

  private static void fixGridSettings(ClassLoader cl) throws Exception {
    Class<?> settings = Class.forName("ginlemon.flower.settings.section.SettingsSectionActivity", false, cl);
    XposedBridge.hookMethod(Activity.class.getDeclaredMethod("attachBaseContext", Context.class), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (!settings.isInstance(p.thisObject)) return;
        try { p.args[0] = portraitIfSquare((Context) p.args[0]); } catch (Throwable t) { logOnce("grid settings: " + t); }
      }
    });
  }

  private static Context portraitIfSquare(Context base) {
    if (!LayoutOrientation.isSquare(base) || LayoutOrientation.isLandscape()) return base;
    Configuration now = base.getResources().getConfiguration(), c = new Configuration();
    c.orientation = Configuration.ORIENTATION_PORTRAIT;
    // The new context starts from the system's configuration, so what the app itself may have changed is repeated.
    c.uiMode = now.uiMode;
    c.fontScale = now.fontScale;
    c.setLocales(now.getLocales());
    logOnce("grid settings: portrait");
    return base.createConfigurationContext(c);
  }

  /** Drawer inherits onLayout; the nearest class that declares it is the one to hook. */
  private static Method findOnLayout(Class<?> c) throws NoSuchMethodException {
    for (; c != null && c != ViewGroup.class; c = c.getSuperclass()) {
      try {
        return c.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class);
      } catch (NoSuchMethodException e) { /* inherited */ }
    }
    throw new NoSuchMethodException("onLayout");
  }

  private static void moveToTop(ViewGroup drawer) {
    if (cardId == 0) cardId = drawer.getResources().getIdentifier("drawerCard", "id", PKG);
    View card = cardId == 0 ? null : drawer.findViewById(cardId);
    if (card == null || card.getParent() != drawer) { logOnce("drawerCard not found"); return; }
    if (!StackFromTopOption.isOn(drawer)) return;
    // Moves the view without asking for another layout, so this cannot loop.
    int dy = drawer.getPaddingTop() - card.getTop();
    if (dy < 0) card.offsetTopAndBottom(dy);
  }

  static void log(String s) { XposedBridge.log("Q25SmartLauncher: " + s); }
  static void logOnce(String s) { if (logged.add(s)) log(s); }
}
