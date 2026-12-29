package com.q25.volume;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/**
 * 5% media volume steps on top of Android's own 15: see Steps. Everything Android and its Bluetooth app save is a
 * stock volume at any moment, so the module can be turned off at any time.
 */
public class Hook implements IXposedHookLoadPackage {
  static final int STREAM_MUSIC = 3;
  /** getLastAudibleStreamVolume(this) gives the index x 10. Without the hook in system_server it throws. */
  static final int ASK_RAW = 0x51250000 | STREAM_MUSIC;

  private static final Set<String> done = new HashSet<>();
  private static final Set<String> logged = new HashSet<>();

  @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
    // Other packages can be loaded into these processes too. system_server's process has more than one name.
    if (!lp.packageName.equals("android") && !lp.packageName.equals(lp.processName) || done.contains(lp.packageName)) return;
    try {
      switch (lp.packageName) {
        case "android": SystemServer.hook(lp.classLoader); break;
        case "com.android.systemui": Panel.hook(lp.classLoader); break;
        case "com.android.bluetooth": Bluetooth.hook(lp.classLoader); break;
        default: return;
      }
      done.add(lp.packageName);
    } catch (Throwable t) { log("install failed in " + lp.processName + ": " + t); }
  }

  /** The media volume's index x 10; -1 if system_server has no hook, and the volume is the stock one. */
  static int askRaw(Object audioManager) {
    try {
      Method m = audioManager.getClass().getMethod("getLastAudibleStreamVolume", int.class);
      return (Integer) m.invoke(audioManager, ASK_RAW);
    } catch (Throwable t) {
      logOnce("no fine volume: " + (t.getCause() != null ? t.getCause() : t));
      return -1;
    }
  }

  static Object get(Object o, String name) throws Throwable { return field(o.getClass(), name).get(o); }

  static Field field(Class<?> c, String name) throws Throwable {
    for (Class<?> k = c; k != null; k = k.getSuperclass()) {
      try {
        Field f = k.getDeclaredField(name);
        f.setAccessible(true);
        return f;
      } catch (NoSuchFieldException e) { /* look in the parent */ }
    }
    throw new NoSuchFieldException(c.getName() + "." + name);
  }

  static Method method(Class<?> c, String name, Class<?>... types) throws Throwable {
    Method m = c.getDeclaredMethod(name, types);
    m.setAccessible(true);
    return m;
  }

  /** Hooks a method that has to be there. */
  static void hook(Class<?> c, String name, XC_MethodHook h) throws Throwable {
    if (XposedBridge.hookAllMethods(c, name, h).isEmpty()) throw new NoSuchMethodException(c.getName() + "." + name);
  }

  /** Small methods may be compiled into their callers, where a hook on them is not seen. */
  static void deoptimize(Class<?> c, String name) {
    int n = 0;
    for (Method m : c.getDeclaredMethods()) if (m.getName().equals(name) && deoptimize(m)) n++;
    if (n == 0) logOnce("not deoptimized: " + c.getSimpleName() + "." + name);
  }

  /** Part of LSPosed and Vector, not of the original Xposed API. */
  static boolean deoptimize(Member m) {
    try {
      Method d = XposedBridge.class.getDeclaredMethod("deoptimizeMethod", Member.class);
      d.setAccessible(true);
      d.invoke(null, m);
      return true;
    } catch (Throwable t) {
      logOnce("deoptimize: " + t);
      return false;
    }
  }

  static void log(String s) { XposedBridge.log("Q25Volume: " + s); }
  static synchronized void logOnce(String s) { if (logged.add(s)) log(s); }
}
