package com.q25.volume;

/** Plays nothing. Loudness is from the volume table in this phone's audio parameters. */
public class StepsTest {
  static final int[] TABLE = {-64, -42, -39, -36, -33, -30, -27, -24, -21, -18, -15, -12, -9, -6, -3, 0};

  static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

  public static void main(String[] args) {
    System.out.println("level  index x10  module off  AVRCP  Bluetooth  speaker");
    for (int l = 0; l <= 20; l++) {
      int r = Steps.raw(l);
      System.out.printf("%4d%%  %8d  %9d%%  %5d  %6d dB  %4d dB%n", 5 * l, r, Steps.percent(r / 10, 15),
          Steps.toAvrcp(r), TABLE[Steps.absoluteTable(r)], TABLE[Steps.table(r)]);
      check(Steps.level(r) == l, "level " + l);
      check(Steps.percent(l, 20) == 5 * l, "percentage " + l);
      // Android rounds in some places and cuts in others. Both must drop the digit.
      check(r / 10 == (r + 5) / 10, "same step either way at " + l);
      check(r / 10 <= 15 && (r > 0) == (r / 10 > 0), "a stock step at " + l);
      // Module off: never louder, except 5%, which stays at the lowest stock step instead of silence.
      check(l == 1 ? r / 10 == 1 : r / 10 / 15.0 <= l / 20.0 + 1e-9, "not louder when off at " + l);
      check(l / 20.0 - r / 10 / 15.0 <= 0.0501, "at most 5 points lower at " + l);
      check(Steps.fromAvrcp(Steps.toAvrcp(r)) == r, "to the headset and back at " + l);
      check(Steps.digit(Steps.flags(r) | 64) == r % 10, "digit in the flags at " + l);
      check(((Steps.flags(r) | 0x1011) & ~Steps.FLAG_BITS) == 0x1011, "other flags survive at " + l);
      if (l < 20) check(Steps.next(r, 1) == Steps.raw(l + 1), "up from " + l);
      if (l > 0) check(Steps.next(r, -1) == Steps.raw(l - 1), "down from " + l);
    }
    check(Steps.next(0, -1) == 0 && Steps.next(150, 1) == 150, "ends");
    check(Steps.digit(0x1011) == -1 && Steps.digit(-1) == -1, "calls that are not marked");
    // From a stock step, which other apps still set, a key always moves the right way.
    for (int c = 0; c <= 15; c++) {
      int q = Steps.quarters(c * 10);
      if (c < 15) check(Steps.quarters(Steps.next(c * 10, 1)) > q, "up from stock " + c);
      if (c > 0) check(Steps.quarters(Steps.next(c * 10, -1)) < q, "down from stock " + c);
      check(Steps.table(c * 10) == c, "stock speaker loudness at " + c);
    }
    for (int l = 0; l <= 20; l++) {
      int r = Steps.raw(l), n = Steps.raw(Math.min(20, l + 1));
      check(Steps.table(r) >= (l > 0 ? 1 : 0) && Steps.table(r) <= 15, "in the table at " + l);
      check(Steps.absoluteTable(r) >= (l > 0 ? 1 : 0) && Steps.absoluteTable(r) <= 15, "in the table (BT) at " + l);
      if (l == 0) continue;
      int bt = TABLE[Steps.absoluteTable(n)] - TABLE[Steps.absoluteTable(r)], sp = TABLE[Steps.table(n)] - TABLE[Steps.table(r)];
      check(bt >= 0 && bt <= 3, "Bluetooth jump at " + l);
      check(sp >= 0 && sp <= 3, "speaker jump at " + l);
    }
    for (int v = 0; v <= 127; v++) check(Math.abs(Steps.level(Steps.fromAvrcp(v)) / 20.0 - v / 127.0) < 0.05, "headset " + v);
    System.out.println("OK");
  }
}
