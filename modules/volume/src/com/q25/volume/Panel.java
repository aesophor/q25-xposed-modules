package com.q25.volume;

import static com.q25.volume.Hook.STREAM_MUSIC;

import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.media.AudioManager;
import android.os.Message;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;

/** SystemUI's volume panel: 20 levels on the media slider, and a percentage above each slider. */
final class Panel {
  private static final int STREAM_RING = 2, SET_STREAM_VOLUME = 10;
  private static final String LABEL_TAG = "q25_volume_percent";

  private Panel() {}

  static void hook(ClassLoader cl) throws Throwable {
    Class<?> dialog = Class.forName("com.android.systemui.volume.VolumeDialogImpl", false, cl);
    Class<?> controller = Class.forName("com.android.systemui.volume.VolumeDialogControllerImpl", false, cl);
    Class<?> worker = Class.forName("com.android.systemui.volume.VolumeDialogControllerImpl$W", false, cl);
    Class<?> receiver = Class.forName("com.android.systemui.volume.VolumeDialogControllerImpl$Receiver", false, cl);
    Hook.deoptimize(worker, "handleMessage");
    Hook.deoptimize(controller, "onVolumeChangedW");
    Hook.deoptimize(receiver, "onReceive");

    // The media level is always asked for again: what comes in is the stock step.
    ThreadLocal<Boolean> working = new ThreadLocal<>();
    Hook.hook(controller, "updateStreamLevelW", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        if ((Integer) p.args[0] != STREAM_MUSIC) return;
        try {
          int raw = Hook.askRaw(Hook.get(p.thisObject, "mAudio"));
          if (raw >= 0) p.args[1] = Steps.level(raw);
        } catch (Throwable t) { Hook.logOnce("level: " + t); }
      }
    });
    Hook.hook(worker, "handleMessage", new XC_MethodHook() {
      @Override protected void beforeHookedMethod(MethodHookParam p) {
        working.set(true);
        Message m = (Message) p.args[0];
        if (m.what != SET_STREAM_VOLUME || m.arg1 != STREAM_MUSIC) return;
        try {
          AudioManager audio = (AudioManager) Hook.get(Hook.get(p.thisObject, "this$0"), "mAudio");
          if (Hook.askRaw(audio) < 0) return;
          int raw = Steps.raw(m.arg2);
          p.setResult(null);  // first: Android's own call would take the level for a stock step
          audio.setStreamVolume(STREAM_MUSIC, raw / 10, Steps.flags(raw));
        } catch (Throwable t) { Hook.logOnce("slider: " + t); }
      }
      @Override protected void afterHookedMethod(MethodHookParam p) { working.remove(); }
    });
    Hook.hook(AudioManager.class, "getStreamMaxVolume", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        if ((Integer) p.args[0] == STREAM_MUSIC && working.get() != null && Hook.askRaw(p.thisObject) >= 0) {
          p.setResult(Steps.LEVELS);
        }
      }
    });

    Hook.hook(dialog, "initRow", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { addLabel(p.args[0]); } catch (Throwable t) { Hook.logOnce("label: " + t); }
      }
    });
    Hook.hook(dialog, "updateVolumeRowH", new XC_MethodHook() {
      @Override protected void afterHookedMethod(MethodHookParam p) {
        try { updateLabel(p.args[0]); } catch (Throwable t) { Hook.logOnce("percentage: " + t); }
      }
    });
    Hook.log("loaded in com.android.systemui");
  }

  /** Inside the row and directly above its slider, so it moves, fades and themes with the panel. */
  private static void addLabel(Object row) throws Throwable {
    View slider = (View) Hook.get(row, "slider");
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
    Object state = Hook.get(row, "ss");
    TextView label = ((View) Hook.get(row, "view")).findViewWithTag(LABEL_TAG);
    if (state == null || label == null) return;
    // Like the slider: muted is 0, except for the ringer, whose level already says so.
    boolean muted = (Boolean) Hook.get(state, "muted") && (Integer) Hook.get(row, "stream") != STREAM_RING;
    String text = Steps.percent(muted ? 0 : (Integer) Hook.get(state, "level"), (Integer) Hook.get(state, "levelMax")) + "%";
    if (!text.contentEquals(label.getText())) label.setText(text);
  }
}
