package com.mohammed.shorts;

import static org.junit.Assert.*;

import org.junit.Test;

public class SpeechTest {
  private static float[] tone(double hz, int rate, int count) {
    float[] out = new float[count];
    for (int i = 0; i < count; i++) out[i] = (float) Math.sin(2 * Math.PI * hz * i / rate);
    return out;
  }

  @Test
  public void resamplingKeepsSpeechAndTiming() {
    for (int rate : new int[] {44100, 48000, 22050}) {
      float[] out = Speech.resample(tone(440, rate, rate), rate), want = tone(440, 16000, 16000);
      assertTrue(Math.abs(out.length - 16000) <= 1);
      for (int i = 500; i < 15500; i++) assertEquals(want[i], out[i], .02f);
    }
  }

  @Test
  public void resamplingRemovesWhatWouldAlias() {
    float[] out = Speech.resample(tone(12000, 48000, 48000), 48000);
    for (int i = 500; i < 15500; i++) assertEquals(0, out[i], .01f);
  }

  @Test
  public void soundsAreNotWords() {
    assertTrue(Speech.isNoise("[موسيقى]"));
    assertTrue(Speech.isNoise("♪"));
    assertTrue(Speech.isNoise("..."));
    assertFalse(Speech.isNoise("مرحبا،"));
    assertFalse(Speech.isNoise("100"));
  }
}
