package com.q25.settings;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.os.UserManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * The Settings home page keeps a 104dp row above its title for an account avatar, but MediaTek's build turns the avatar
 * off and leaves the row empty. This puts the avatar and the title in one row and shows the avatar.
 * Settings' own avatar code can't be used: it asks a provider for the picture that this phone doesn't have.
 * The picture is the Android user's photo; a tap opens the Google Account page of Play services.
 */
public final class Hook implements IXposedHookLoadPackage {
  private static final String PKG = "com.android.settings";
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static boolean installed;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (!lp.packageName.equals(PKG)) return;
    synchronized (Hook.class) {
      if (installed) return;
      try {
        Class<?> home = lp.classLoader.loadClass(PKG + ".homepage.SettingsHomepageActivity");
        int n = XposedBridge.hookAllMethods(home, "onCreate", new XC_MethodHook() {
          @Override protected void afterHookedMethod(MethodHookParam p) {
            try { setUp((Activity) p.thisObject); } catch (Throwable t) { logOnce("set up: " + t); }
          }
        }).size();
        installed = true;
        log("loaded in " + lp.processName + ": onCreate=" + n);
      } catch (Throwable t) { log("install failed: " + t); }
    }
  }

  private static void setUp(Activity a) {
    ImageView avatar = find(a, "account_avatar");
    View title = find(a, "homepage_title");
    if (avatar == null || title == null || avatar.getParent() != title.getParent()) {
      logOnce("home page layout not recognized, left alone");
      return;
    }
    ViewGroup bar = (ViewGroup) title.getParent();
    LinearLayout.LayoutParams old = (LinearLayout.LayoutParams) title.getLayoutParams();
    int index = bar.indexOfChild(avatar);

    LinearLayout row = new LinearLayout(a);
    row.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    rowLp.topMargin = dp(a, 12);
    rowLp.bottomMargin = old.bottomMargin;
    LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    titleLp.setMarginStart(old.getMarginStart());
    LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40));
    avatarLp.setMarginStart(dp(a, 16));
    avatarLp.setMarginEnd(old.getMarginStart());  // mirrors the title's margin

    bar.removeView(avatar);
    bar.removeView(title);
    row.addView(title, titleLp);
    row.addView(avatar, avatarLp);
    bar.addView(row, index, rowLp);

    avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
    avatar.setOutlineProvider(new ViewOutlineProvider() {
      @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
    });
    avatar.setClipToOutline(true);
    avatar.setContentDescription("Google Account");
    avatar.setOnClickListener(v -> {
      try { openAccount(a); } catch (Throwable t) { logOnce("open account: " + t); }
    });
    avatar.setVisibility(View.VISIBLE);
    new Thread(() -> loadPhoto(a, avatar), "q25-avatar").start();
  }

  private static void loadPhoto(Activity a, ImageView avatar) {
    Bitmap photo = null;
    try {
      photo = (Bitmap) UserManager.class.getMethod("getUserIcon").invoke(a.getSystemService(UserManager.class));
    } catch (Throwable t) { logOnce("photo: " + t); }
    Bitmap b = photo;
    logOnce("photo: " + (b == null ? "none, using the generic icon" : b.getWidth() + "x" + b.getHeight()));
    a.runOnUiThread(() -> {
      if (b != null) avatar.setImageBitmap(b);
      else avatar.setImageResource(a.getResources().getIdentifier("ic_account_circle_24dp", "drawable", PKG));
    });
  }

  private static void openAccount(Activity a) {
    Intent i = new Intent("com.android.settings.action.VIEW_ACCOUNT").setPackage("com.google.android.gms");
    Account[] g = a.getSystemService(AccountManager.class).getAccountsByType("com.google");
    if (g.length > 0) i.putExtra("extra.accountName", g[0].name);
    a.startActivity(i);
  }

  @SuppressWarnings("unchecked")
  private static <T extends View> T find(Activity a, String id) {
    int r = a.getResources().getIdentifier(id, "id", PKG);
    return r == 0 ? null : (T) a.findViewById(r);
  }

  private static int dp(Context c, int v) {
    return Math.round(v * c.getResources().getDisplayMetrics().density);
  }

  static void log(String s) { XposedBridge.log("Q25Settings: " + s); }
  static void logOnce(String s) { if (logged.add(s)) log(s); }
}
