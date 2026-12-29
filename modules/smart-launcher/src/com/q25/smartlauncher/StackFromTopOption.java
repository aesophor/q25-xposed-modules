package com.q25.smartlauncher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Adds "[xposed] Stack apps from top" under "Stack apps from bottom" in Settings > App page > Advanced settings.
 *
 * The page is a list of option objects. The new option is a copy of the "Stack apps from bottom" object with another
 * title and another preference, so Smart Launcher draws it and saves it by itself. The method that builds the list is
 * found by the title it uses, because its name changes with every release.
 */
final class StackFromTopOption {
  private static final String TITLE = "[xposed] Stack apps from top";
  private static final String KEY = "q25StackFromTop", BOTTOM_KEY = "stackFromBottom";
  private static final int TITLE_ID = 0x51250001;  // not a real resource; getText and getString answer for it
  private static final AtomicBoolean started = new AtomicBoolean();

  private static SharedPreferences prefs;
  private static WeakReference<View> lastDrawer = new WeakReference<>(null);
  // SharedPreferences keeps only a weak reference to its listeners, so this field has to hold it.
  private static final SharedPreferences.OnSharedPreferenceChangeListener listener = (p, key) -> {
    View v = lastDrawer.get();
    if (v != null && KEY.equals(key)) v.post(v::requestLayout);
  };

  /** Called on the main thread, at every layout of the drawer. */
  static boolean isOn(View drawer) {
    if (prefs == null) {
      prefs = drawer.getContext().getSharedPreferences(drawer.getContext().getPackageName(), 0);
      prefs.registerOnSharedPreferenceChangeListener(listener);
    }
    if (lastDrawer.get() != drawer) lastDrawer = new WeakReference<>(drawer);
    return prefs.getBoolean(KEY, true);
  }

  static void install(LoadPackageParam lp) throws Exception {
    // Resource ids can be looked up once there is an activity. The search takes a moment, so the option is missing if
    // Settings > App page is opened right after the launcher starts; it is there the next time.
    XposedBridge.hookMethod(Activity.class.getDeclaredMethod("onCreate", Bundle.class), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (started.getAndSet(true)) return;
        Resources res = ((Activity) p.thisObject).getResources();
        new Thread(() -> {
          try { hookList(lp, res); } catch (Throwable t) { Hook.log("option: " + t); }
        }, "q25-option").start();
      }
    });
  }

  private static void hookList(LoadPackageParam lp, Resources res) throws Exception {
    int bottomTitle = res.getIdentifier("stackFromBottomTitle", "string", lp.packageName);
    if (bottomTitle == 0) throw new IllegalStateException("no stackFromBottomTitle");
    XC_MethodHook title = new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if ((Integer) p.args[0] == TITLE_ID) p.setResult(TITLE);
      }
    };
    XC_MethodHook add = new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          if (p.getResult() instanceof List) addOption((List<?>) p.getResult(), bottomTitle);
        } catch (Throwable t) { Hook.logOnce("option: " + t); }
      }
    };
    List<Method> builders = new ArrayList<>();
    for (String name : DexSearch.methodsUsing(lp.appInfo.sourceDir, bottomTitle)) {
      int i = name.indexOf('#');
      if (name.startsWith("<", i + 1)) continue;  // a constructor or a static initializer returns nothing
      for (Method m : Class.forName(name.substring(0, i), false, lp.classLoader).getDeclaredMethods()) {
        if (m.getName().equals(name.substring(i + 1)) && !Modifier.isAbstract(m.getModifiers())) builders.add(m);
      }
    }
    if (builders.isEmpty()) throw new NoSuchMethodException("no method uses the title");
    // The title first: an option without its title would crash the page.
    XposedBridge.hookMethod(Resources.class.getMethod("getText", int.class), title);
    XposedBridge.hookMethod(Resources.class.getMethod("getString", int.class), title);
    for (Method m : builders) XposedBridge.hookMethod(m, add);
    Hook.log("option: " + builders);
  }

  /** The options under "Advanced settings" are a List field of one of the page's options. */
  private static void addOption(List<?> page, int bottomTitle) throws Exception {
    for (Object group : page) {
      if (group == null) continue;
      for (Field f : fields(group)) {
        if (f.getType() != List.class || f.get(group) == null) continue;
        List<Object> options = new ArrayList<>((List<?>) f.get(group));
        for (int i = 0; i < options.size(); i++) {
          if (!hasTitle(options.get(i), bottomTitle)) continue;
          options.add(i + 1, copy(options.get(i), bottomTitle));
          f.set(group, options);
          return;
        }
      }
    }
  }

  private static boolean hasTitle(Object option, int title) throws Exception {
    if (option != null) for (Field f : fields(option)) if (f.getType() == int.class && f.getInt(option) == title) return true;
    return false;
  }

  private static Object copy(Object bottom, int bottomTitle) throws Exception {
    Class<?> unsafe = Class.forName("sun.misc.Unsafe");
    Field theUnsafe = unsafe.getDeclaredField("theUnsafe");
    theUnsafe.setAccessible(true);
    Object top = unsafe.getMethod("allocateInstance", Class.class).invoke(theUnsafe.get(null), bottom.getClass());
    boolean hasKey = false, hasPref = false;
    for (Field f : fields(bottom)) {
      Object v = f.get(bottom);
      Constructor<?> pref;
      if (f.getType() == int.class && (Integer) v == bottomTitle) v = TITLE_ID;
      else if (BOTTOM_KEY.equals(v)) { v = KEY; hasKey = true; }
      else if (v != null && (pref = prefConstructor(v.getClass())) != null) { v = pref.newInstance(KEY, true); hasPref = true; }
      f.set(top, v);
    }
    // Without its own preference, the new switch would change "Stack apps from bottom".
    if (!hasKey || !hasPref) throw new IllegalStateException("unknown option class " + bottom.getClass());
    return top;
  }

  /** The class of an on/off preference has a constructor (key, default). */
  private static Constructor<?> prefConstructor(Class<?> c) {
    try {
      Constructor<?> k = c.getDeclaredConstructor(String.class, boolean.class);
      k.setAccessible(true);
      return k;
    } catch (NoSuchMethodException e) { return null; }
  }

  private static List<Field> fields(Object o) {
    List<Field> all = new ArrayList<>();
    for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
      if (c.getName().startsWith("java.")) break;
      for (Field f : c.getDeclaredFields()) {
        if (Modifier.isStatic(f.getModifiers())) continue;
        f.setAccessible(true);
        all.add(f);
      }
    }
    return all;
  }
}
