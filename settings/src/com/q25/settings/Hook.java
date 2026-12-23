package com.q25.settings;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.UserManager;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SearchView;
import android.widget.TextView;
import android.widget.Toolbar;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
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
  private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
  private static final int AVATAR_DP = 40;
  private static final int BAR_DP = 44;  // both search bars; 52dp and 48dp in the stock layouts
  private static final int TITLE_BAR_DP = 64;  // sub-pages
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  private static final Map<Object, Toolbar> flat = Collections.synchronizedMap(new WeakHashMap<>());  // changed headers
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
            try { keepSearchReady(a); } catch (Throwable t) { logOnce("search app: " + t); }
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
      try { hookSubPages(lp.classLoader); } catch (Throwable t) { log("sub-pages not hooked: " + t); }
      try { hookNames(lp.classLoader); } catch (Throwable t) { log("names not hooked: " + t); }
      try { hookComposePages(lp.classLoader); } catch (Throwable t) { log("Compose pages not hooked: " + t); }
    }
  }

  /**
   * Every sub-page has the same collapsing header: 179dp high with a 36dp title, a third of this screen, and a gray
   * band once scrolled. This makes it one fixed row with the back arrow and the title, on the page's own background.
   */
  private static void hookSubPages(ClassLoader cl) throws Exception {
    Class<?> header = cl.loadClass("com.google.android.material.appbar.CollapsingToolbarLayout");
    int n = XposedBridge.hookAllMethods(header, "onAttachedToWindow", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try { flatten((FrameLayout) p.thisObject); } catch (Throwable t) { logOnce("sub-page header: " + t); }
      }
    }).size();
    int m = XposedBridge.hookAllMethods(header, "setTitle", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          Toolbar bar = flat.get(p.thisObject);
          if (bar != null) setTitle(bar, (CharSequence) p.args[0]);
        } catch (Throwable t) { logOnce("sub-page title: " + t); }
      }
    }).size();
    log("sub-pages: onAttachedToWindow=" + n + " setTitle=" + m);
  }

  private static void flatten(FrameLayout header) throws Exception {
    if (flat.containsKey(header)) return;
    Toolbar bar = null;
    for (int i = 0; i < header.getChildCount(); i++) {
      if (header.getChildAt(i) instanceof Toolbar) bar = (Toolbar) header.getChildAt(i);
    }
    if (bar == null) { logOnce("sub-page header without a toolbar, left alone"); return; }
    // Look everything up before changing anything, so a different version is left as it is.
    Class<?> c = header.getClass();
    while (!c.getSimpleName().equals("CollapsingToolbarLayout")) c = c.getSuperclass();
    Field titleEnabled = field(c, "collapsingTitleEnabled"), multiline = field(c, "extraMultilineHeightEnabled");
    ViewGroup.LayoutParams lp = header.getLayoutParams();
    Field scrollFlags = field(lp.getClass(), "scrollFlags");
    Method scrim = c.getMethod("setContentScrim", Drawable.class);
    CharSequence title = (CharSequence) c.getMethod("getTitle").invoke(header);

    titleEnabled.setBoolean(header, false);  // the toolbar shows the title instead
    multiline.setBoolean(header, false);
    scrollFlags.setInt(lp, 0);
    scrim.invoke(header, (Object) null);  // the gray band
    lp.height = dp(header.getContext(), TITLE_BAR_DP);
    header.setLayoutParams(lp);

    Context x = header.getContext();
    ViewGroup.MarginLayoutParams b = (ViewGroup.MarginLayoutParams) bar.getLayoutParams();
    b.height = dp(x, 48);  // as high as its buttons, so they line up with the title
    b.topMargin = b.bottomMargin = dp(x, (TITLE_BAR_DP - 48) / 2);
    bar.setLayoutParams(b);
    bar.setMinimumHeight(0);
    bar.setTitleMargin(0, 0, 0, 0);
    bar.setContentInsetsRelative(dp(x, 24), bar.getContentInsetEnd());
    bar.setContentInsetStartWithNavigation(dp(x, 72));  // in line with the text of a list with icons
    // Lists draw past their own bounds here; the gray band used to cover that.
    if (header.getParent().getParent() instanceof ViewGroup) ((ViewGroup) header.getParent().getParent()).setClipChildren(true);
    flat.put(header, bar);
    setTitle(bar, title);
  }

  /** Gives two of the Q25's own settings clearer names, and a subtitle to the two home page entries that have none. */
  private static void hookNames(ClassLoader cl) throws Exception {
    Map<Integer, String> names = new ConcurrentHashMap<>();  // string id -> new text
    Map<Integer, String> subtitles = new ConcurrentHashMap<>();  // id of the title -> subtitle
    Set<Integer> options = ConcurrentHashMap.newKeySet();  // ids of arrays to capitalize
    XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          Resources r = ((Context) p.thisObject).getResources();
          String[][] all = {{"keyboard_function_settings", "Q25 Hardware Settings"}, {"keyboard_mode_settings", "Trackpad mode"}};
          for (String[] n : all) {
            int id = r.getIdentifier(n[0], "string", PKG);
            if (id != 0) names.put(id, n[1]);
          }
          int entries = r.getIdentifier("keyboard_mode_entries", "array", PKG);
          if (entries != 0) options.add(entries);
          int hardware = r.getIdentifier("keyboard_function_settings", "string", PKG);
          if (hardware != 0) subtitles.put(hardware, "Trackpad, keyboard wakeup");
          if (names.size() != all.length) logOnce("names: found " + names.size() + " of " + all.length);
        } catch (Throwable t) { logOnce("names: " + t); }
      }
    });
    // Page titles.
    XposedBridge.hookMethod(Resources.class.getMethod("getText", int.class), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        String s = names.get((Integer) p.args[0]);
        if (s == null) return;
        try {  // other apps' resources, which Settings also reads, use the same numbers
          if (PKG.equals(((Resources) p.thisObject).getResourcePackageName((int) p.args[0]))) p.setResult(s);
        } catch (Throwable t) { logOnce("name: " + t); }
      }
    });
    // The trackpad's options, "keyboard" and "mouse", in the subtitle and in the dialog. Only the labels: the stored
    // values are the same words, from another array.
    XposedBridge.hookMethod(Resources.class.getMethod("getStringArray", int.class), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          if (!options.contains(p.args[0]) || !PKG.equals(((Resources) p.thisObject).getResourcePackageName((int) p.args[0]))) return;
          String[] a = (String[]) p.getResult();
          for (int i = 0; i < a.length; i++) a[i] = capitalized(a[i]);
        } catch (Throwable t) { logOnce("options: " + t); }
      }
    });
    Class<?> list = cl.loadClass("androidx.preference.ListPreference");
    Method getEntries = list.getMethod("getEntries"), setEntries = list.getMethod("setEntries", CharSequence[].class);
    XposedBridge.hookMethod(list.getDeclaredConstructor(Context.class, AttributeSet.class, int.class, int.class), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          AttributeSet a = (AttributeSet) p.args[1];
          if (a == null || !options.contains(a.getAttributeResourceValue(ANDROID_NS, "entries", 0))) return;
          CharSequence[] old = (CharSequence[]) getEntries.invoke(p.thisObject), e = new CharSequence[old.length];
          for (int i = 0; i < e.length; i++) e[i] = capitalized(old[i].toString());
          setEntries.invoke(p.thisObject, (Object) e);
        } catch (Throwable t) { logOnce("options in the dialog: " + t); }
      }
    });
    // DuraSpeed is another app, which Settings adds to its home page.
    Class<?> tile = cl.loadClass("com.android.settingslib.drawer.Tile");
    Method owner = tile.getMethod("getPackageName");
    XposedBridge.hookMethod(tile.getMethod("getSummary", Context.class), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          if (TextUtils.isEmpty((CharSequence) p.getResult()) && "com.mediatek.duraspeed".equals(owner.invoke(p.thisObject))) {
            p.setResult("Background app limits");
          }
        } catch (Throwable t) { logOnce("DuraSpeed subtitle: " + t); }
      }
    });
    // Lists: a preference reads its attributes without going through getText.
    Class<?> preference = cl.loadClass("androidx.preference.Preference");
    renameAttribute(preference, "title", "setTitle", names);
    renameAttribute(preference, "title", "setSummary", subtitles);
    renameAttribute(cl.loadClass("androidx.preference.DialogPreference"), "dialogTitle", "setDialogTitle", names);
  }

  private static String capitalized(String s) {
    return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  private static void renameAttribute(Class<?> c, String attribute, String setter, Map<Integer, String> names) throws Exception {
    Method set = c.getMethod(setter, CharSequence.class);
    XposedBridge.hookMethod(c.getDeclaredConstructor(Context.class, AttributeSet.class, int.class, int.class), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          AttributeSet a = (AttributeSet) p.args[1];
          if (a == null) return;
          String s = names.get(a.getAttributeResourceValue(ANDROID_NS, attribute, 0));
          if (s != null) set.invoke(p.thisObject, s);
        } catch (Throwable t) { logOnce("name of a setting: " + t); }
      }
    });
  }

  /**
   * The app list, app info and a few more pages are written in Compose and have their own copy of that header. The same
   * file has a one-row header, which these pages use while searching; this draws that one instead of the large one.
   * Everything is looked up here, so a version with other names keeps its own header.
   */
  private static void hookComposePages(ClassLoader cl) throws Exception {
    Class<?> bars = cl.loadClass("com.android.settingslib.spa.widget.scaffold.CustomizedAppBarKt");
    Class<?> theme = cl.loadClass("androidx.compose.material3.MaterialTheme");
    Class<?> defaults = cl.loadClass("androidx.compose.material3.TopAppBarDefaults");
    Class<?> function2 = cl.loadClass("kotlin.jvm.functions.Function2");
    Method large = method(bars, "CustomizedLargeTopAppBar", 8), row = method(bars, "SingleRowTopAppBar", 8);
    Method title = method(bars, "Title", 5), colors = method(bars, "topAppBarColors", 2);
    Method typography = method(theme, "getTypography", 2), insets = method(defaults, "getWindowInsets", 2);
    Method titleLarge = method(typography.getReturnType(), "getTitleLarge", 0);
    Method state = method(cl.loadClass("androidx.compose.material3.TopAppBarScrollBehavior"), "getState", 0);
    Method getLimit = method(state.getReturnType(), "getHeightOffsetLimit", 0);
    Method setLimit = method(state.getReturnType(), "setHeightOffsetLimit", 1);
    Field color = field(colors.getReturnType(), "containerColor"), scrolled = field(colors.getReturnType(), "scrolledContainerColor");
    Object themeObject = field(theme, "INSTANCE").get(null), defaultsObject = field(defaults, "INSTANCE").get(null);
    Object unit = field(cl.loadClass("kotlin.Unit"), "INSTANCE").get(null);

    XposedBridge.hookMethod(colors, new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { scrolled.setLong(p.getResult(), color.getLong(p.getResult())); } catch (Throwable t) { logOnce("Compose color: " + t); }
      }
    });
    XposedBridge.hookMethod(large, new XC_MethodHook() {
      // (title, modifier, navigationIcon, actions, scrollBehavior, composer, changed, default)
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        // Settings always passes these. Bit n of the last argument means "argument n was left out".
        if (((int) p.args[7] & 0b11101) != 0 || p.args[4] == null) return;
        try {
          Object composer = p.args[5], bar = state.invoke(p.args[4]);
          // Without this the page would scroll its header, which is now fixed, before its list.
          if ((float) getLimit.invoke(bar) != 0) setLimit.invoke(bar, 0f);
          Object text = Proxy.newProxyInstance(cl, new Class<?>[] {function2}, (self, m, args) -> {
            switch (m.getName()) {
              case "invoke": title.invoke(null, p.args[0], 1, args[0], 0, 0); return unit;
              case "equals": return self == args[0];
              case "hashCode": return System.identityHashCode(self);
              default: return "Q25Settings title";
            }
          });
          Object style = titleLarge.invoke(typography.invoke(themeObject, composer, 0));
          row.invoke(null, text, style, p.args[2], p.args[3], insets.invoke(defaultsObject, composer, 0),
              colors.invoke(null, composer, 0), composer, 0);
          p.setResult(null);
        } catch (Throwable t) { logOnce("Compose header: " + t + " / " + t.getCause()); }
      }
    });
    field(bars, "ContainerHeight").setFloat(null, TITLE_BAR_DP);  // in dp; 56 in the stock app
    log("Compose pages hooked");
  }

  private static Method method(Class<?> c, String name, int args) throws NoSuchMethodException {
    for (Method m : c.getDeclaredMethods()) {
      if (m.getName().equals(name) && m.getParameterCount() == args) { m.setAccessible(true); return m; }
    }
    throw new NoSuchMethodException(c.getName() + "." + name + "/" + args);
  }

  private static void setTitle(Toolbar bar, CharSequence title) {
    Context c = bar.getContext();
    int style = c.getResources().getIdentifier("CollapsingToolbarTitle.Collapsed", "style", PKG);
    if (style != 0) bar.setTitleTextAppearance(c, style);
    bar.setTitle(title);
    for (int i = 0; i < bar.getChildCount(); i++) {
      View v = bar.getChildAt(i);
      if (v instanceof TextView && !TextUtils.isEmpty(title) && title.toString().contentEquals(((TextView) v).getText())) {
        ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
      }
    }
  }

  private static Field field(Class<?> c, String name) throws NoSuchFieldException {
    Field f = c.getDeclaredField(name);
    f.setAccessible(true);
    return f;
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

  /**
   * Starting the search app takes most of a second, and Android covers that with an empty window, as for a new app.
   * So it is started in the background while the home page is visible, by binding to a service it has.
   */
  private static void keepSearchReady(Activity a) {
    if (a.isFinishing()) return;
    ServiceConnection c = new ServiceConnection() {
      @Override public void onServiceConnected(ComponentName n, IBinder b) {}
      @Override public void onServiceDisconnected(ComponentName n) {}
    };
    Intent i = new Intent().setClassName(SEARCH_PKG, SEARCH_PKG + ".suggestions.SuggestionService");
    a.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
      private boolean started, bound;
      @Override public void onActivityStarted(Activity x) {
        started = true;
        // Once the home page is drawn and has nothing left to do, so it doesn't open slower.
        Looper.myQueue().addIdleHandler(() -> { bind(); return false; });
      }
      private void bind() {
        if (!started || bound) return;
        try {
          bound = true;  // also after a failed bind, which must be undone too
          if (!a.bindService(i, c, Context.BIND_AUTO_CREATE)) logOnce("search app: could not be started early");
        } catch (Throwable t) { logOnce("search app: " + t); }
      }
      @Override public void onActivityStopped(Activity x) {
        started = false;
        if (!bound) return;
        bound = false;
        try { a.unbindService(c); } catch (Throwable t) { logOnce("search app, unbind: " + t); }
      }
      @Override public void onActivityCreated(Activity x, Bundle b) {}
      @Override public void onActivityResumed(Activity x) {}
      @Override public void onActivityPaused(Activity x) {}
      @Override public void onActivitySaveInstanceState(Activity x, Bundle b) {}
      @Override public void onActivityDestroyed(Activity x) {}
    });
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
