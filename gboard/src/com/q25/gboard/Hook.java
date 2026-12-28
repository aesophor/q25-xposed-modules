package com.q25.gboard;

import android.inputmethodservice.InputMethodService;
import android.text.InputType;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodSession;

import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Android text fields (MetaKeyKeyListener) cycle ALT through three states: tapped = applies to the next key, tapped
 * twice = locked, tapped again = off. The state lives in the app that owns the text field, but every key goes to the
 * keyboard app first. So the ALT press itself is reported as handled here, and no text field ever sees it.
 * Holding ALT still types symbols: each key event carries its own "ALT is down" flag, set by the system.
 * SYM is KEYCODE_ALT_RIGHT on the Q25 and locks the same way, so it is covered too.
 *
 * SYM+S and SYM+W open Gboard's symbol and emoji pickers. Gboard's own shortcuts are ALT+S and ALT+period, but it only
 * runs a shortcut if the key types no character, and the Q25's key map gives ALT+S a "4". So for those two keys Gboard
 * is told that there is no character. The Q25 has no period key, so Gboard gets SYM+W as SYM+period. Apps still see W.
 * SYM+E would be the obvious emoji key, but the keyboard's firmware sends nothing for it.
 *
 * SYM+A, C and V select all, copy and paste, in text fields only.
 *
 * The $ key is KEYCODE_GRAVE and the Q25's key map has no entry for it, so Android types a backtick. It types $ here,
 * ~ with shift and ` with ALT. The key code stays the same, so shortcuts on that key keep working.
 *
 * Termux reads the left ALT as a terminal's Meta key: ALT+B sends ESC b instead of "!". So in its terminal, ALT+key is
 * typed here as the key's symbol. Termux's on-screen ALT button is still Meta, and Ctrl+ALT shortcuts still work.
 *
 * Shift+Space switches to Gboard's next enabled language.
 * Only framework methods are hooked, because Gboard's own names change with every release.
 */
public final class Hook implements IXposedHookLoadPackage {
  private static boolean installed;
  private static boolean wIsPeriod;
  private static int editKeyDown;
  private static boolean dollarDown;
  private static boolean languageDown;
  private static final Set<Integer> termuxKeysDown = new HashSet<>();
  private static InputMethodService service;

  @Override public void handleLoadPackage(LoadPackageParam lp) {
    if (!lp.packageName.equals("com.google.android.inputmethod.latin")) return;
    synchronized (Hook.class) {
      if (installed) return;
      installed = true;
    }
    try {
      Class<?> session = Class.forName(
          "android.inputmethodservice.AbstractInputMethodService$AbstractInputMethodSessionImpl");
      int n = XposedBridge.hookAllMethods(session, "dispatchKeyEvent", new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
          KeyEvent e = (KeyEvent) p.args[1];
          if (termuxSymbol(e)) { finish(p); return; }
          if (e.getKeyCode() == KeyEvent.KEYCODE_W) { p.args[1] = symWToPeriod(e); return; }
          if (!isAlt(e.getKeyCode()) && !edit(e) && !dollar(e) && !language(e)) return;
          finish(p);
        }

        private void finish(MethodHookParam p) {
          InputMethodSession.EventCallback done = (InputMethodSession.EventCallback) p.args[2];
          if (done != null) done.finishedEvent((Integer) p.args[0], true);
          p.setResult(null);
        }
      }).size();
      XposedBridge.hookAllMethods(InputMethodService.class, "onCreate", new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) { service = (InputMethodService) p.thisObject; }
      });
      int chars = XposedBridge.hookAllMethods(KeyEvent.class, "getUnicodeChar", new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
          KeyEvent e = (KeyEvent) p.thisObject;
          int k = e.getKeyCode();
          if ((k == KeyEvent.KEYCODE_S || k == KeyEvent.KEYCODE_PERIOD) && isSymHeld(e)) p.setResult(0);
        }
      }).size();
      log("loaded in " + lp.processName + ": dispatchKeyEvent=" + n + " getUnicodeChar=" + chars);
    } catch (Throwable t) { log("install failed: " + t); }
  }

  /** Runs SYM+A/C/V. True if the event belongs to one of them, including its repeats and its release. */
  private static boolean edit(KeyEvent e) {
    int k = e.getKeyCode();
    if (e.getAction() != KeyEvent.ACTION_DOWN) {
      if (k != editKeyDown) return false;
      editKeyDown = 0;
      return true;
    }
    if (e.getRepeatCount() > 0) return k == editKeyDown;
    editKeyDown = 0;
    int action = k == KeyEvent.KEYCODE_A ? android.R.id.selectAll
        : k == KeyEvent.KEYCODE_C ? android.R.id.copy
        : k == KeyEvent.KEYCODE_V ? android.R.id.paste : 0;
    if (action == 0 || !isSymHeld(e) || service == null) return false;
    EditorInfo field = service.getCurrentInputEditorInfo();
    InputConnection ic = service.getCurrentInputConnection();
    if (field == null || field.inputType == InputType.TYPE_NULL || ic == null) return false;
    ic.finishComposingText();
    ic.performContextMenuAction(action);
    editKeyDown = k;
    return true;
  }

  /** Types the $ key's character. Ctrl and Meta combinations are left alone. */
  private static boolean dollar(KeyEvent e) {
    if (e.getKeyCode() != KeyEvent.KEYCODE_GRAVE) return false;
    if (e.getAction() != KeyEvent.ACTION_DOWN) {
      boolean ours = dollarDown;
      dollarDown = false;
      return ours;
    }
    if (e.getRepeatCount() > 0 && !dollarDown) return false;
    dollarDown = false;
    InputConnection ic = service == null ? null : service.getCurrentInputConnection();
    if (ic == null || e.isCtrlPressed() || e.isMetaPressed()) return false;
    ic.finishComposingText();
    ic.commitText(e.isAltPressed() ? "`" : e.isShiftPressed() ? "~" : "$", 1);
    dollarDown = true;
    return true;
  }

  /** Types left ALT+key's symbol in Termux's terminal. Keys without a symbol, such as Enter, are left alone. */
  private static boolean termuxSymbol(KeyEvent e) {
    int k = e.getKeyCode();
    if (e.getAction() != KeyEvent.ACTION_DOWN) return termuxKeysDown.remove(k);
    boolean ours = termuxKeysDown.contains(k);
    if (e.getRepeatCount() == 0) {
      termuxKeysDown.remove(k);
      ours = false;
    } else if (!ours) return false;
    // From here on, a repeat of one of our keys is always swallowed, even if ALT was let go first.
    if ((e.getMetaState() & KeyEvent.META_ALT_LEFT_ON) == 0 || isSymHeld(e) || e.isCtrlPressed() || e.isMetaPressed()
        || k == KeyEvent.KEYCODE_GRAVE || service == null) return ours;
    EditorInfo field = service.getCurrentInputEditorInfo();
    InputConnection ic = service.getCurrentInputConnection();
    // The terminal has no input class. Termux's real text fields do, and ALT already works there.
    if (field == null || ic == null || !"com.termux".equals(field.packageName)
        || (field.inputType & InputType.TYPE_MASK_CLASS) != 0) return ours;
    int c = e.getUnicodeChar(e.getMetaState());
    if (c <= ' ') return ours; // Also covers dead keys, which are negative.
    if (c == KeyCharacterMap.PICKER_DIALOG_INPUT) return ours; // ALT+Space's entry in the key map, not a character.
    ic.commitText(new String(Character.toChars(c)), 1);
    termuxKeysDown.add(k);
    return true;
  }

  private static boolean language(KeyEvent e) {
    if (e.getKeyCode() != KeyEvent.KEYCODE_SPACE) return false;
    if (e.getAction() != KeyEvent.ACTION_DOWN) {
      boolean ours = languageDown;
      languageDown = false;
      return ours;
    }
    if (e.getRepeatCount() > 0) return languageDown;
    languageDown = false;
    if (service == null || !e.isShiftPressed() || e.isAltPressed() || e.isCtrlPressed() || e.isMetaPressed()) return false;
    InputConnection ic = service.getCurrentInputConnection();
    // The text field saw Shift but not the space, so it would take Shift as a tap and capitalize the next letter.
    if (ic != null) ic.clearMetaKeyStates(KeyEvent.META_SHIFT_ON);
    languageDown = service.switchToNextInputMethod(true);
    return languageDown;
  }

  /** The release follows its press, even if SYM was let go first, so Gboard never sees half a key press. */
  private static KeyEvent symWToPeriod(KeyEvent e) {
    boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
    if (down && e.getRepeatCount() == 0) wIsPeriod = isSymHeld(e);
    if (!wIsPeriod) return e;
    if (!down) wIsPeriod = false;
    return new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_PERIOD, e.getRepeatCount(),
        e.getMetaState(), e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource());
  }

  private static boolean isSymHeld(KeyEvent e) {
    return (e.getMetaState() & KeyEvent.META_ALT_RIGHT_ON) != 0;
  }

  private static boolean isAlt(int keyCode) {
    return keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT;
  }

  static void log(String s) { XposedBridge.log("Q25Gboard: " + s); }
}
