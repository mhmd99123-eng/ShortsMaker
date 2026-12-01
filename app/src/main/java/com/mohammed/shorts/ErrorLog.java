package com.mohammed.shorts;

import android.content.Context;
import android.os.Build;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A small on-device log of crashes and failed operations, so a problem can be copied and sent
 * instead of guessed. Kept under ~200 KB (oldest lines dropped).
 */
final class ErrorLog {
  private static final long MAX = 200_000;
  private static Context app;

  static void init(Context c) {
    app = c.getApplicationContext();
    Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler(
        (t, e) -> {
          try {
            write("CRASH in thread " + t.getName(), e);
            app.getSharedPreferences("errorlog", 0).edit().putBoolean("crashed", true).commit();
          } catch (Throwable ignored) {
          }
          if (previous != null) previous.uncaughtException(t, e);
        });
  }

  static void record(String where, Throwable e) {
    write(where, e);
  }

  static void record(String where, String message) {
    write(where + ": " + message, null);
  }

  private static File file() {
    return new File(app.getFilesDir(), "errors.log");
  }

  private static synchronized void write(String title, Throwable e) {
    if (app == null) return;
    try {
      StringWriter sw = new StringWriter();
      PrintWriter pw = new PrintWriter(sw);
      pw.println("── " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " · " + title);
      if (e != null) e.printStackTrace(pw);
      pw.flush();
      File f = file();
      try (FileOutputStream o = new FileOutputStream(f, true)) {
        o.write(sw.toString().getBytes(StandardCharsets.UTF_8));
      }
      if (f.length() > MAX) {
        byte[] all = java.nio.file.Files.readAllBytes(f.toPath());
        int from = (int) (all.length - MAX / 2);
        try (FileOutputStream o = new FileOutputStream(f, false)) {
          o.write(all, from, all.length - from);
        }
      }
    } catch (Throwable ignored) {
    }
  }

  static String read(Context c) {
    StringBuilder sb = new StringBuilder();
    String version = "?";
    try {
      version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
    } catch (Exception ignored) {
    }
    sb.append("ShortsMaker ").append(version).append(" · ").append(Build.MANUFACTURER).append(' ')
        .append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE)
        .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n\n");
    File f = new File(c.getFilesDir(), "errors.log");
    if (!f.exists() || f.length() == 0) return sb.append("ما فيه أخطاء مسجّلة ✓").toString();
    try {
      sb.append(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    } catch (IOException e) {
      sb.append("تعذّر قراءة السجل");
    }
    return sb.toString();
  }

  static boolean isEmpty(Context c) {
    File f = new File(c.getFilesDir(), "errors.log");
    return !f.exists() || f.length() == 0;
  }

  static void clear(Context c) {
    new File(c.getFilesDir(), "errors.log").delete();
    c.getSharedPreferences("errorlog", 0).edit().putBoolean("crashed", false).apply();
  }

  /** True once after a crash. */
  static boolean takeCrashFlag(Context c) {
    boolean v = c.getSharedPreferences("errorlog", 0).getBoolean("crashed", false);
    if (v) c.getSharedPreferences("errorlog", 0).edit().putBoolean("crashed", false).apply();
    return v;
  }
}
