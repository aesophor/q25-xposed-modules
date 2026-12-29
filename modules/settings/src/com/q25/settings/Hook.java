package com.q25.settings;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.UserManager;
import android.provider.Settings;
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
import android.widget.Toast;
import android.widget.Toolbar;

import org.xmlpull.v1.XmlPullParser;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
  // String names in Settings, and what they say instead.
  private static final String HARDWARE = "keyboard_function_settings", HARDWARE_SUBTITLE = "Trackpad, keyboard wakeup, GPU mode";
  private static final Map<String, String> NAMES = Map.of(HARDWARE, "Q25 Hardware Settings", "keyboard_mode_settings", "Trackpad mode");
  private static final String DURASPEED = "com.mediatek.duraspeed", DURASPEED_SUBTITLE = "Background app limits";
  private static final String HARDWARE_PAGE_KEY = "q25_hardware_page";
  // The GPU mode that is asked for. assets/gpu-mode.sh waits for a change of the property and sets the clock.
  static final String GPU_MODE = "q25_gpu_mode";
  private static final String GPU_CHOICE = "persist.sys.q25_gpu_mode";
  static final String USB_DEBUGGING = "q25_usb_debugging";
  private static final String BUILD_ID = "q25_build_id";  // asks Settings which build of this module it runs
  static final String TILE_PROVIDER = PKG + ".suggestions.status";  // a provider of Settings that other apps may call
  private static final int AVATAR_DP = 40;
  private static final int BAR_DP = 44;  // both search bars; 52dp and 48dp in the stock layouts
  private static final int TITLE_BAR_DP = 64;  // sub-pages
  private static final Set<String> logged = ConcurrentHashMap.newKeySet();
  // Changed headers. The toolbar is in the header, so a strong reference to it would keep the whole page in memory.
  private static final Map<Object, WeakReference<Toolbar>> flat = Collections.synchronizedMap(new WeakHashMap<>());
  private static final ThreadLocal<String> indexedPage = new ThreadLocal<>();  // class of the page being indexed
  private static final ExecutorService gpuWorker = Executors.newSingleThreadExecutor();  // one change after the other
  private static final Set<Object> gpuRows = Collections.newSetFromMap(new WeakHashMap<>());  // on open pages; main thread only
  private static boolean gpuWatched;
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
      try { hookOptions(lp.classLoader); } catch (Throwable t) { log("options not added: " + t); }
      try { hookTiles(lp.classLoader); } catch (Throwable t) { log("tiles not hooked: " + t); }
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
          WeakReference<Toolbar> known = flat.get(p.thisObject);
          Toolbar bar = known == null ? null : known.get();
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
    flat.put(header, new WeakReference<>(bar));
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
          for (Map.Entry<String, String> n : NAMES.entrySet()) {
            int id = r.getIdentifier(n.getKey(), "string", PKG);
            if (id != 0) names.put(id, n.getValue());
          }
          int entries = r.getIdentifier("keyboard_mode_entries", "array", PKG);
          if (entries != 0) options.add(entries);
          int hardware = r.getIdentifier(HARDWARE, "string", PKG);
          if (hardware != 0) subtitles.put(hardware, HARDWARE_SUBTITLE);
          if (names.size() != NAMES.size()) logOnce("names: found " + names.size() + " of " + NAMES.size());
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
          if (TextUtils.isEmpty((CharSequence) p.getResult()) && DURASPEED.equals(owner.invoke(p.thisObject))) {
            p.setResult(DURASPEED_SUBTITLE);
          }
        } catch (Throwable t) { logOnce("DuraSpeed subtitle: " + t); }
      }
    });
    // Lists: a preference reads its attributes without going through getText.
    Class<?> preference = cl.loadClass("androidx.preference.Preference");
    renameAttribute(preference, "title", "setTitle", names);
    renameAttribute(preference, "title", "setSummary", subtitles);
    renameAttribute(cl.loadClass("androidx.preference.DialogPreference"), "dialogTitle", "setDialogTitle", names);
    // About phone: the avatar and "Basic info" are both number 0, and Android puts the one without a title last.
    Method getKey = preference.getMethod("getKey"), setOrder = preference.getMethod("setOrder", int.class);
    XposedBridge.hookMethod(preference.getDeclaredConstructor(Context.class, AttributeSet.class, int.class, int.class), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          if ("my_device_info_header".equals(getKey.invoke(p.thisObject))) setOrder.invoke(p.thisObject, -1);
        } catch (Throwable t) { logOnce("About phone order: " + t); }
      }
    });
  }

  /** Makes the preference of an option. Its key and title are set by hookOptions. */
  private interface RowMaker { Object make(Context c) throws Exception; }

  /** A row this module adds to a page of Settings. */
  private static final class Option {
    final Class<?> page;
    final String pageTitle, key, title, keywords;  // keywords: more words that find it in search
    final String before;  // key of the row it goes above; last on the page if there is no such row
    final RowMaker row;
    Option(Class<?> page, String pageTitle, String key, String title, String keywords, String before, RowMaker row) {
      this.page = page; this.pageTitle = pageTitle; this.key = key; this.title = title;
      this.keywords = keywords; this.before = before; this.row = row;
    }
  }

  /**
   * Adds this module's own rows, to the pages and to search. To add one, add it to this list and nowhere else: search
   * reads the same list, so it can't miss a row.
   */
  private static void hookOptions(ClassLoader cl) throws Exception {
    Class<?> hardware = cl.loadClass(PKG + ".keyboard.KeyboardFunctionSettings");
    List<Option> options = List.of(
        new Option(hardware, NAMES.get(HARDWARE), GPU_MODE, "GPU mode", "graphics, performance, clock, speed, MHz, games, lag",
            "wake_up", c -> gpuModeRow(cl, c)));
    // Apart, so that a problem with one doesn't take the other with it.
    try { addToPages(cl, options); } catch (Throwable t) { log("options not added to pages: " + t); }
    try { addToSearch(cl, options); } catch (Throwable t) { log("options not added to search: " + t); }
  }

  private static void addToPages(ClassLoader cl, List<Option> options) throws Exception {
    Class<?> preference = cl.loadClass("androidx.preference.Preference"), group = cl.loadClass("androidx.preference.PreferenceGroup");
    Class<?> fragment = cl.loadClass(PKG + ".dashboard.DashboardFragment");
    Method getScreen = fragment.getMethod("getPreferenceScreen"), getContext = preference.getMethod("getContext");
    Method add = group.getMethod("addPreference", preference), find = group.getMethod("findPreference", CharSequence.class);
    Method count = group.getMethod("getPreferenceCount"), get = group.getMethod("getPreference", int.class);
    Method setOrder = preference.getMethod("setOrder", int.class), getParent = preference.getMethod("getParent");
    Method setKey = preference.getMethod("setKey", String.class), setTitle = preference.getMethod("setTitle", CharSequence.class);
    XposedBridge.hookAllMethods(fragment, "onCreatePreferences", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        for (Option o : options) {
          if (!o.page.isInstance(p.thisObject)) continue;
          try {
            Object screen = getScreen.invoke(p.thisObject);
            Object row = o.row.make((Context) getContext.invoke(screen));
            setKey.invoke(row, o.key);
            setTitle.invoke(row, o.title);
            Object next = find.invoke(screen, o.before);
            Object parent = next == null ? screen : getParent.invoke(next);  // the screen, or a group on it
            int n = (int) count.invoke(parent), order = 0;
            Object[] rows = new Object[n];
            for (int i = 0; i < n; i++) rows[i] = get.invoke(parent, i);
            for (Object r : rows) {  // number the rows again, leaving a gap for the new one
              if (r == next) setOrder.invoke(row, order++);
              setOrder.invoke(r, order++);
            }
            if (next == null) setOrder.invoke(row, order);
            add.invoke(parent, row);
          } catch (Throwable t) { logOnce(o.title + ": " + t); }
        }
      }
    });
  }

  /** The search app reads the pages' XML files, which don't have these rows, and this list that a page can give it. */
  private static void addToSearch(ClassLoader cl, List<Option> options) throws Exception {
    Class<?> raw = cl.loadClass("com.android.settingslib.search.SearchIndexableRaw");
    Field key = raw.getField("key");
    Set<Class<?>> pages = new HashSet<>();
    for (Option o : options) pages.add(o.page);
    for (Class<?> page : pages) {
      Object provider = field(page, "SEARCH_INDEX_DATA_PROVIDER").get(null);
      XposedBridge.hookMethod(provider.getClass().getMethod("getRawDataToIndex", Context.class, boolean.class), new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
          if (p.thisObject != provider) return;  // other pages share the method
          try {
            List<Object> rows = new ArrayList<>();
            if (p.getResult() != null) rows.addAll((List<?>) p.getResult());
            for (Option o : options) {
              if (o.page != page) continue;
              Object row = raw.getConstructor(Context.class).newInstance(p.args[0]);
              key.set(row, o.key);
              field(raw, "title").set(row, o.title);
              field(raw, "keywords").set(row, o.keywords);
              field(raw, "screenTitle").set(row, o.pageTitle);
              rows.add(row);
            }
            p.setResult(rows);
          } catch (Throwable t) { logOnce("options in search: " + t); }
        }
      });
    }
  }

  private static Object gpuModeRow(ClassLoader cl, Context c) throws Exception {
    Class<?> list = cl.loadClass("androidx.preference.ListPreference");
    Class<?> listener = cl.loadClass("androidx.preference.Preference$OnPreferenceChangeListener");
    CharSequence[] labels = {"Default", "Performance"}, values = {GpuMode.DEFAULT, GpuMode.PERFORMANCE};
    Object row = list.getConstructor(Context.class).newInstance(c);
    list.getMethod("setPersistent", boolean.class).invoke(row, false);
    list.getMethod("setDialogTitle", CharSequence.class).invoke(row, "GPU mode");
    list.getMethod("setEntries", CharSequence[].class).invoke(row, (Object) labels);
    list.getMethod("setEntryValues", CharSequence[].class).invoke(row, (Object) values);

    Context app = c.getApplicationContext();
    ContentResolver resolver = app.getContentResolver();
    Handler main = new Handler(Looper.getMainLooper());
    if (!gpuWatched) {  // once: Settings keeps running after the page is closed
      resolver.registerContentObserver(GpuMode.STATE_URI, false, new ContentObserver(main) {
        @Override public void onChange(boolean self) { for (Object r : new ArrayList<>(gpuRows)) showGpuMode(resolver, r); }
      });
      gpuWatched = true;
    }
    gpuRows.add(row);
    showGpuMode(resolver, row);
    if (GpuMode.current(resolver) == null) GpuModeStarter.start(app);  // the row changes once it runs
    Object onChange = Proxy.newProxyInstance(cl, new Class<?>[] {listener}, (self, m, args) -> {
      switch (m.getName()) {
        case "onPreferenceChange":
          String mode = (String) args[1];
          gpuWorker.execute(() -> {
            try { setGpuMode(app, mode); } catch (Throwable t) {
              log("GPU mode not changed: " + t);
              main.post(() -> Toast.makeText(c, "GPU mode not changed", Toast.LENGTH_LONG).show());
            }
          });
          return false;  // the observer changes the row, once it is done
        case "equals": return self == args[0];
        case "hashCode": return System.identityHashCode(self);
        default: return "Q25Settings GPU mode";
      }
    });
    list.getMethod("setOnPreferenceChangeListener", listener).invoke(row, onChange);
    return row;
  }

  /** Shows what is really set, also when the tile changes it while the page is open. */
  private static void showGpuMode(ContentResolver r, Object row) {
    try {
      String mode = GpuMode.current(r);
      Class<?> c = row.getClass();
      if (mode != null) c.getMethod("setValue", String.class).invoke(row, mode);
      c.getMethod("setEnabled", boolean.class).invoke(row, mode != null);
      c.getMethod("setSummary", CharSequence.class).invoke(row, GpuMode.failed(r) ? "Could not set the GPU clock"
          : mode == null ? "Allow root for Q25 Settings in KernelSU, then open this page again"
          : mode.equals(GpuMode.PERFORMANCE) ? "Performance: runs at 767 MHz or higher" : "Default: runs at 390 MHz or higher");
    } catch (Throwable t) { logOnce("GPU mode row: " + t); }
  }

  /** Lets GpuModeTile and UsbDebuggingTile, and no other app, change their settings. */
  private static void hookTiles(ClassLoader cl) throws Exception {
    Class<?> provider = cl.loadClass(PKG + ".dashboard.suggestions.SuggestionStateProvider");
    XposedBridge.hookMethod(provider.getDeclaredMethod("call", String.class, String.class, Bundle.class), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (BUILD_ID.equals(p.args[0])) {  // for hookIndex; anyone may know
          Bundle b = new Bundle();
          b.putString(BUILD_ID, BuildId.ID);
          p.setResult(b);
          return;
        }
        boolean gpu = GPU_MODE.equals(p.args[0]);
        if (!gpu && !USB_DEBUGGING.equals(p.args[0])) return;
        Bundle result = new Bundle();
        p.setResult(result);
        long id = 0;
        boolean cleared = false;
        try {
          ContentProvider self = (ContentProvider) p.thisObject;
          if (!"com.q25.settings".equals(self.getCallingPackage())) return;  // Android checks that the name is the caller's
          String value = (String) p.args[1];
          if (!(gpu ? Set.of(GpuMode.DEFAULT, GpuMode.PERFORMANCE) : Set.of("0", "1")).contains(value)) return;
          id = Binder.clearCallingIdentity();  // change it as Settings, not as the tiles' app
          cleared = true;
          if (gpu) setGpuMode(self.getContext(), value);
          else Settings.Global.putString(self.getContext().getContentResolver(), Settings.Global.ADB_ENABLED, value);
          result.putBoolean((String) p.args[0], true);
        } catch (Throwable t) { log("not changed by a tile: " + t); }
        finally { if (cleared) Binder.restoreCallingIdentity(id); }
      }
    });
  }

  /** Returns once gpu-mode.sh has set the mode, and throws if it hasn't. Not for the main thread. */
  private static synchronized void setGpuMode(Context c, String mode) throws Exception {
    ContentResolver r = c.getContentResolver();
    Class<?> properties = Class.forName("android.os.SystemProperties");
    Method set = properties.getMethod("set", String.class, String.class);
    String old = (String) properties.getMethod("get", String.class).invoke(null, GPU_CHOICE);
    set.invoke(null, GPU_CHOICE, mode);
    GpuModeStarter.start(c);  // in case Android killed the script: what it reported would still be there. A running one ignores it
    for (int i = 0; i < 100; i++) {  // 5 seconds; it takes a fraction of one
      if (mode.equals(GpuMode.current(r))) return;
      Thread.sleep(50);
    }
    set.invoke(null, GPU_CHOICE, old.isEmpty() ? GpuMode.DEFAULT : old);
    throw new IllegalStateException("gpu-mode.sh did not set it");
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
      try { hookIndex(lp.classLoader); } catch (Throwable t) { log("search index not hooked: " + t); }
    }
  }

  /**
   * The search app reads Settings' XML files itself and keeps the texts in a database, so it needs the new names too.
   * It rebuilds the database when the versions of the apps in it change. This module's build ID, which build.sh makes
   * from the source, counts as one more version, so every change is picked up once, and the old names come back if the module is turned off.
   */
  private static void hookIndex(ClassLoader cl) throws Exception {
    Class<?> xml = cl.loadClass(SEARCH_PKG + ".search.indexing.XmlParserUtils");
    Method title = xml.getDeclaredMethod("getDataTitle", Context.class, AttributeSet.class);
    Method summary = xml.getDeclaredMethod("getDataSummary", Context.class, AttributeSet.class);
    Method versions = method(cl.loadClass(SEARCH_PKG + ".search.indexing.IndexDatabaseHelper"), "buildProviderVersionedNames", 2);
    XposedBridge.hookMethod(title, new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        String s = NAMES.get(isHardwarePage(p) ? HARDWARE : titleName(p));
        if (s != null) p.setResult(s);
      }
    });
    XposedBridge.hookMethod(summary, new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        if (isHardwarePage(p) || HARDWARE.equals(titleName(p))) p.setResult(HARDWARE_SUBTITLE);
      }
    });
    // Search finds pages by the title in their own XML file, and the hardware page has none. It also needs a key.
    XposedBridge.hookMethod(xml.getDeclaredMethod("getDataKey", Context.class, AttributeSet.class), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        if (p.getResult() == null && isHardwarePage(p)) p.setResult(HARDWARE_PAGE_KEY);
      }
    });
    Class<?> page = cl.loadClass("android.provider.SearchIndexableData"), row = cl.loadClass(SEARCH_PKG + ".search.indexing.IndexData");
    Field pageClass = field(page, "className"), pageContext = field(page, "context");
    Field rowKey = field(row, "key"), rowIcon = field(row, "iconResId");
    XposedBridge.hookMethod(method(cl.loadClass(SEARCH_PKG + ".search.indexing.IndexDataConverter"), "convertResource", 3), new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try { indexedPage.set((String) pageClass.get(p.args[0])); } catch (Throwable t) { logOnce("indexed page: " + t); }
      }
      @Override protected void afterHookedMethod(MethodHookParam p) {
        indexedPage.remove();
        try {
          for (Object row : (List<?>) p.getResult()) {
            if (!HARDWARE_PAGE_KEY.equals(rowKey.get(row))) continue;
            Resources r = ((Context) pageContext.get(p.args[0])).getResources();
            // The home page's own keyboard icon is plain black here. This one follows the theme.
            rowIcon.setInt(row, r.getIdentifier("ic_settings_keyboards", "drawable", PKG));
          }
        } catch (Throwable t) { logOnce("icon in search: " + t); }
      }
    });
    try { hookDuraSpeed(cl, row); } catch (Throwable t) { log("DuraSpeed not added to search: " + t); }
    XposedBridge.hookMethod(versions, new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        p.setResult(p.getResult() + ",com.q25.settings:" + BuildId.ID + "/" + buildInSettings((Context) p.args[0]));
      }
    });
  }

  /**
   * The build of this module that Settings runs. After an update that can be the old one for a while, without the new
   * rows. As a part of the version, it makes search read Settings again once the new one runs.
   */
  private static String buildInSettings(Context c) {
    try {
      Bundle b = c.getContentResolver().call(Uri.parse("content://" + TILE_PROVIDER), BUILD_ID, null, null);
      return b == null ? "none" : b.getString(BUILD_ID, "none");
    } catch (Throwable t) { logOnce("build in Settings: " + t); return "none"; }
  }

  /** DuraSpeed is an app of its own that gives search nothing to index, so this adds a row for it. */
  private static void hookDuraSpeed(ClassLoader cl, Class<?> row) throws Exception {
    Class<?> builder = cl.loadClass(row.getName() + "$Builder");
    Method build = method(builder, "build", 0), app = method(cl.loadClass("android.app.ActivityThread"), "currentApplication", 0);
    XposedBridge.hookMethod(method(cl.loadClass(SEARCH_PKG + ".search.indexing.IndexDataConverter"), "convertPreIndexDataToIndexData", 1), new XC_MethodHook() {
      @SuppressWarnings("unchecked")
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          List<Object> rows = (List<Object>) p.getResult();
          if (rows.isEmpty()) return;  // not a full rebuild: the row is already there
          PackageManager pm = ((Context) app.invoke(null)).getPackageManager();
          Intent entry = new Intent(PKG + ".action.EXTRA_SETTINGS").setPackage(DURASPEED);
          for (ResolveInfo found : pm.queryIntentActivities(entry, PackageManager.GET_META_DATA)) {
            ActivityInfo a = found.activityInfo;
            Object b = builder.getDeclaredConstructor().newInstance();
            Object[][] values = {
                {"setTitle", a.loadLabel(pm).toString()}, {"setSummaryOn", DURASPEED_SUBTITLE},
                {"setIconResId", a.metaData == null ? 0 : a.metaData.getInt(PKG + ".icon")},
                {"setPackageName", DURASPEED}, {"setAuthority", DURASPEED}, {"setKey", "q25_duraspeed"}, {"setEnabled", true},
                {"setIntentAction", entry.getAction()}, {"setIntentTargetPackage", DURASPEED}, {"setIntentTargetClass", a.name},
                // Only Settings may open DuraSpeed. With a menu key, search asks Settings to open the result.
                {"setTopLevelMenuKey", "top_level_apps"}};
            for (Object[] v : values) method(builder, (String) v[0], 1).invoke(b, v[1]);
            rows.add(build.invoke(b));
            break;
          }
        } catch (Throwable t) { logOnce("DuraSpeed in search: " + t); }
      }
    });
    // Its icon is plain white, which would not show on a light background.
    XposedBridge.hookMethod(method(cl.loadClass(SEARCH_PKG + ".search.query.CursorToSearchResultConverter"), "getIconForPackage", 3), new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        if (!DURASPEED.equals(p.args[1]) || p.getResult() == null) return;
        try {
          Context c = (Context) ((Map<?, ?>) p.args[0]).get(DURASPEED);
          TypedArray a = c.obtainStyledAttributes(new int[] {android.R.attr.colorControlNormal});
          ColorStateList color = a.getColorStateList(0);
          a.recycle();
          Drawable icon = ((Drawable) p.getResult()).mutate();
          if (color != null) icon.setTintList(color);
          p.setResult(icon);
        } catch (Throwable t) { logOnce("DuraSpeed icon: " + t); }
      }
    });
  }

  /** Whether the XML element being read is the root of the hardware page's file. */
  private static boolean isHardwarePage(XC_MethodHook.MethodHookParam p) {
    try {
      return (PKG + ".keyboard.KeyboardFunctionSettings").equals(indexedPage.get())
          && p.args[1] instanceof XmlPullParser && ((XmlPullParser) p.args[1]).getDepth() == 1;
    } catch (Throwable t) { logOnce("hardware page: " + t); return false; }
  }

  /** The name of the string that is the title of the XML element being read, or "" if it isn't one of Settings' strings. */
  private static String titleName(XC_MethodHook.MethodHookParam p) {
    try {
      Context c = (Context) p.args[0];
      int id = ((AttributeSet) p.args[1]).getAttributeResourceValue(ANDROID_NS, "title", 0);
      if (id != 0 && PKG.equals(c.getPackageName())) return c.getResources().getResourceEntryName(id);
    } catch (Throwable t) { logOnce("search index: " + t); }
    return "";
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
