package com.q25.smartlauncher;

import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Works around a crash of Smart Launcher on the app page, probably when a folder is made:
 * "Called attach on a child which is not detached: ... no parent".
 *
 * During a layout, RecyclerView detaches its icons for a moment and attaches them again. The icon in the crash had been
 * removed completely in between, and RecyclerView refuses to attach such a view. It is now added like a new one.
 * Only a view that would have crashed the launcher is treated differently.
 */
final class ReattachCrash {
  static void install(ClassLoader cl) throws Exception {
    Class<?> recycler = Class.forName("androidx.recyclerview.widget.RecyclerView", false, cl);
    // ChildHelper, found by its attach method, because its name changes with every release.
    Method attach = null, add = null;
    for (Field f : recycler.getDeclaredFields()) {
      if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
      Method m = find(f.getType(), View.class, int.class, ViewGroup.LayoutParams.class, boolean.class);
      if (m == null) continue;
      if (attach != null && !attach.equals(m)) throw new NoSuchMethodException("two attach methods");
      attach = m;
      add = find(f.getType(), View.class, int.class, boolean.class);
    }
    if (attach == null || add == null) throw new NoSuchMethodException("attach " + attach + ", add " + add);
    Field holder = findHolder(Class.forName("androidx.recyclerview.widget.RecyclerView$LayoutParams", false, cl));
    Method addView = add;
    XposedBridge.hookMethod(attach, new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          View view = (View) p.args[0];
          if (view.getParent() != null || !(holder.getDeclaringClass().isInstance(view.getLayoutParams()))) return;
          Object h = holder.get(view.getLayoutParams());
          if (h == null) return;
          // The flags have no readable names, but toString, which also writes the crash message, spells them out.
          String state = h.toString();
          if (state.contains(" tmpDetached") || state.contains(" ignored") || !state.contains(" no parent")) return;
          addView.invoke(p.thisObject, view, p.args[1], p.args[3]);
          p.setResult(null);
          Hook.log("reattach: prevented a crash: " + state);
        } catch (Throwable t) { Hook.logOnce("reattach: " + t); }
      }
    });
    Hook.log("reattach: " + attach);
  }

  /** The only void method with these parameters, or null. */
  private static Method find(Class<?> c, Class<?>... args) throws NoSuchMethodException {
    Method found = null;
    for (Method m : c.getDeclaredMethods()) {
      if (m.getReturnType() != void.class || Modifier.isStatic(m.getModifiers()) || Modifier.isAbstract(m.getModifiers())) continue;
      if (!java.util.Arrays.equals(m.getParameterTypes(), args)) continue;
      if (found != null) throw new NoSuchMethodException("two methods in " + c);
      found = m;
    }
    if (found != null) found.setAccessible(true);
    return found;
  }

  /** The other fields of LayoutParams are a Rect and booleans. */
  private static Field findHolder(Class<?> params) throws NoSuchFieldException {
    for (Field f : params.getDeclaredFields()) {
      if (Modifier.isStatic(f.getModifiers()) || !f.getType().getName().startsWith("androidx.recyclerview.")) continue;
      f.setAccessible(true);
      return f;
    }
    throw new NoSuchFieldException("holder");
  }
}
