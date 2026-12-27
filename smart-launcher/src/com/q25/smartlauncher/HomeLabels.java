package com.q25.smartlauncher;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Gives the labels on the home screen as much width as those on the app page.
 *
 * An app page label is as wide as its column, less 8dp. A home screen label is as wide as the icon plus at most 16dp,
 * so with few columns it wraps although there is room. The settings preview has its own icon class and gets the same.
 */
final class HomeLabels {
  private static final String CELLS = "ginlemon.flower.cellLayout.CellLayout";
  private static final String[] ICONS = {
      "ginlemon.flower.launchable.view.LaunchableView", "ginlemon.flower.settings.gridProperties.MockedLaunchableView" };

  static void install(ClassLoader cl) throws Exception {
    Class<?> cells = Class.forName(CELLS, false, cl);
    Method cellRect = findCellRect(cells);
    Class<?> preview = Class.forName(ICONS[1], false, cl);
    XC_MethodHook measure = new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        ViewGroup icon = (ViewGroup) p.thisObject;
        // Icons inside a widget or a folder have another parent and stay as they are.
        if (!cells.isInstance(icon.getParent())) return;
        try { widen((LinearLayout) icon, cellRect, icon.getClass() != preview); } catch (Throwable t) { Hook.logOnce("labels: " + t); }
      }
    };
    XC_MethodHook layout = new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        ViewGroup icon = (ViewGroup) p.thisObject;
        TextView label = cells.isInstance(icon.getParent()) ? label(icon) : null;
        if (label == null) return;
        // Only a label that is centered under the icon, as it is today, may become wider in place.
        if (Math.abs(label.getLeft() + label.getRight() - icon.getWidth()) > 2) return;
        int left = (icon.getWidth() - label.getMeasuredWidth()) / 2;
        label.layout(left, label.getTop(), left + label.getMeasuredWidth(), label.getTop() + label.getMeasuredHeight());
      }
    };
    for (String name : ICONS) {
      Class<?> c = Class.forName(name, false, cl);
      XposedBridge.hookMethod(c.getDeclaredMethod("onMeasure", int.class, int.class), measure);
      XposedBridge.hookMethod(c.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class), layout);
    }
  }

  /** The only method shaped like Rect (x, y, spanX, spanY), all in cells: where they are inside the CellLayout, in pixels. */
  private static Method findCellRect(Class<?> cells) throws NoSuchMethodException {
    Method found = null;
    for (Method m : cells.getDeclaredMethods()) {
      Class<?>[] a = m.getParameterTypes();
      if (m.getReturnType() != Rect.class || a.length != 4) continue;
      if (a[0] != float.class || a[1] != float.class || a[2] != float.class || a[3] != float.class) continue;
      if (found != null) throw new NoSuchMethodException("two cell methods");
      found = m;
    }
    if (found == null) throw new NoSuchMethodException("no cell method");
    found.setAccessible(true);
    return found;
  }

  private static void widen(LinearLayout icon, Method cellRect, boolean onHome) throws Exception {
    Rect first = (Rect) cellRect.invoke(icon.getParent(), 0f, 0f, 1f, 1f);
    Rect second = (Rect) cellRect.invoke(icon.getParent(), 1f, 0f, 1f, 1f);
    if (onHome) LayoutOrientation.seenHome(icon, first, second);
    TextView label = label(icon);
    if (label == null || label.getVisibility() == View.GONE || icon.getOrientation() != LinearLayout.VERTICAL) return;
    int gap = second.left - first.right;
    if (gap <= 0) return;  // no room, or a rotated grid
    // Half of the 8dp is on each side, rounded like the app page does it.
    int side = (int) (8 * icon.getResources().getDisplayMetrics().density + 0.5f) / 2;
    // The label sticks out of the icon by the same amount on both sides, but not over the edge of the screen.
    View grid = (View) icon.getParent();
    int out = Math.min(gap / 2 - side, Math.min(grid.getPaddingLeft(), grid.getPaddingRight()));
    int width = icon.getMeasuredWidth() + 2 * out;
    if (width <= label.getMeasuredWidth()) return;
    label.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
  }

  private static TextView label(ViewGroup icon) {
    for (int i = 0; i < icon.getChildCount(); i++) {
      if (icon.getChildAt(i) instanceof TextView) return (TextView) icon.getChildAt(i);
    }
    return null;
  }
}
