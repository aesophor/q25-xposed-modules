package com.q25.volume;

import static com.q25.volume.Hook.STREAM_MUSIC;

import android.content.ContentResolver;
import android.provider.Settings;
import android.util.SparseIntArray;
import de.robv.android.xposed.XC_MethodHook;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

/** AudioService: the volume keys, what the audio policy gets, and the last digit across restarts. */
final class SystemServer {
  /** The media indexes x 10 as "device:index device:index". Only read by the module. */
  private static final String SAVED = "q25_volume";
  /** Set to 1 by hand once, for volumes that versions before 1.1 saved out of 20. */
  static final String FROM_20 = "q25_volume_from_20";
  private static final String CONVERTED = "q25_volume_converted";
  private static final int USER_CURRENT = -2;

  private static volatile Object service;
  private static Field states, streamType, indexes;
  private static Method getIndex, deviceForStream;
  /** The digit of the marked setStreamVolume() call that is running. */
  private static final ThreadLocal<Integer> digit = new ThreadLocal<>();
  /** The next index for the audio policy is for a headset that applies the volume itself. */
  private static final ThreadLocal<Boolean> absolute = new ThreadLocal<>();

  private SystemServer() {}

  static void hook(ClassLoader cl) throws Throwable {
    Class<?> audioService = Class.forName("com.android.server.audio.AudioService", false, cl);
    Class<?> stream = Class.forName("com.android.server.audio.AudioService$VolumeStreamState", false, cl);
    Class<?> handler = Class.forName("com.android.server.audio.AudioService$AudioHandler", false, cl);
    Class<?> audioSystem = Class.forName("android.media.AudioSystem");
    states = Hook.field(audioService, "mStreamStates");
    streamType = Hook.field(stream, "mStreamType");
    indexes = Hook.field(stream, "mIndexMap");
    getIndex = Hook.method(stream, "getIndex", int.class);
    deviceForStream = Hook.method(audioService, "getDeviceForStream", int.class);

    for (Constructor<?> c : audioService.getDeclaredConstructors()) Hook.deoptimize(c);
    for (Constructor<?> c : stream.getDeclaredConstructors()) Hook.deoptimize(c);
    Hook.deoptimize(audioService, "adjustStreamVolume");
    Hook.deoptimize(audioService, "setStreamVolumeInt");
    Hook.deoptimize(stream, "applyDeviceVolume_syncVSS");
    Hook.deoptimize(stream, "applyAllVolumes");
    Hook.deoptimize(handler, "handleMessage");

    // First: whatever else fails to load, volumes out of 20 must not be read as if they were out of 15.
    Hook.hook(audioService, "createStreamStates", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) { service = p.thisObject; }
    });
    Hook.hook(stream, "readSettings", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try { if (isMusic(p.thisObject)) convertFrom20(p.thisObject, audioSystem); }
        catch (Throwable t) { Hook.logOnce("convert: " + t); }
      }
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { if (isMusic(p.thisObject)) restore(p.thisObject); } catch (Throwable t) { Hook.logOnce("restore: " + t); }
      }
    });

    // The volume keys: 5% instead of a whole step.
    Hook.hook(stream, "adjustIndex", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          int delta = (Integer) p.args[0];
          if (!isMusic(p.thisObject) || Math.abs(delta) != 10) return;
          int raw = (Integer) getIndex.invoke(p.thisObject, p.args[1]);
          p.args[0] = Steps.next(raw, delta) - raw;
        } catch (Throwable t) { Hook.logOnce("keys: " + t); }
      }
    });

    // The slider and the headset's own buttons: the digit comes in the flags.
    Hook.hook(audioService, "setStreamVolume", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if (p.args.length != 9) return;
        int flags = (Integer) p.args[2], d = Steps.digit(flags);
        if (d < 0) return;
        p.args[2] = flags & ~Steps.FLAG_BITS;
        if ((Integer) p.args[0] == STREAM_MUSIC && (Integer) p.args[1] > 0) digit.set(d);
      }
      @Override protected void afterHookedMethod(MethodHookParam p) { if (p.args.length == 9) digit.remove(); }
    });
    Hook.hook(stream, "setIndex", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          Integer d = digit.get();
          if (d == null || !isMusic(p.thisObject)) return;
          digit.remove();
          int raw = (Integer) p.args[0];
          if (raw > 0 && raw % 10 == 0) p.args[0] = raw + d;
        } catch (Throwable t) { Hook.logOnce("slider: " + t); }
      }
    });

    Hook.hook(audioService, "getLastAudibleStreamVolume", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if ((Integer) p.args[0] != Hook.ASK_RAW) return;
        try {
          p.setResult(getIndex.invoke(music(), deviceForStream.invoke(p.thisObject, STREAM_MUSIC)));
        } catch (Throwable t) { Hook.logOnce("ask: " + t); }  // Android then rejects the stream
      }
    });

    // What is really played.
    Hook.hook(stream, "getAbsoluteVolumeIndex", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          if (Hook.field(stream, "mIndexMax").getInt(p.thisObject) != Steps.STOCK_MAX * 10) return;
          p.setResult(Steps.absoluteTable((Integer) p.args[0] * 10));
          if (isMusic(p.thisObject)) absolute.set(true);
        } catch (Throwable t) { Hook.logOnce("bluetooth: " + t); }
      }
    });
    Hook.hook(audioSystem, "setStreamVolumeIndex", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if ((Integer) p.args[0] != STREAM_MUSIC) return;
        boolean headset = absolute.get() != null;
        absolute.remove();
        try {
          int index = (Integer) p.args[1];
          Object music = music();
          if (index == 0 || music == null) return;
          int raw = (Integer) getIndex.invoke(music, p.args[2]);
          if (headset) p.args[1] = Steps.absoluteTable(raw);
          else if (index == raw / 10) p.args[1] = Steps.table(raw);
        } catch (Throwable t) { Hook.logOnce("policy: " + t); }
      }
    });

    // Android saves the stock step. The digit is saved beside it, and only used while the two agree.
    Hook.hook(handler, "persistVolume", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { if (isMusic(p.args[0])) save(p.args[0]); } catch (Throwable t) { Hook.logOnce("save: " + t); }
      }
    });
    Hook.log("loaded in system_server");
  }

  private static boolean isMusic(Object stream) throws Throwable { return streamType.getInt(stream) == STREAM_MUSIC; }

  private static Object music() throws Throwable {
    Object[] all = service == null ? null : (Object[]) states.get(service);
    return all == null ? null : all[STREAM_MUSIC];
  }

  private static ContentResolver resolver() throws Throwable {
    return (ContentResolver) Hook.get(service, "mContentResolver");
  }

  private static boolean mustConvert(ContentResolver cr) {
    return Settings.Global.getInt(cr, FROM_20, 0) == 1 && Settings.Global.getInt(cr, CONVERTED, 0) != 1;
  }

  private static void save(Object stream) throws Throwable {
    if (mustConvert(resolver())) return;
    StringBuilder s = new StringBuilder();
    synchronized (stream.getClass()) {
      SparseIntArray map = (SparseIntArray) indexes.get(stream);
      for (int i = 0; i < map.size(); i++) s.append(map.keyAt(i)).append(':').append(map.valueAt(i)).append(' ');
    }
    Settings.Global.putString(resolver(), SAVED, s.toString().trim());
  }

  private static void restore(Object stream) throws Throwable {
    String saved = Settings.Global.getString(resolver(), SAVED);
    if (saved == null || saved.isEmpty()) return;
    int n = 0;
    synchronized (stream.getClass()) {
      SparseIntArray map = (SparseIntArray) indexes.get(stream);
      for (String entry : saved.split(" ")) {
        String[] kv = entry.split(":");
        int device = Integer.parseInt(kv[0]), raw = Integer.parseInt(kv[1]), i = map.indexOfKey(device);
        if (i < 0 || raw % 10 == 0 || raw % 10 > 4 || map.valueAt(i) / 10 != raw / 10 || raw / 10 >= Steps.STOCK_MAX) continue;
        map.put(device, raw);
        n++;
      }
    }
    Hook.log("restored: " + n);
  }

  /** Once. If it is interrupted it runs again, which makes the volume lower, never higher. */
  private static void convertFrom20(Object stream, Class<?> audioSystem) throws Throwable {
    ContentResolver cr = resolver();
    if (!mustConvert(cr)) return;
    Object settings = Hook.get(service, "mSettings");
    Method read = settings.getClass().getMethod("getSystemIntForUser", ContentResolver.class, String.class, int.class, int.class);
    Method write = settings.getClass().getMethod("putSystemIntForUser", ContentResolver.class, String.class, int.class, int.class);
    Method name = Hook.method(stream.getClass(), "getSettingNameForDevice", int.class);
    StringBuilder s = new StringBuilder();
    for (Object device : (Set<?>) Hook.field(audioSystem, "DEVICE_OUT_ALL_SET").get(null)) {
      String key = (String) name.invoke(stream, device);
      int old = (Integer) read.invoke(settings, cr, key, -1, USER_CURRENT);
      if (old <= 0) continue;
      int raw = Steps.raw(old);
      write.invoke(settings, cr, key, raw / 10, USER_CURRENT);
      s.append(device).append(':').append(raw).append(' ');
    }
    Settings.Global.putString(cr, SAVED, s.toString().trim());
    Settings.Global.putInt(cr, CONVERTED, 1);
    Hook.log("converted from 20 steps: " + s);
  }
}
