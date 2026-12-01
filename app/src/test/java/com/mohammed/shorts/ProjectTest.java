package com.mohammed.shorts;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class ProjectTest {
  @Test
  public void queueRoundTrip() {
    List<Clip> q = Arrays.asList(new Clip(0, 30_000, -1), new Clip(61_500, 121_500, -1));
    List<Clip> back = Project.decode(Project.encode(q));
    assertEquals(2, back.size());
    assertEquals(61_500, back.get(1).startMs);
    assertEquals(121_500, back.get(1).endMs);
  }

  @Test
  public void emptyAndBrokenQueues() {
    assertTrue(Project.decode("").isEmpty());
    assertTrue(Project.decode(null).isEmpty());
    assertEquals(1, Project.decode("x:y,5:10").size());
  }
}
