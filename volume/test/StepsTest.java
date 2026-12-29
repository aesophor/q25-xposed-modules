package com.q25.volume;

/** Loudness between neighbouring steps, from the volume table in this phone's audio parameters. */
public class StepsTest {
  static final int[] TABLE = {-64, -42, -39, -36, -33, -30, -27, -24, -21, -18, -15, -12, -9, -6, -3, 0};

  static int bluetooth(int step) { return TABLE[Steps.toTable(Steps.absoluteIndex(step, 20))]; }

  static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

  public static void main(String[] args) {
    System.out.println("step   Bluetooth (Android's part)   speaker and wired");
    for (int i = 0; i <= 20; i++)
      System.out.printf("%3d%%  %4d dB  %4d dB%n", Steps.percent(i, 20), bluetooth(i), TABLE[Steps.toTable(i)]);

    check(Steps.toTable(0) == 0 && Steps.toTable(20) == 15, "ends");
    check(Steps.toTable(99) == 15 && Steps.toTable(-1) == 0, "never outside the table");
    for (int i = 0; i <= 20; i++) check(Steps.percent(i, 20) == 5 * i, "5% steps");
    for (int i = 1; i <= 20; i++) {
      check(Steps.toTable(i) >= 1 && Steps.toTable(i) <= 15, "heard at step " + i);
      // Never louder than the stock volume at the same percentage, rounded up to its next step.
      check(Steps.toTable(i) <= Math.ceil(i * 15 / 20.0), "not louder at step " + i);
      if (i >= 6) check(bluetooth(i) == 0, "full signal from 30%");
    }
    for (int i = 1; i < 20; i++) {
      int b = bluetooth(i + 1) - bluetooth(i), s = TABLE[Steps.toTable(i + 1)] - TABLE[Steps.toTable(i)];
      check(b >= 0 && b <= 3, "Bluetooth jump at " + i);
      check(s >= 0 && s <= 3, "speaker jump at " + i);
    }
    for (int i = 0; i <= 15; i++) check(Steps.absoluteIndex(i, 15) <= 15, "15-step streams stay in the table");
    check(Steps.absoluteIndex(0, 15) == 0 && Steps.absoluteIndex(15, 15) == 15, "15-step streams: ends");
    check(Steps.safeIndex(100) == 130, "safe volume");
    check(Steps.percent(3, 0) == 0, "no maximum yet");
    System.out.println("OK");
  }
}
