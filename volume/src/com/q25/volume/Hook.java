package com.q25.volume;

import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.media.AudioAttributes;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/**
 * In system_server, the media volume gets 20 steps instead of 15. The volume keys, the slider, apps and Bluetooth
 * all use them; the audio policy below still gets 0 to 15. In SystemUI, each slider gets its percentage.
 */
public class Hook implements IXposedHookLoadPackage {
  private static final int STREAM_RING = 2, STREAM_MUSIC = 3;
  private static final int DEVICE_WIRED_HEADSET = 4, DEVICE_WIRED_HEADPHONE = 8;
  private static final String LABEL_TAG = "q25_volume_percent";

  private static final Set<String> logged = new HashSet<>();
  /** The media volume has 20 steps now. */
  private static volatile boolean raised;
  private static boolean panelHooked;

  @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
    try {
      if ("android".equals(lp.packageName)) hookSystem(lp.classLoader);
      else if ("com.android.systemui".equals(lp.packageName)
          && "com.android.systemui".equals(lp.processName) && !panelHooked) hookPanel(lp.classLoader);
    } catch (Throwable t) { log("install failed in " + lp.processName + ": " + t); }
  }

  // ---------------------------------------------------------------- system_server

  private static void hookSystem(ClassLoader cl) throws Throwable {
    Class<?> service = Class.forName("com.android.server.audio.AudioService", false, cl);
    Class<?> stream = Class.forName("com.android.server.audio.AudioService$VolumeStreamState", false, cl);
    Class<?> dose = Class.forName("com.android.server.audio.SoundDoseHelper", false, cl);
    Class<?> audio = Class.forName("android.media.AudioSystem");
    Field maxVolumes = field(service, "MAX_STREAM_VOLUME"), defaults = field(audio, "DEFAULT_STREAM_VOLUME");
    Field indexMax = field(stream, "mIndexMax"), safeIndex = field(dose, "mSafeMediaVolumeIndex");

    // Everything below AudioService keeps the stock 15 steps: see Steps.TABLE_MAX. These are native methods, so
    // no caller can have them compiled in.
    int init = XposedBridge.hookAllMethods(audio, "initStreamVolume", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if ((Integer) p.args[0] == STREAM_MUSIC) p.args[2] = Math.min((Integer) p.args[2], Steps.TABLE_MAX);
      }
    }).size();
    XC_MethodHook toTable = new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (raised && (Integer) p.args[0] == STREAM_MUSIC) p.args[1] = Steps.toTable((Integer) p.args[1]);
      }
    };
    int set = XposedBridge.hookAllMethods(audio, "setStreamVolumeIndex", toTable).size();
    int db = XposedBridge.hookAllMethods(audio, "getStreamVolumeDB", toTable).size();
    int group = XposedBridge.hookAllMethods(audio, "setVolumeIndexForAttributes", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          if (raised && ((AudioAttributes) p.args[0]).getVolumeControlStream() == STREAM_MUSIC) {
            p.args[1] = Steps.toTable((Integer) p.args[1]);
          }
        } catch (Throwable t) { logOnce("group: " + t); }
      }
    }).size();
    String nativeHooks = "init=" + init + " set=" + set + " db=" + db + " group=" + group;
    if (init == 0 || set == 0 || db == 0 || group == 0) {
      log("not loaded, the steps would be silent above 75%: " + nativeHooks);
      return;
    }

    // Small methods may be compiled into their callers, where a hook on them is not seen.
    for (Constructor<?> c : service.getDeclaredConstructors()) deoptimize(c);
    int callers = deoptimizeAll(stream, "applyDeviceVolume_syncVSS") + deoptimizeAll(stream, "applyAllVolumes");
    deoptimizeAll(dose, "initSafeMediaVolumeIndex");

    // The limits have been read by now, and the streams are about to be made from them.
    int steps = XposedBridge.hookAllMethods(service, "createStreamStates", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          int[] max = (int[]) maxVolumes.get(null), def = (int[]) defaults.get(null);
          if (max[STREAM_MUSIC] != Steps.TABLE_MAX) {
            log("media steps left alone: " + max[STREAM_MUSIC]);
            return;
          }
          if (def[STREAM_MUSIC] > 0) def[STREAM_MUSIC] = def[STREAM_MUSIC] * Steps.MEDIA_MAX / Steps.TABLE_MAX;
          max[STREAM_MUSIC] = Steps.MEDIA_MAX;
          raised = true;
          log("media steps: " + Steps.TABLE_MAX + " -> " + Steps.MEDIA_MAX);
        } catch (Throwable t) { logOnce("steps: " + t); }
      }
    }).size();

    int bluetooth = XposedBridge.hookAllMethods(stream, "getAbsoluteVolumeIndex", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          int max = (indexMax.getInt(p.thisObject) + 5) / 10;
          if (max == Steps.MEDIA_MAX || max == Steps.TABLE_MAX) {
            p.setResult(Steps.absoluteIndex((Integer) p.args[0], max));
          }
        } catch (Throwable t) { logOnce("bluetooth: " + t); }
      }
    }).size();

    // Wired headphones have a fixed step as their limit; the other devices' is worked out from the loudness.
    int safe = XposedBridge.hookAllMethods(dose, "getSafeDeviceMediaVolumeIndex", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          int device = (Integer) p.args[0];
          if (!raised || device != DEVICE_WIRED_HEADSET && device != DEVICE_WIRED_HEADPHONE) return;
          int index = (Integer) p.getResult();
          if (index == safeIndex.getInt(p.thisObject)) p.setResult(Steps.safeIndex(index));
        } catch (Throwable t) { logOnce("safe volume: " + t); }
      }
    }).size();
    log("loaded in system_server: " + nativeHooks + " steps=" + steps + " bluetooth=" + bluetooth + " callers=" + callers
        + " safe=" + safe);
  }

  // ---------------------------------------------------------------- SystemUI

  private static void hookPanel(ClassLoader cl) throws Throwable {
    Class<?> dialog = Class.forName("com.android.systemui.volume.VolumeDialogImpl", false, cl);
    int init = XposedBridge.hookAllMethods(dialog, "initRow", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { addLabel(p.args[0]); } catch (Throwable t) { logOnce("label: " + t); }
      }
    }).size();
    int update = XposedBridge.hookAllMethods(dialog, "updateVolumeRowH", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { updateLabel(p.args[0]); } catch (Throwable t) { logOnce("percentage: " + t); }
      }
    }).size();
    panelHooked = true;
    log("loaded in com.android.systemui: initRow=" + init + " updateVolumeRowH=" + update);
  }

  /** Inside the row and directly above its slider, so it moves, fades and themes with the panel. */
  private static void addLabel(Object row) throws Throwable {
    View slider = (View) get(row, "slider");
    View frame = (View) slider.getParent();
    LinearLayout column = (LinearLayout) frame.getParent();
    if (column.findViewWithTag(LABEL_TAG) != null) return;
    TextView label = new TextView(column.getContext());
    label.setTag(LABEL_TAG);
    label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
    label.setGravity(Gravity.CENTER);
    label.setSingleLine();
    label.setIncludeFontPadding(false);
    TypedArray a = column.getContext().obtainStyledAttributes(new int[] {android.R.attr.textColorPrimary});
    ColorStateList color = a.getColorStateList(0);
    a.recycle();
    if (color != null) label.setTextColor(color);
    float dp = column.getResources().getDisplayMetrics().density;
    label.setPadding(0, Math.round(3 * dp), 0, Math.round(6 * dp));
    column.addView(label, column.indexOfChild(frame), new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
  }

  private static void updateLabel(Object row) throws Throwable {
    Object state = get(row, "ss");
    TextView label = ((View) get(row, "view")).findViewWithTag(LABEL_TAG);
    if (state == null || label == null) return;
    // Like the slider: muted is 0, except for the ringer, whose level already says so.
    boolean muted = (Boolean) get(state, "muted") && (Integer) get(row, "stream") != STREAM_RING;
    String text = Steps.percent(muted ? 0 : (Integer) get(state, "level"), (Integer) get(state, "levelMax")) + "%";
    if (!text.contentEquals(label.getText())) label.setText(text);
  }

  // ---------------------------------------------------------------- helpers

  private static Object get(Object o, String name) throws Throwable { return field(o.getClass(), name).get(o); }

  private static Field field(Class<?> c, String name) throws Throwable {
    Field f = c.getDeclaredField(name);
    f.setAccessible(true);
    return f;
  }

  private static int deoptimizeAll(Class<?> c, String name) {
    int n = 0;
    for (Method m : c.getDeclaredMethods()) if (m.getName().equals(name) && deoptimize(m)) n++;
    return n;
  }

  /** Part of LSPosed and Vector, not of the original Xposed API. */
  private static boolean deoptimize(Member m) {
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

  private static void log(String s) { XposedBridge.log("Q25Volume: " + s); }
  private static synchronized void logOnce(String s) { if (logged.add(s)) log(s); }
}
