package com.q25.mediaplayer;

import android.content.Context;
import android.content.res.Resources;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Field;
import java.util.Map;

/**
 * SystemUI's media player (lock screen and shade) is only 152dp high on this ROM, so the play button overlaps the
 * audio output label above it. The button sits on top of the bottom row of buttons: a smaller bottom margin moves it
 * down, into empty space. Nothing may be thrown into SystemUI, or it crashes in a loop.
 */
public class Hook implements IXposedHookLoadPackage {
  private static final String SYSTEMUI = "com.android.systemui";
  /** Space below the play button (stock: 16dp), for players lower than LOW_DP. */
  private static final float MARGIN_DP = 4, LOW_DP = 160;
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
          if (!(p.args[0] instanceof Integer)) return;  // load(Context, XmlPullParser)
          lowerPlayButton(p.thisObject, (Integer) p.args[0], ((Context) p.args[1]).getResources());
        } catch (Throwable t) { log("failed: " + t); }
      }
    }).size();
    log("hooked, load=" + n);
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
