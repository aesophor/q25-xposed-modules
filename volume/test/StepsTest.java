package com.q25.volume;

/** Loudness between neighbouring steps, from the curve in this phone's audio policy. */
public class StepsTest {
  static final double[][] CURVE = {{1, -58}, {20, -40}, {60, -17}, {100, 0}};

  static double db(int index, int max) {
    double x = 100.0 * index / max;
    for (int i = 1; i < CURVE.length; i++) {
      double[] a = CURVE[i - 1], b = CURVE[i];
      if (x <= b[0]) return a[1] + (x - a[0]) * (b[1] - a[1]) / (b[0] - a[0]);
    }
    return 0;
  }

  static int stock(int i, int max) {
    float[] f = {0.6f, 0.8f, 0.9f};
    return i == 0 ? 0 : i <= 3 ? (int) (max * 10 * f[i - 1]) / 10 : max;
  }

  static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

  public static void main(String[] args) {
    System.out.println("Android's own part of the Bluetooth volume");
    System.out.println("stock, 15 steps:");
    for (int i = 1; i <= 5; i++) System.out.printf("  %3d%%  %6.1f dB%n", Steps.percent(i, 15), db(stock(i, 15), 15));
    System.out.println("module, 20 steps:");
    for (int i = 1; i <= 11; i++)
      System.out.printf("  %3d%%  %6.1f dB%n", Steps.percent(i, 20), db(Steps.absoluteIndex(i, 20), 20));

    for (int i = 0; i <= 20; i++) check(Steps.percent(i, 20) == 5 * i, "5% steps");
    for (int max : new int[] {7, 15, 20}) {
      check(Steps.absoluteIndex(0, max) == 0, "silent at 0");
      check(Steps.absoluteIndex(max, max) == max, "full at max");
      for (int i = 1; i < max; i++) {
        int d = Steps.absoluteIndex(i + 1, max) - Steps.absoluteIndex(i, max);
        check(d == 0 || d == 1, "smooth at " + i + "/" + max);
      }
    }
    for (int i = 1; i < 20; i++) {
      check(db(Steps.absoluteIndex(i + 1, 20), 20) - db(Steps.absoluteIndex(i, 20), 20) < 3, "Bluetooth step " + i);
      if (i > 3) check(db(i + 1, 20) - db(i, 20) < 3, "speaker step " + i);
    }
    check(Steps.safeIndex(100, 15, 20) == 130, "safe volume");
    check(Steps.percent(3, 0) == 0, "no maximum yet");
    System.out.println("OK");
  }
}
