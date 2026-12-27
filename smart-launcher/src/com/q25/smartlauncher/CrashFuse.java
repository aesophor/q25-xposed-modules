package com.q25.smartlauncher;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Keeps the module from making the launcher unusable, for example after an update of Smart Launcher.
 *
 * If the launcher crashes twice within 10 minutes, it starts without the module until 10 minutes have passed since the
 * last crash. It is then tried again, so that crashes of Smart Launcher's own do not turn it off for good. Who caused
 * the crash does not matter, because that cannot be known.
 */
final class CrashFuse {
  private static final long WINDOW = 10 * 60 * 1000;
  static boolean recorded;

  /** Returns true if the module must stay off, and starts watching for crashes if not. */
  static boolean isBlown(String dataDir, Thread main) {
    File file = new File(dataDir, "files/q25_crashes");  // the times of the last two crashes
    if (isBlown(read(file), System.currentTimeMillis())) return true;
    // Smart Launcher sets its own default handler later. It calls the one that was there before, but not always.
    Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
      record(file);
      if (before != null) before.uncaughtException(t, e);
    });
    // On the main thread, where most crashes happen, a handler of its own comes first and then calls the default one.
    main.setUncaughtExceptionHandler((t, e) -> {
      record(file);
      Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
      if (next != null) next.uncaughtException(t, e);
    });
    return false;
  }

  /** A crash can come through both handlers, but a process crashes only once. */
  private static synchronized void record(File file) {
    if (recorded) return;
    recorded = true;
    try { write(file, new long[] {read(file)[1], System.currentTimeMillis()}); } catch (Throwable x) { /* crashing anyway */ }
  }

  static boolean isBlown(long[] crashes, long now) {
    // A time in the future means that the clock was changed.
    return crashes[0] > 0 && crashes[1] <= now && now - crashes[1] < WINDOW && crashes[1] - crashes[0] < WINDOW;
  }

  static long[] read(File f) {
    try {
      String[] s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim().split(" ");
      return new long[] {Long.parseLong(s[0]), Long.parseLong(s[1])};
    } catch (IOException | RuntimeException e) { return new long[2]; }
  }

  static void write(File f, long[] v) throws IOException {
    f.getParentFile().mkdirs();
    Files.write(f.toPath(), (v[0] + " " + v[1]).getBytes(StandardCharsets.UTF_8));
  }
}
