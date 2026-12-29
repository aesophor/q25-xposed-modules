package com.q25.volume;

/**
 * The volume maths, without Android classes so that test.sh can check it.
 *
 * Android keeps an index as step x 10 and drops the last digit whenever it saves the volume or hands it out. The
 * media volume stays on the stock 15 steps, and that digit says how far it is towards the next one: 5% is 0.75 of a
 * step, so 1 to 3 are quarters of a step. Without the module the digit is dropped, which leaves the stock step
 * below. 5% itself would be left with 0, silence, so it is kept as step 1 with the digit 4.
 */
final class Steps {
  /** What the volume keys and the volume panel show: 5% each. */
  static final int LEVELS = 20;
  static final int STOCK_MAX = 15;
  private static final int FIRST = 14;
  /** Marks a setStreamVolume() call that carries the digit in its flags. Android uses the lower bits only. */
  private static final int MARK = 1 << 27, DIGIT_SHIFT = 28;
  static final int FLAG_BITS = MARK | 7 << DIGIT_SHIFT;

  private Steps() {}

  /** Level (0 to 20) to index x 10. */
  static int raw(int level) {
    int l = Math.max(0, Math.min(LEVELS, level));
    return l == 1 ? FIRST : l * 3 / 4 * 10 + l * 3 % 4;
  }

  /** Position in quarters of a stock step, 0 to 60. A level is 3 of them. */
  static int quarters(int raw) {
    if (raw == FIRST) return 3;
    return raw / 10 * 4 + Math.min(3, raw % 10);
  }

  static int level(int raw) {
    int q = quarters(raw);
    return q == 0 ? 0 : Math.max(1, Math.round(q / 3f));
  }

  /** The next level up or down. A volume between two levels, set by another app, goes to the nearest one there. */
  static int next(int raw, int direction) {
    int q = quarters(raw);
    return raw(direction > 0 ? q / 3 + 1 : (q + 2) / 3 - 1);
  }

  static int flags(int raw) { return MARK | raw % 10 << DIGIT_SHIFT; }

  /** The digit in a marked call's flags; -1 if the call is not marked. */
  static int digit(int flags) { return (flags & MARK) == 0 || flags < 0 ? -1 : flags >> DIGIT_SHIFT & 7; }

  /** Bluetooth's own scale, 0 to 127. */
  static int toAvrcp(int raw) { return Math.round(level(raw) * 127f / LEVELS); }

  static int fromAvrcp(int avrcp) {
    return avrcp <= 0 ? 0 : raw(Math.max(1, Math.round(avrcp * (float) LEVELS / 127)));
  }

  /**
   * The index for the audio policy. MediaTek's volume table has 16 entries, -64 dB, then -42 dB to 0 dB in steps of
   * 3 dB (PlaybackVolDigi_AudioParam.xml); an index past its end plays nothing at all.
   */
  static int table(int raw) {
    return Math.min(STOCK_MAX, (quarters(raw) + 3) / 4);
  }

  /**
   * The same when the headset applies the volume (Bluetooth absolute volume). Many headsets are too loud at their
   * lowest steps, so Android also turns its own signal down there. Stock does it for steps 1 to 3 (-18, -12 and
   * -6 dB) and stops at step 4, a jump of 6 dB each time. This keeps about the same loudness but goes up 3 dB per
   * 5%, until 30%.
   */
  static int absoluteTable(int raw) {
    int q = quarters(raw);
    return q == 0 ? 0 : STOCK_MAX - Math.max(0, Math.round(6 - q / 3f));
  }

  static int percent(int level, int max) {
    return max <= 0 ? 0 : Math.round(level * 100f / max);
  }
}
