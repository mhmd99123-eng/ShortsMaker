package com.mohammed.shorts;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** An editable short with independent trim, look, overlays and caption settings. */
final class ClipDraft {
  final String id;
  final long originalStart, originalEnd;
  Clip clip;
  ShortStyle style;

  ClipDraft(Clip clip, ShortStyle style) {
    this(UUID.randomUUID().toString(), clip.startMs, clip.endMs, clip, style);
  }

  private ClipDraft(String id, long originalStart, long originalEnd, Clip clip, ShortStyle style) {
    this.id = id;
    this.originalStart = originalStart;
    this.originalEnd = originalEnd;
    this.clip = clip;
    this.style = style;
  }

  boolean matches(Clip other) {
    return Math.abs(originalStart - other.startMs) < 300 && Math.abs(originalEnd - other.endMs) < 300;
  }

  static ShortStyle snapshot(ShortStyle style) {
    ShortStyle result = style.copy();
    result.audio = null;
    result.clock = null;
    return result;
  }

  static List<ClipDraft> load(Context c, Uri uri, long duration) {
    ArrayList<ClipDraft> drafts = new ArrayList<>();
    String saved = c.getSharedPreferences("drafts", Context.MODE_PRIVATE).getString(uri.toString(), "");
    if (saved.isEmpty()) return drafts;
    try {
      JSONObject project = new JSONObject(saved);
      if (project.optLong("duration") != duration) return drafts;
      drafts.addAll(fromJson(project.getJSONArray("clips"), duration));
    } catch (Exception e) {
      ErrorLog.record("Load clips", e);
    }
    return drafts;
  }

  static List<ClipDraft> fromJson(JSONArray entries, long duration) throws Exception {
    ArrayList<ClipDraft> drafts = new ArrayList<>();
    for (int i = 0; i < entries.length(); i++) {
      JSONObject o = entries.getJSONObject(i);
      long start = o.getLong("start"), end = o.getLong("end");
      if (start < 0 || end <= start || end > duration) continue;
      Clip clip = new Clip(start, end, (float) o.optDouble("score", -1));
      drafts.add(new ClipDraft(o.getString("id"), o.getLong("originalStart"),
            o.getLong("originalEnd"), clip, ShortStyle.fromJson(o.getJSONObject("style"))));
    }
    return drafts;
  }

  static JSONArray toJson(List<ClipDraft> drafts) throws Exception {
    JSONArray entries = new JSONArray();
    for (ClipDraft draft : drafts) {
      entries.put(new JSONObject().put("id", draft.id)
          .put("originalStart", draft.originalStart).put("originalEnd", draft.originalEnd)
          .put("start", draft.clip.startMs).put("end", draft.clip.endMs).put("score", draft.clip.score)
          .put("style", draft.style.toJson()));
    }
    return entries;
  }

  /** True when a clip of any video still shows or plays this file. */
  static boolean uses(Context c, File f) {
    for (Object saved : c.getSharedPreferences("drafts", Context.MODE_PRIVATE).getAll().values())
      if (String.valueOf(saved).contains(f.getName())) return true;
    return false;
  }

  static void save(Context c, Uri uri, long duration, List<ClipDraft> drafts) {
    try {
      c.getSharedPreferences("drafts", Context.MODE_PRIVATE).edit().putString(uri.toString(),
          new JSONObject().put("duration", duration).put("clips", toJson(drafts)).toString()).apply();
    } catch (Exception e) {
      ErrorLog.record("Save clips", e);
    }
  }
}
