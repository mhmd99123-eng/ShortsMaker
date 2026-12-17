package com.mohammed.shorts;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class CueTest {
  private static List<Cue.Word> speech(String text) {
    List<Cue.Word> out = new ArrayList<>();
    long t = 1000;
    for (String w : text.split(" ")) {
      out.add(new Cue.Word(w, t, t + 300, false));
      t += 400;
    }
    return out;
  }

  @Test
  public void groupsByWordCountWithoutFlicker() {
    List<Cue> cues = Cue.group(speech("واحد اثنين ثلاثة أربعة خمسة"), 2);
    assertEquals(3, cues.size());
    assertEquals("واحد اثنين", cues.get(0).text);
    assertEquals("خمسة", cues.get(2).text);
    assertEquals(cues.get(1).start, cues.get(0).end);
  }

  @Test
  public void sentencesEndAtPunctuationAndPauses() {
    List<Cue.Word> w = new ArrayList<>(speech("هل تعرف هذا؟ نعم أعرفه"));
    w.add(new Cue.Word("طيب", 9000, 9300, false));
    List<Cue> cues = Cue.group(w, 0);
    assertEquals(3, cues.size());
    assertEquals("هل تعرف هذا؟", cues.get(0).text);
    assertNull(Cue.at(cues, 6000));
    assertEquals("طيب", Cue.at(cues, 9100).text);
  }

  @Test
  public void spokenWordFollowsTheClock() {
    Cue c = Cue.group(speech("one two three"), 3).get(0);
    assertEquals(0, c.wordAt(1100));
    assertEquals(1, c.wordAt(1450));
    assertEquals(2, c.wordAt(5000));
    // Same number of words keeps the exact times; otherwise they are estimated.
    assertEquals(1400, c.withText("ONE TWO THREE").wordStart(1));
    Cue shorter = c.withText("one three");
    assertNull(shorter.starts);
    assertTrue(shorter.wordStart(1) > shorter.start && shorter.wordStart(1) < shorter.end);
  }

  @Test
  public void regroupKeepsEditedWords() {
    List<Cue> cues = new ArrayList<>(Cue.group(speech("a b c d"), 4));
    cues.set(0, cues.get(0).withText("A B C D"));
    List<Cue> one = Cue.regroup(cues, 1);
    assertEquals(4, one.size());
    assertEquals("C", one.get(2).text);
    assertEquals(1800, one.get(2).start);
  }

  @Test
  public void replacingARangeLeavesTheRest() {
    List<Cue> old = Arrays.asList(new Cue(0, 900, "x", null), new Cue(1000, 1900, "y", null), new Cue(5000, 5900, "z", null));
    List<Cue> out = Cue.replace(old, 1000, 4000, Arrays.asList(new Cue(1200, 1500, "new", null)));
    assertEquals(3, out.size());
    assertEquals("new", out.get(1).text);
    assertEquals("z", out.get(2).text);
  }

  @Test
  public void readsSrt() {
    List<Cue> c = Cue.parseSrt("\uFEFF1\r\n00:00:01,500 --> 00:00:02,000\r\n<i>مرحبا</i>\r\nبكم\r\n\r\n2\r\n00:01:00,000 --> 00:01:02,250\r\nthere\r\n\r\nbroken\r\n");
    assertEquals(2, c.size());
    assertEquals("مرحبا بكم", c.get(0).text);
    assertEquals(1500, c.get(0).start);
    assertEquals(62250, c.get(1).end);
    assertTrue(Cue.parseSrt("hello").isEmpty());
  }

  @Test
  public void nearestCueWhenNothingIsSpoken() {
    List<Cue> c = Arrays.asList(new Cue(1000, 2000, "a", null), new Cue(5000, 6000, "b", null));
    assertNull(Cue.at(c, 3000));
    assertEquals("a", Cue.near(c, 2500).text);
    assertEquals("b", Cue.near(c, 4500).text);
    assertEquals("a", Cue.near(c, 0).text);
    assertNull(Cue.near(new ArrayList<>(), 0));
  }
}
