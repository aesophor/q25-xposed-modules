package com.q25.smartlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONObject;

/**
 * Watches whether Smart Launcher still lays out a square display as portrait.
 *
 * The fix for Grid properties relies on that. If an update makes the layouts follow Configuration.orientation instead,
 * Smart Launcher has fixed the problem itself, and telling Settings "portrait" would bring it back the other way round.
 * So while a layout is known to be landscape, the settings screen is left alone the next time it opens. That goes for
 * both Grid properties pages, because they share one activity. Nothing can be learned from a home screen without
 * "rotate on place", or from an app page with the same column count for both. All calls are on the main thread.
 */
final class LayoutOrientation {
  private static final String PROFILE = "launcher_profile_#";
  private static final String ITEM = "ginlemon.flower.panels.drawer.view.DrawerItemView";
  private static final long SETTLE = 3000;

  private static boolean homeLandscape, drawerLandscape;
  private static String profile;
  private static long profileSince;
  private static int portraitColumns, landscapeColumns;

  static boolean isLandscape() { return homeLandscape || drawerLandscape; }

  static boolean isSquare(Context c) {
    DisplayMetrics m = new DisplayMetrics();
    c.getDisplay().getRealMetrics(m);
    return m.widthPixels == m.heightPixels;
  }

  /** In a landscape home screen with "rotate on place", the next column is above or below, not to the right. */
  static void seenHome(View icon, Rect first, Rect second) {
    // Never set back to false: the dock is a grid too, and it is not rotated even if the home screen is.
    if (homeLandscape || first.left != second.left || first.top == second.top) return;
    if (isSquare(icon.getContext())) set(true, drawerLandscape);
  }

  /** The app page shows either the portrait or the landscape column count. If both are the same, nothing is learned. */
  static void seenDrawer(ViewGroup drawer) throws Exception {
    SharedPreferences p = drawer.getContext().getSharedPreferences(drawer.getContext().getPackageName(), 0);
    String now = p.getString(PROFILE + 0, null);
    if (now == null || p.contains(PROFILE + 1) || p.contains(PROFILE + 2) || p.contains(PROFILE + 3)) return;
    if (!now.equals(profile)) {
      JSONObject grid = new JSONObject(now).getJSONObject("drawerSettings");
      portraitColumns = grid.getInt("portraitColumns");
      landscapeColumns = grid.getInt("landscapeColumns");
      profile = now;
      profileSince = SystemClock.uptimeMillis();
    }
    // Right after a change, the page still shows the old count. If it ever takes longer, the next layout corrects it.
    if (portraitColumns == landscapeColumns || SystemClock.uptimeMillis() - profileSince < SETTLE) return;
    View item = findItem(drawer);
    if (item == null || item.getWidth() == 0 || !isSquare(drawer.getContext())) return;
    ViewGroup list = (ViewGroup) item.getParent();
    int columns = Math.round((float) (list.getWidth() - list.getPaddingLeft() - list.getPaddingRight()) / item.getWidth());
    if (columns == portraitColumns) set(homeLandscape, false);
    else if (columns == landscapeColumns) set(homeLandscape, true);
  }

  private static void set(boolean home, boolean drawer) {
    if (home == homeLandscape && drawer == drawerLandscape) return;
    homeLandscape = home;
    drawerLandscape = drawer;
    Hook.log("layout is landscape: home " + home + ", app page " + drawer);
  }

  private static View findItem(ViewGroup g) {
    for (int i = 0; i < g.getChildCount(); i++) {
      View v = g.getChildAt(i);
      if (v.getClass().getName().equals(ITEM)) return v;
      if (v instanceof ViewGroup && (v = findItem((ViewGroup) v)) != null) return v;
    }
    return null;
  }
}
