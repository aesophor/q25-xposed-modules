package com.q25.settings;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.UserManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SearchView;
import android.widget.TextView;
import android.widget.Toolbar;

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
 * It also restyles the search bar, and gives the search page (com.android.settings.intelligence) the same one.
 */
public final class Hook implements IXposedHookLoadPackage {
  private static final String PKG = "com.android.settings";
  private static final String SEARCH_PKG = PKG + ".intelligence";
  private static final String EXTRA_PHOTO = "com.q25.settings.photo", EXTRA_ACCOUNT = "com.q25.settings.account";
  private static final int AVATAR_DP = 40;
  private static final int BAR_DP = 44;  // both search bars; 52dp and 48dp in the stock layouts
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static boolean installed;
  private static volatile Bitmap smallPhoto;  // what the search page gets; null until loaded, or if there is no photo
  private static volatile boolean photoLoaded;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (lp.packageName.equals(SEARCH_PKG)) { hookSearch(lp); return; }
    if (!lp.packageName.equals(PKG)) return;
    synchronized (Hook.class) {
      if (installed) return;
      try {
        Class<?> home = lp.classLoader.loadClass(PKG + ".homepage.SettingsHomepageActivity");
        int n = XposedBridge.hookAllMethods(home, "onCreate", new XC_MethodHook() {
          @Override protected void afterHookedMethod(MethodHookParam p) {
            Activity a = (Activity) p.thisObject;
            try { setUp(a); } catch (Throwable t) { logOnce("set up: " + t); }
            try { styleHomeBar(a); } catch (Throwable t) { logOnce("home search bar: " + t); }
          }
        }).size();
        int m = XposedBridge.hookAllMethods(Activity.class, "startActivityForResult", new XC_MethodHook() {
          @Override protected void beforeHookedMethod(MethodHookParam p) {
            try {
              boolean search = false;
              for (Object o : p.args) if (o instanceof Intent) search |= sendToSearch((Activity) p.thisObject, (Intent) o);
              // The options ask for a fade of the whole page, title and avatar included.
              for (int i = 0; search && i < p.args.length; i++) if (p.args[i] instanceof Bundle) p.args[i] = null;
            } catch (Throwable t) { logOnce("send to search: " + t); }
          }
        }).size();
        installed = true;
        log("loaded in " + lp.processName + ": onCreate=" + n + " startActivity=" + m);
      } catch (Throwable t) { log("install failed: " + t); }
    }
  }

  private static void setUp(Activity a) {
    ImageView avatar = find(a, "account_avatar");
    TextView title = find(a, "homepage_title");
    if (avatar == null || title == null || avatar.getParent() != title.getParent()) {
      logOnce("home page layout not recognized, left alone");
      return;
    }
    ViewGroup bar = (ViewGroup) title.getParent();
    LinearLayout.LayoutParams old = (LinearLayout.LayoutParams) title.getLayoutParams();
    int index = bar.indexOfChild(avatar);

    int margin = old.getMarginStart(), bottom = old.bottomMargin;
    bar.removeView(avatar);
    bar.removeView(title);
    bar.addView(header(a, title, avatar, margin, bottom), index);
    avatar.setOnClickListener(v -> {
      try { a.startActivity(accountPage(a)); } catch (Throwable t) { logOnce("open account: " + t); }
    });
    new Thread(() -> loadPhoto(a, avatar), "q25-avatar").start();
  }

  /** The title with the avatar at the end of the same row. */
  private static LinearLayout header(Context c, TextView title, ImageView avatar, int margin, int bottom) {
    LinearLayout row = new LinearLayout(c);
    row.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    rowLp.topMargin = dp(c, 12);
    rowLp.bottomMargin = bottom;
    row.setLayoutParams(rowLp);
    LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    titleLp.setMarginStart(margin);
    LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(dp(c, AVATAR_DP), dp(c, AVATAR_DP));
    avatarLp.setMarginStart(dp(c, 16));
    avatarLp.setMarginEnd(margin);
    row.addView(title, titleLp);
    row.addView(avatar, avatarLp);

    title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28);  // 36dp in the stock layout, too big for this screen
    avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
    avatar.setOutlineProvider(new ViewOutlineProvider() {
      @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
    });
    avatar.setClipToOutline(true);
    avatar.setContentDescription("Google Account");
    avatar.setVisibility(View.VISIBLE);
    return row;
  }

  /** A slimmer bar, with its icon and text in line with those of the list below. */
  private static void styleHomeBar(Activity a) {
    Toolbar bar = find(a, "search_action_bar");
    TextView text = find(a, "search_action_bar_title");
    if (bar == null || text == null) { logOnce("home search bar not found"); return; }
    bar.setPaddingRelative(0, 0, bar.getPaddingEnd(), 0);
    text.setPaddingRelative(0, 0, 0, 0);
    text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
    slim(bar);
  }

  /** The search page is a separate app. */
  private static void hookSearch(LoadPackageParam lp) {
    synchronized (Hook.class) {
      if (installed) return;
      try {
        Class<?> f = lp.classLoader.loadClass(SEARCH_PKG + ".search.SearchFragment");
        int n = XposedBridge.hookAllMethods(f, "onCreateView", new XC_MethodHook() {
          @Override protected void afterHookedMethod(MethodHookParam p) {
            View root = (View) p.getResult();
            try { styleSearchPage(root); } catch (Throwable t) { logOnce("search page: " + t); }
            try { addSearchHeader((LinearLayout) root); } catch (Throwable t) { logOnce("search header: " + t); }
          }
        }).size();
        installed = true;
        log("loaded in " + lp.processName + ": onCreateView=" + n);
      } catch (Throwable t) { log("install failed: " + t); }
    }
  }

  /** Makes the search page's square gray bar look like the one on the home page. */
  private static void styleSearchPage(View root) {
    Context c = root.getContext();
    View card = find(root, "search_bar", SEARCH_PKG);
    Toolbar bar = find(root, "search_toolbar", SEARCH_PKG);
    SearchView search = find(root, "search_view", SEARCH_PKG);
    if (card == null || bar == null || search == null) { logOnce("search page layout not recognized, left alone"); return; }

    GradientDrawable pill = new GradientDrawable();
    pill.setColor(barColor(c));
    pill.setCornerRadius(dp(c, BAR_DP) / 2f);
    card.setBackground(pill);
    card.setElevation(0);
    ((View) card.getParent()).setElevation(0);
    ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
    m.setMarginStart(dp(c, 16));
    m.setMarginEnd(dp(c, 16));
    card.setLayoutParams(m);
    slim(bar);

    View frame = find(search, "search_edit_frame", "android");
    if (frame != null) {
      ViewGroup.MarginLayoutParams f = (ViewGroup.MarginLayoutParams) frame.getLayoutParams();
      f.setMarginStart(0);
      frame.setLayoutParams(f);
    }
    TextView text = find(search, "search_src_text", "android");
    if (text != null) {
      text.setPaddingRelative(0, text.getPaddingTop(), text.getPaddingEnd(), text.getPaddingBottom());
      text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
      text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }
    try {  // the home page's words, already translated
      Resources r = c.getPackageManager().getResourcesForApplication(PKG);
      search.setQueryHint(r.getString(r.getIdentifier("search_menu", "string", PKG)));
    } catch (Exception e) { logOnce("hint: " + e); }
  }

  /** The home page's title and avatar, at the same place, so only what is below the search bar seems to change. */
  private static void addSearchHeader(LinearLayout panel) throws Exception {
    View card = find(panel, "search_bar", SEARCH_PKG);
    if (card == null) return;
    Activity a = (Activity) panel.getContext();
    Resources r = a.getPackageManager().getResourcesForApplication(PKG);
    TextView title = new TextView(a);
    title.setText(r.getString(r.getIdentifier("settings_label", "string", PKG)));
    TypedArray t = a.obtainStyledAttributes(new int[] {android.R.attr.textColorPrimary});
    title.setTextColor(t.getColor(0, Color.WHITE));
    t.recycle();
    int font = r.getIdentifier("settingslib_config_headlineFontFamily", "string", PKG);
    if (font != 0) title.setTypeface(Typeface.create(r.getString(font), Typeface.NORMAL));

    ImageView avatar = new ImageView(a);
    showPhoto(avatar, a.getIntent().getParcelableExtra(EXTRA_PHOTO, Bitmap.class));
    PendingIntent account = a.getIntent().getParcelableExtra(EXTRA_ACCOUNT, PendingIntent.class);
    if (account != null) avatar.setOnClickListener(v -> {
      try { a.startIntentSender(account.getIntentSender(), null, 0, 0, 0); } catch (Throwable e) { logOnce("open account: " + e); }
    });
    panel.addView(header(a, title, avatar, dp(a, 24), dp(a, 8)), 0);

    ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
    m.topMargin = dp(a, 16);
    card.setLayoutParams(m);
    a.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0);
    a.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
  }

  /** The home page's bar color, which points to a different theme attribute in light and dark. */
  private static int barColor(Context c) {
    try {
      Resources r = c.getPackageManager().getResourcesForApplication(PKG);
      TypedValue v = new TypedValue(), color = new TypedValue();
      r.getValue(r.getIdentifier("search_bar_background", "color", PKG), v, false);
      if (v.type == TypedValue.TYPE_ATTRIBUTE && c.getTheme().resolveAttribute(v.data, color, true)
          && color.type >= TypedValue.TYPE_FIRST_COLOR_INT && color.type <= TypedValue.TYPE_LAST_COLOR_INT) return color.data;
      logOnce("bar color: not a theme color, mixing one");
    } catch (Throwable t) { logOnce("bar color: " + t); }
    // The background with a little of the text color.
    TypedArray t = c.obtainStyledAttributes(new int[] {android.R.attr.colorBackground, android.R.attr.textColorPrimary});
    int bg = t.getColor(0, Color.BLACK), fg = t.getColor(1, Color.WHITE);
    t.recycle();
    float k = 0.065f;
    return Color.rgb(Math.round(Color.red(bg) + (Color.red(fg) - Color.red(bg)) * k),
        Math.round(Color.green(bg) + (Color.green(fg) - Color.green(bg)) * k),
        Math.round(Color.blue(bg) + (Color.blue(fg) - Color.blue(bg)) * k));
  }

  /** The button at the start is 48dp high and sits at the top, so it is made as high as the bar. */
  private static void slim(Toolbar bar) {
    int h = dp(bar.getContext(), BAR_DP);
    ViewGroup.LayoutParams lp = bar.getLayoutParams();
    lp.height = h;
    bar.setLayoutParams(lp);
    bar.setMinimumHeight(0);
    for (int i = 0; i < bar.getChildCount(); i++) {
      View v = bar.getChildAt(i);
      if (!(v instanceof ImageButton)) continue;
      v.setMinimumHeight(0);
      ViewGroup.LayoutParams b = v.getLayoutParams();
      b.height = h;
      v.setLayoutParams(b);
    }
  }

  private static void loadPhoto(Activity a, ImageView avatar) {
    Bitmap b = photo(a);
    logOnce("photo: " + (b == null ? "none, using the generic icon" : b.getWidth() + "x" + b.getHeight()));
    a.runOnUiThread(() -> showPhoto(avatar, b));
  }

  private static Bitmap photo(Context c) {
    Bitmap b = null, small = null;
    try {
      b = (Bitmap) UserManager.class.getMethod("getUserIcon").invoke(c.getSystemService(UserManager.class));
      if (b != null) {
        float k = Math.min(1, (float) dp(c, AVATAR_DP) / Math.min(b.getWidth(), b.getHeight()));  // small enough for an intent
        small = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true);
      }
    } catch (Throwable t) { logOnce("photo: " + t); }
    smallPhoto = small;
    photoLoaded = true;
    return b;
  }

  private static void showPhoto(ImageView avatar, Bitmap b) {
    if (b != null) { avatar.setImageBitmap(b); return; }
    try {
      Resources r = avatar.getContext().getPackageManager().getResourcesForApplication(PKG);
      avatar.setImageDrawable(r.getDrawable(r.getIdentifier("ic_account_circle_24dp", "drawable", PKG), avatar.getContext().getTheme()));
    } catch (Throwable t) { logOnce("generic icon: " + t); }
  }

  private static Intent accountPage(Context c) {
    Intent i = new Intent("com.android.settings.action.VIEW_ACCOUNT").setPackage("com.google.android.gms");
    Account[] g = c.getSystemService(AccountManager.class).getAccountsByType("com.google");
    if (g.length > 0) i.putExtra("extra.accountName", g[0].name);
    return i;
  }

  /** The search page may not read the photo or open the account page, so Settings sends it both when it opens the page. */
  private static boolean sendToSearch(Activity a, Intent i) {
    if (!(SEARCH_PKG.equals(i.getPackage())
        || i.getComponent() != null && SEARCH_PKG.equals(i.getComponent().getPackageName()))) return false;
    if (!photoLoaded) photo(a);  // only when search is opened from a sub-page before the home page ever was
    Bitmap b = smallPhoto;
    if (b != null) i.putExtra(EXTRA_PHOTO, b);
    else i.removeExtra(EXTRA_PHOTO);  // Settings reuses the intent
    i.putExtra(EXTRA_ACCOUNT, PendingIntent.getActivity(a, 0, accountPage(a),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    return true;
  }

  @SuppressWarnings("unchecked")
  private static <T extends View> T find(Activity a, String id) {
    int r = a.getResources().getIdentifier(id, "id", PKG);
    return r == 0 ? null : (T) a.findViewById(r);
  }

  @SuppressWarnings("unchecked")
  private static <T extends View> T find(View root, String id, String pkg) {
    int r = root.getResources().getIdentifier(id, "id", pkg);
    return r == 0 ? null : (T) root.findViewById(r);
  }

  private static int dp(Context c, int v) {
    return Math.round(v * c.getResources().getDisplayMetrics().density);
  }

  static void log(String s) { XposedBridge.log("Q25Settings: " + s); }
  static void logOnce(String s) { if (logged.add(s)) log(s); }
}
