package com.mohammed.shorts;

import static org.junit.Assert.*;

import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class CaptionTrackTest {
  @Test public void highlightsSourceTimeAndStopsAtEnd() {
    CaptionTrack.Cue cue = new CaptionTrack.Cue(25_100, 26_400, "هلا والله", List.of(
        new CaptionTrack.Word(25_100, 25_800, 0, 3),
        new CaptionTrack.Word(25_950, 26_200, 4, 9)));
    CaptionTrack track = new CaptionTrack(List.of(cue), Fonts.DEFAULT, .067f);
    assertNull(track.at(25_099));
    assertEquals(0, track.at(25_800 - 1).wordAt(25_800 - 1));
    assertEquals(-1, track.at(25_800).wordAt(25_800));
    assertEquals(1, track.at(25_950).wordAt(25_950));
    assertNull(track.at(26_400));
  }

  @Test public void editingCreatesANewTrackAndResortsByTime() {
    CaptionTrack.Cue first = new CaptionTrack.Cue(20, 40, "أول", Collections.emptyList());
    CaptionTrack.Cue second = new CaptionTrack.Cue(100, 120, "ثاني", Collections.emptyList());
    CaptionTrack track = new CaptionTrack(List.of(first, second), Fonts.DEFAULT, .067f);
    CaptionTrack edited = track.edit(first, new CaptionTrack.Cue(150, 170, "تعديل",
        Collections.emptyList()));
    assertSame(first, track.at(30));
    assertNull(edited.at(30));
    assertSame(second, edited.cues.get(0));
    assertEquals("تعديل", edited.at(150).text);
  }

  @Test public void clipSnapshotsStayIndependentAcrossTrimAndFilterEdits() {
    ShortStyle editor = new ShortStyle();
    Clip suggestion = new Clip(5000, 9000, .8f);
    ClipDraft first = new ClipDraft(suggestion, ClipDraft.snapshot(editor));
    ClipDraft second = new ClipDraft(new Clip(12_000, 16_000, .7f), ClipDraft.snapshot(editor));

    editor.crt = true;
    editor.crtCurve = .8f;
    editor.captions = new CaptionTrack(List.of(new CaptionTrack.Cue(6000, 7500, "نص",
        Collections.emptyList())), Fonts.DEFAULT, .081f);
    first.clip = new Clip(5700, 8200, suggestion.score);
    first.style = ClipDraft.snapshot(editor);
    editor.crtCurve = .1f;
    editor.captions = CaptionTrack.EMPTY;

    assertTrue(first.matches(suggestion));
    assertEquals(5700, first.clip.startMs);
    assertEquals(.8f, first.style.crtCurve, .001f);
    assertNotNull(first.style.captions.at(6800));
    assertFalse(second.style.crt);
    assertTrue(second.style.captions.cues.isEmpty());
  }
}
