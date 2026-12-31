package com.q25.mediaplayer;

import android.content.Context;
import android.content.res.Resources;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * 1. Play button. SystemUI's media player (lock screen and shade) is only 152dp high on this ROM, so the play button overlaps the
 * audio output label above it. The button sits on top of the bottom row of buttons: a smaller bottom margin moves it
 * down, into empty space.
 * 2. The shade shows the player only with quick settings expanded (hideInQuickQs). Nothing may be thrown into SystemUI, or it crashes in a loop.
 */
public class Hook implements IXposedHookLoadPackage {
  private static final String SYSTEMUI = "com.android.systemui";
  /** Space below the play button (stock: 16dp), for players lower than LOW_DP. */
  private static final float MARGIN_DP = 4, LOW_DP = 160;
  /** MediaHierarchyManager.LOCATION_QQS */
  private static final int QUICK_QS = 1;
  private static boolean hooked;

  @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
    if (hooked || !SYSTEMUI.equals(lp.packageName) || !SYSTEMUI.equals(lp.processName)) return;
    Class<?> set;
    try {
      set = Class.forName("androidx.constraintlayout.widget.ConstraintSet", false, lp.classLoader);
    } catch (Throwable t) {
      log("no ConstraintSet in this class loader");  // Vector calls twice, once without SystemUI's classes
      return;
    }
    hooked = true;
    int n = XposedBridge.hookAllMethods(set, "load", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          // load(int, Context) in this build; the library's own order is (Context, int). Not load(Context, XmlPullParser).
          Integer xml = null;
          Context context = null;
          for (Object a : p.args) {
            if (a instanceof Integer) xml = (Integer) a;
            else if (a instanceof Context) context = (Context) a;
          }
          if (xml != null && context != null) lowerPlayButton(p.thisObject, xml, context.getResources());
        } catch (Throwable t) { log("failed: " + t); }
      }
    }).size();
    log("hooked, load=" + n);
    try { hideInQuickQs(lp.classLoader); } catch (Throwable t) { log("player stays in the shade: " + t); }
  }

  /**
   * Each place for the player has a MediaHost. The one above the notifications shows only active media, so it is
   * told that there is none. Android hides it the same way after a long pause. The rest of SystemUI still knows that
   * media is active, so the player moves straight to its place in quick settings instead of unfolding.
   */
  private static void hideInQuickQs(ClassLoader cl) throws Exception {
    Class<?> host = Class.forName("com.android.systemui.media.controls.ui.MediaHost", false, cl);
    Class<?> data = Class.forName("com.android.systemui.media.controls.pipeline.MediaDataManager", false, cl);
    Field location = host.getDeclaredField("location");
    Method update = host.getDeclaredMethod("updateViewVisibility");
    Method active = data.getDeclaredMethod("hasActiveMediaOrRecommendation");
    // Set until the first question: the listeners that run later in the same call need the true answer.
    ThreadLocal<Boolean> asking = new ThreadLocal<>();
    XposedBridge.hookAllMethods(data, active.getName(), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (asking.get() == null) return;
        asking.remove();
        p.setResult(false);
      }
    });
    XposedBridge.hookAllMethods(host, update.getName(), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try { if (location.getInt(p.thisObject) == QUICK_QS) asking.set(true); }
        catch (Throwable t) { log("failed: " + t); }
      }
      @Override protected void afterHookedMethod(MethodHookParam p) { asking.remove(); }
    });
    // The question may be compiled into its caller, where a hook on it is not seen. Not in the original Xposed API.
    try { XposedBridge.class.getDeclaredMethod("deoptimizeMethod", Member.class).invoke(null, update); }
    catch (Throwable t) { log("deoptimize: " + t); }
    log("hidden above the notifications");
  }

  private static void lowerPlayButton(Object set, int xml, Resources r) throws Exception {
    if (xml != r.getIdentifier("media_session_expanded", "xml", SYSTEMUI)) return;
    float dp = r.getDisplayMetrics().density;
    int height = r.getDimensionPixelSize(r.getIdentifier("qs_media_session_height_expanded", "dimen", SYSTEMUI));
    if (height >= LOW_DP * dp) return;
    Object play = ((Map<?, ?>) get(set, "mConstraints")).get(r.getIdentifier("actionPlayPause", "id", SYSTEMUI));
    Object layout = get(play, "layout");
    field(layout, "bottomMargin").setInt(layout, Math.round(MARGIN_DP * dp));
    log("play button moved");
  }

  private static Object get(Object o, String name) throws Exception { return field(o, name).get(o); }

  private static Field field(Object o, String name) throws Exception {
    Field f = o.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f;
  }

  private static void log(String s) { XposedBridge.log("Q25MediaPlayer: " + s); }
}
