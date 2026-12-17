package com.mohammed.shorts;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/** The last editing session, saved continuously so nothing is lost if the app closes. */
final class Project {
  String uri, name;
  /** The clip that was being edited. */
  String draft = "";
  long durationMs, startMs, endMs, positionMs, updatedAt;
  List<Clip> queue = new ArrayList<>();

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("project", 0);
  }

  static Project last(Context c) {
    SharedPreferences p = prefs(c);
    String u = p.getString("uri", null);
    if (u == null) return null;
    Project r = new Project();
    r.uri = u;
    r.name = p.getString("name", "Video");
    r.durationMs = p.getLong("duration", 0);
    r.startMs = p.getLong("start", 0);
    r.endMs = p.getLong("end", 0);
    r.positionMs = p.getLong("position", 0);
    r.updatedAt = p.getLong("updated", 0);
    r.draft = p.getString("draft", "");
    r.queue = decode(p.getString("queue", ""));
    return r;
  }

  /** The saved session for this exact video, or null. */
  static Project forVideo(Context c, Uri uri, long durationMs) {
    Project p = last(c);
    if (p == null || !p.uri.equals(uri.toString())) return null;
    if (p.durationMs > 0 && Math.abs(p.durationMs - durationMs) > 1500) return null;
    if (p.endMs <= p.startMs || p.endMs > durationMs + 500) return null;
    return p;
  }

  static void save(Context c, Uri uri, String name, long duration, long start, long end, long position, List<Clip> queue, String draft) {
    prefs(c)
        .edit()
        .putString("uri", uri.toString())
        .putString("name", name)
        .putLong("duration", duration)
        .putLong("start", start)
        .putLong("end", end)
        .putLong("position", position)
        .putLong("updated", System.currentTimeMillis())
        .putString("queue", encode(queue))
        .putString("draft", draft)
        .apply();
  }

  static void clear(Context c) {
    prefs(c).edit().clear().apply();
  }

  static String encode(List<Clip> q) {
    StringBuilder sb = new StringBuilder();
    for (Clip c : q) {
      if (sb.length() > 0) sb.append(',');
      sb.append(c.startMs).append(':').append(c.endMs);
    }
    return sb.toString();
  }

  static List<Clip> decode(String s) {
    List<Clip> out = new ArrayList<>();
    if (s == null || s.isEmpty()) return out;
    for (String part : s.split(",")) {
      String[] se = part.split(":");
      try {
        out.add(new Clip(Long.parseLong(se[0]), Long.parseLong(se[1]), -1));
      } catch (Exception ignored) {
      }
    }
    return out;
  }
}
