package com.q25.volume;

/** The volume maths, without Android classes so that test.sh can check it. */
final class Steps {
  /** Media steps that the keys, the slider, apps and Bluetooth see: 5% each. */
  static final int MEDIA_MAX = 20;
  /**
   * What the audio policy may be given. MediaTek's volume table has 16 entries, -64 dB, then -42 dB to 0 dB in
   * steps of 3 dB (PlaybackVolDigi_AudioParam.xml). An index past the end plays nothing at all.
   */
  static final int TABLE_MAX = 15;
  /** The percentage from which Bluetooth headsets get the full signal: 30%. */
  private static final int FULL_FROM = 6;

  private Steps() {}

  /** Media step to table index. Never above the table, and never 0 for a step that should be heard. */
  static int toTable(int step) {
    int s = Math.max(0, Math.min(MEDIA_MAX, step));
    return (s * TABLE_MAX + MEDIA_MAX - 1) / MEDIA_MAX;
  }

  /**
   * How loud Android itself plays when the headset applies the volume (Bluetooth absolute volume), as a step out
   * of max. Many headsets are too loud at their lowest steps, so Android also turns its own signal down there.
   * Stock does it for steps 1 to 3 of 15 (-18, -12 and -6 dB) and stops at step 4, a jump of 6 dB each time. This
   * keeps the same loudness but goes up one table entry, 3 dB, per 5%.
   */
  static int absoluteIndex(int index, int max) {
    if (index <= 0) return 0;
    int below = Math.max(0, Math.round(FULL_FROM - (float) index * MEDIA_MAX / max));
    return (TABLE_MAX - below) * max / TABLE_MAX;
  }

  static int percent(int level, int max) {
    return max <= 0 ? 0 : Math.round(level * 100f / max);
  }

  /** The headphone warning's limit (index x 10), kept at the same share of the volume as with the stock steps. */
  static int safeIndex(int stockIndex) {
    return stockIndex / 10 * MEDIA_MAX / TABLE_MAX * 10;
  }
}
