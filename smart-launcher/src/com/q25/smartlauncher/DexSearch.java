package com.q25.smartlauncher;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Finds the methods whose code contains a given int constant. Reads the APK only; no app class is loaded. */
final class DexSearch {
  /** Returns "class#method" names. */
  static Set<String> methodsUsing(String apk, int constant) throws IOException {
    Set<String> found = new HashSet<>();
    try (ZipFile zip = new ZipFile(apk)) {
      for (int i = 1; ; i++) {
        ZipEntry e = zip.getEntry(i == 1 ? "classes.dex" : "classes" + i + ".dex");
        if (e == null) return found;
        byte[] b = new byte[(int) e.getSize()];
        try (DataInputStream in = new DataInputStream(zip.getInputStream(e))) { in.readFully(b); }
        new DexSearch(b).search(constant, found);
      }
    }
  }

  private final byte[] b;
  private final ByteBuffer d;
  private int pos;

  private DexSearch(byte[] b) {
    this.b = b;
    d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
  }

  private void search(int constant, Set<String> found) {
    List<Integer> hits = new ArrayList<>();
    for (int i = 0; i + 6 <= b.length; i += 2) {  // code is aligned to 2 bytes
      if (b[i] == 0x14 && d.getInt(i + 2) == constant) hits.add(i + 2);  // 0x14: const vAA, #+BBBBBBBB
    }
    if (hits.isEmpty()) return;
    int classes = d.getInt(96), classOff = d.getInt(100);
    for (int i = 0; i < classes; i++) {
      pos = d.getInt(classOff + i * 32 + 24);
      if (pos == 0) continue;
      int fields = uleb() + uleb(), direct = uleb(), virtual = uleb();
      for (int f = 0; f < fields; f++) { uleb(); uleb(); }
      methods(direct, hits, found);
      methods(virtual, hits, found);
    }
  }

  private void methods(int count, List<Integer> hits, Set<String> found) {
    for (int m = 0, id = 0; m < count; m++) {
      id += uleb();
      uleb();
      int code = uleb();
      if (code == 0) continue;
      int start = code + 16, end = start + d.getInt(code + 12) * 2;
      for (int at : hits) {
        if (at < start || at >= end) continue;
        int ref = d.getInt(92) + id * 8;
        String cls = string(d.getInt(d.getInt(68) + (d.getShort(ref) & 0xffff) * 4));
        found.add(cls.substring(1, cls.length() - 1).replace('/', '.') + "#" + string(d.getInt(ref + 4)));
      }
    }
  }

  private int uleb() {
    int v = 0, shift = 0, x;
    do {
      x = b[pos++];
      v |= (x & 0x7f) << shift;
      shift += 7;
    } while (x < 0);
    return v;
  }

  private String string(int id) {
    int at = d.getInt(d.getInt(60) + id * 4);
    while (b[at++] < 0) { /* skips the length */ }
    int end = at;
    while (b[end] != 0) end++;
    return new String(b, at, end - at, StandardCharsets.UTF_8);
  }
}
