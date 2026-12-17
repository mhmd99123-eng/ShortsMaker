package com.mohammed.shorts;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TimelineViewTest {
  @Test public void playheadCanBeGrabbedInsideSelection() {
    assertEquals(TimelineView.DragTarget.PLAYHEAD, target(131, 50, 130));
    assertEquals(TimelineView.DragTarget.SELECTION, target(95, 50, 130));
  }

  @Test public void playheadAndTrimHandlesHaveSeparateTargetsAtBothEdges() {
    assertEquals(TimelineView.DragTarget.PLAYHEAD, target(60, 50, 60));
    assertEquals(TimelineView.DragTarget.START, target(53, 50, 60));
    assertEquals(TimelineView.DragTarget.PLAYHEAD, target(200, 50, 200));
    assertEquals(TimelineView.DragTarget.END, target(207, 50, 200));
    assertEquals(TimelineView.DragTarget.PLAYHEAD, target(53, 50, 53));
  }

  @Test public void rulerAlwaysSeeksEvenAboveATrimHandle() {
    assertEquals(TimelineView.DragTarget.PLAYHEAD, target(53, 15, 60));
    assertEquals(TimelineView.DragTarget.PLAYHEAD, target(207, 15, 200));
  }

  @Test public void offscreenPlayheadDoesNotStealSelectionDrag() {
    assertEquals(TimelineView.DragTarget.SELECTION,
        TimelineView.targetAt(25, 50, 10, 200, 15, 22, 300, 1));
  }

  private static TimelineView.DragTarget target(float x, float y, float playheadX) {
    return TimelineView.targetAt(x, y, 60, 200, playheadX, 22, 300, 1);
  }
}
