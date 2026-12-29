package com.q25.volume;

import static com.q25.volume.Hook.STREAM_MUSIC;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.provider.Settings;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.util.Map;

/**
 * The Bluetooth app sends the volume to the headset, on a scale of 0 to 127, and remembers it for each headset. Its
 * own list keeps the stock steps; the exact ones are in a file of the module's.
 */
final class Bluetooth {
  private static final int FLAG_BLUETOOTH_ABS_VOLUME = 64;
  private static final String FILE = "q25_volume", CONVERTED = "converted";
  /** The volume of the headset's own change that is being passed on. */
  private static final ThreadLocal<Integer> fromHeadset = new ThreadLocal<>();

  private Bluetooth() {}

  static void hook(ClassLoader cl) throws Throwable {
    Class<?> manager = Class.forName("com.android.bluetooth.avrcp.AvrcpVolumeManager", false, cl);
    Class<?> target = Class.forName("com.android.bluetooth.avrcp.AvrcpTargetService", false, cl);
    Hook.deoptimize(target, "sendVolumeChanged");
    for (String m : new String[] {"onAudioDevicesAdded", "deviceConnected", "volumeDeviceSwitched", "setVolume"}) {
      Hook.deoptimize(manager, m);
    }

    XposedBridge.hookAllConstructors(manager, new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        // Not while an older version still runs in system_server: it would save volumes out of 20 again.
        try {
          int max = ((AudioManager) p.args[1]).getStreamMaxVolume(STREAM_MUSIC);
          if (max == Steps.STOCK_MAX) convertFrom20((Context) p.args[0]);
        } catch (Throwable t) { Hook.logOnce("convert: " + t); }
      }
    });

    // Phone to headset.
    Hook.hook(manager, "sendVolumeChanged", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        try {
          int raw = Hook.askRaw(Hook.get(p.thisObject, "mAudioManager"));
          if (raw < 0 || raw / 10 != (Integer) p.args[1]) return;
          BluetoothDevice device = (BluetoothDevice) p.args[0];
          send(p.thisObject, device, raw);
          Hook.method(manager, "storeVolumeForDevice", BluetoothDevice.class).invoke(p.thisObject, device);
          p.setResult(null);
        } catch (Throwable t) { Hook.logOnce("to headset: " + t); }
      }
    });

    // Headset to phone.
    Hook.hook(manager, "setVolume", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        fromHeadset.set(Steps.fromAvrcp((Integer) p.args[1]));
      }
      @Override protected void afterHookedMethod(MethodHookParam p) { fromHeadset.remove(); }
    });
    Hook.hook(AudioManager.class, "setStreamVolume", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        Integer raw = fromHeadset.get();
        if (raw == null || (Integer) p.args[0] != STREAM_MUSIC) return;
        fromHeadset.remove();
        if (Hook.askRaw(p.thisObject) < 0) return;
        p.args[1] = raw / 10;
        p.args[2] = (Integer) p.args[2] | Steps.flags(raw);
      }
    });

    Hook.hook(manager, "storeVolumeForDevice", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        if (p.args.length != 2) return;
        try {
          int raw = Hook.askRaw(Hook.get(p.thisObject, "mAudioManager"));
          if (raw >= 0 && raw / 10 == (Integer) p.args[1]) {
            file((Context) Hook.get(p.thisObject, "mContext")).edit()
                .putInt(((BluetoothDevice) p.args[0]).getAddress(), raw).apply();
          }
        } catch (Throwable t) { Hook.logOnce("remember: " + t); }
      }
    });

    // Connected: Android has set the stock step on both sides. Put the exact volume back.
    Hook.hook(manager, "switchVolumeDevice", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try {
          BluetoothDevice device = (BluetoothDevice) p.args[0];
          AudioManager audio = (AudioManager) Hook.get(p.thisObject, "mAudioManager");
          int raw = file((Context) Hook.get(p.thisObject, "mContext")).getInt(device.getAddress(), 0);
          Object stock = ((Map<?, ?>) Hook.get(p.thisObject, "mVolumeMap")).get(device);
          Object absolute = ((Map<?, ?>) Hook.get(p.thisObject, "mDeviceMap")).get(device);
          if (raw % 10 == 0 || !Boolean.TRUE.equals(absolute) || !Integer.valueOf(raw / 10).equals(stock)) return;
          int now = Hook.askRaw(audio);
          if (now < 0) return;
          // With this flag Android ignores the call unless a Bluetooth headset is in use, and does not send it back.
          if (now / 10 == raw / 10) {
            audio.setStreamVolume(STREAM_MUSIC, raw / 10, FLAG_BLUETOOTH_ABS_VOLUME | Steps.flags(raw));
          }
          send(p.thisObject, device, raw);
        } catch (Throwable t) { Hook.logOnce("connect: " + t); }
      }
    });
    Hook.log("loaded in com.android.bluetooth");
  }

  private static void send(Object manager, BluetoothDevice device, int raw) throws Throwable {
    Object link = Hook.get(manager, "mNativeInterface");
    Hook.method(link.getClass(), "sendVolumeChanged", String.class, int.class)
        .invoke(link, device.getAddress(), Steps.toAvrcp(raw));
  }

  private static SharedPreferences file(Context c) { return c.getSharedPreferences(FILE, 0); }

  /** Once: versions before 1.1 left volumes out of 20 in the app's list. Interrupted, it only gets quieter. */
  private static void convertFrom20(Context c) throws Throwable {
    if (Settings.Global.getInt(c.getContentResolver(), SystemServer.FROM_20, 0) != 1) return;
    if (file(c).getBoolean(CONVERTED, false)) return;
    SharedPreferences list = c.getSharedPreferences("bluetooth_volume_map", 0);
    SharedPreferences.Editor stock = list.edit(), exact = file(c).edit();
    int n = 0;
    for (Map.Entry<String, ?> e : list.getAll().entrySet()) {
      if (!(e.getValue() instanceof Integer)) continue;
      int raw = Steps.raw((Integer) e.getValue());
      stock.putInt(e.getKey(), raw / 10);
      exact.putInt(e.getKey(), raw);
      n++;
    }
    if (stock.commit()) exact.putBoolean(CONVERTED, true).commit();
    Hook.log("converted from 20 steps: " + n + " headsets");
  }
}
