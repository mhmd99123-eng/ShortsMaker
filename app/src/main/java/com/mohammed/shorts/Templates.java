package com.mohammed.shorts;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Saved looks: frame settings, channel name and layers, ready to put on any video. */
final class Templates {
  /** Belong to one video, not to a look. */
  private static final String[] PER_VIDEO = {"speed", "music", "musicName", "musicVolume", "videoVolume"};

  private static File file(Context c) {
    return new File(c.getFilesDir(), "templates.json");
  }

  static JSONArray load(Context c) {
    try {
      if (file(c).exists()) return new JSONArray(text(c));
    } catch (Exception e) {
      ErrorLog.record("Templates", e);
    }
    return new JSONArray();
  }

  private static String text(Context c) throws Exception {
    return new String(Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8);
  }

  static void add(Context c, String name, ShortStyle style, List<Layer> layers) throws Exception {
    JSONObject look = style.lookJson();
    for (String k : PER_VIDEO) look.remove(k);
    JSONArray ls = new JSONArray();
    for (Layer l : layers) {
      JSONObject o = l.toJson();
      o.remove("cues");
      ls.put(o);
    }
    store(c, load(c).put(new JSONObject().put("name", name).put("look", look).put("layers", ls)));
  }

  static void remove(Context c, int index) throws Exception {
    JSONArray a = load(c);
    a.remove(index);
    store(c, a);
  }

  private static void store(Context c, JSONArray a) throws Exception {
    File tmp = new File(c.getFilesDir(), "templates.json.tmp");
    Files.write(tmp.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
    if (!tmp.renameTo(file(c))) throw new java.io.IOException("templates.json");
  }

  /** True when a template shows this image or video, so it must not be cleaned up. */
  static boolean uses(Context c, File f) {
    try {
      return file(c).exists() && text(c).contains(f.getName());
    } catch (Exception e) {
      return true;
    }
  }
}
