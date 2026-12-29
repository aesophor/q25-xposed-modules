package com.q25.volume;

/** The volume maths, without Android classes so that test.sh can check it. */
final class Steps {
  /** Media steps: 5% each. */
  static final int MEDIA_MAX = 20;

  private Steps() {}

  /**
   * How loud Android itself plays when the headset applies the volume (Bluetooth absolute volume), as an index
   * out of max. Many headsets are too loud at their lowest steps, so Android also turns its own signal down there.
   * Stock does it for steps 1 to 3 only (0.6, 0.8, 0.9 of max) and not at all from step 4, so the loudness jumps
   * between 3 and 4 and between the steps below. This starts about as low, and goes up by one index per step until
   * half the volume.
   */
  static int absoluteIndex(int index, int max) {
    if (index <= 0) return 0;
    return max - Math.max(0, max / 2 - index);
  }

  static int percent(int level, int max) {
    return max <= 0 ? 0 : Math.round(level * 100f / max);
  }

  /** The headphone warning's limit (index x 10), kept at the same share of the volume as with the stock steps. */
  static int safeIndex(int stockIndex, int stockMax, int max) {
    return stockMax <= 0 ? stockIndex : Math.round(stockIndex / 10f * max / stockMax) * 10;
  }
}
