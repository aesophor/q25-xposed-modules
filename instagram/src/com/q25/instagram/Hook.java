package com.q25.instagram;

import android.app.Application;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Instagram tablet layout. Hooks only a framework method: Meta's own class names change with every release.
 * Links between Instagram, Threads and Muse need no hook as long as all three are the Play (Meta-signed) versions.
 */
public final class Hook implements IXposedHookLoadPackage {
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static boolean installed;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (!lp.packageName.equals("com.instagram.android")) return;
    synchronized (Hook.class) {
      if (installed) return;
      installed = true;
    }
    try {
      int n = XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
          try { Tablet.install((Application) p.thisObject); } catch (Throwable t) { logOnce("tablet: " + t); }
        }
      }).size();
      log("loaded in " + lp.processName + ": attach=" + n);
    } catch (Throwable t) { log("install failed: " + t); }
  }

  static void log(String s) { XposedBridge.log("Q25Instagram: " + s); }
  static void logOnce(String s) { if (logged.add(s)) log(s); }
}
