package com.q25.smartlauncher;

import android.text.TextPaint;
import android.view.View;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.text.BreakIterator;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Keeps a long word on one line on the app page: "Authenticator" was a few pixels too wide for its column, so its last
 * letter went to the next line. Such a label is drawn a little narrower. The others stay as they are.
 */
final class AppPageLabels {
  private static final float NARROWEST = 0.8f;  // a word that needs less than this is broken as before

  static void install(ClassLoader cl) throws Exception {
    Class<?> item = Class.forName("ginlemon.flower.panels.drawer.view.DrawerItemView", false, cl);
    // DrawerItemView inherits onMeasure, so every other TextView comes through here too.
    Method onMeasure = TextView.class.getDeclaredMethod("onMeasure", int.class, int.class);
    XposedBridge.hookMethod(onMeasure, new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (!item.isInstance(p.thisObject)) return;
        try { fit((TextView) p.thisObject, (Integer) p.args[0]); } catch (Throwable t) { Hook.logOnce("app page labels: " + t); }
      }
    });
    // The label has a fixed size, so a new text alone would not be measured and would keep the scale of the old one.
    Method setText = TextView.class.getDeclaredMethod("setText", CharSequence.class, TextView.BufferType.class);
    XposedBridge.hookMethod(setText, new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        if (item.isInstance(p.thisObject)) ((TextView) p.thisObject).requestLayout();
      }
    });
  }

  /** Views are reused for other apps, so the scale is worked out again at every measure. */
  private static void fit(TextView label, int widthSpec) {
    if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.UNSPECIFIED) return;
    int room = View.MeasureSpec.getSize(widthSpec) - label.getCompoundPaddingLeft() - label.getCompoundPaddingRight();
    float scale = 1;
    if (room > 0) {
      TextPaint paint = new TextPaint(label.getPaint());
      paint.setTextScaleX(1);
      float word = longestWord(label.getText().toString(), paint);
      // One pixel less, because letter widths are rounded differently at another scale.
      if (word > room) scale = (room - 1) / word;
      if (scale < NARROWEST) scale = 1;
    }
    if (label.getTextScaleX() != scale) label.setTextScaleX(scale);
  }

  /** The widest part that has no place for a line break. In Chinese that is about one character. */
  private static float longestWord(String s, TextPaint paint) {
    BreakIterator breaks = BreakIterator.getLineInstance();
    breaks.setText(s);
    float widest = 0;
    for (int from = breaks.first(), to = breaks.next(); to != BreakIterator.DONE; from = to, to = breaks.next()) {
      widest = Math.max(widest, paint.measureText(s.substring(from, to).trim()));
    }
    return widest;
  }
}
