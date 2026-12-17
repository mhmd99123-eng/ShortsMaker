package com.mohammed.shorts;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Clips saved by version 1.5.1 must open with everything in place. */
public class OldDraftTest {
  private static JSONObject style() throws Exception {
    JSONArray words = new JSONArray().put(new JSONArray().put(1000).put(1400).put(0).put(5)).put(new JSONArray().put(1500).put(1900).put(6).put(9));
    JSONArray cues = new JSONArray().put(new JSONArray().put(1000).put(2000).put("مرحبا بكم").put(words));
    return new JSONObject().put("blur", .9).put("zoom", 1.25).put("markOn", false).put("crt", true).put("crtCurve", .7).put("crtLines", .2)
        .put("captions", new JSONObject().put("font", "sys:serif").put("size", .08).put("cues", cues))
        .put("layers", new JSONArray().put(new JSONObject().put("id", "a").put("type", Layer.TEXT).put("text", "عنوان").put("x", .3)));
  }

  @Test
  public void oldClipKeepsItsLookAndWords() throws Exception {
    JSONArray saved = new JSONArray().put(new JSONObject().put("id", "one").put("originalStart", 0).put("originalEnd", 30_000)
        .put("start", 500).put("end", 20_000).put("score", -1).put("style", style()));
    ClipDraft d = ClipDraft.fromJson(saved, 60_000).get(0);
    assertEquals("one", d.id);
    assertEquals(500, d.clip.startMs);
    assertTrue(d.style.crt);
    assertFalse(d.style.markOn);
    assertEquals(1.25f, d.style.zoom, 0);
    assertEquals(1f, d.style.speed, 0);
    assertEquals(2, d.style.layers.size());
    assertEquals("عنوان", d.style.layers.get(0).text);
    Layer words = d.style.layers.get(1);
    assertEquals(Layer.CAPTIONS, words.type);
    assertEquals("sys:serif", words.font);
    assertEquals(.08f, words.scale, 1e-6);
    assertEquals("مرحبا بكم", words.cues.get(0).text);
    assertEquals(1500, words.cues.get(0).wordStart(1));
  }

  @Test
  public void savingAgainChangesNothing() throws Exception {
    ShortStyle once = ShortStyle.fromJson(style());
    once.speed = 1.5f;
    once.music = "/files/music/x";
    ShortStyle twice = ShortStyle.fromJson(new JSONObject(once.toJson().toString()));
    assertEquals(once.toJson().toString(), twice.toJson().toString());
    assertEquals(1.5f, twice.speed, 0);
    assertEquals(2, twice.layers.size());
    assertNotSame(once.layers.get(0), once.copy().layers.get(0));
  }

  @Test
  public void clipWithoutWordsGetsNoEmptyLayer() throws Exception {
    assertEquals(0, ShortStyle.fromJson(new JSONObject().put("captions", new JSONObject().put("font", Fonts.DEFAULT).put("size", .067).put("cues", new JSONArray()))).layers.size());
  }
}
