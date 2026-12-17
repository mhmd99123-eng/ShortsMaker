package com.mohammed.shorts;

import android.content.Context;
import android.graphics.*;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.ArrayList;
import java.util.List;

/**
 * Thumbnail strip with a draggable selection. It zooms around the selection so the handles are
 * always big; drag a handle to trim or drag inside to move the part. Tap anywhere to seek, or drag
 * the playhead or ruler to scrub. Time always flows left to right, also in the Arabic layout.
 */
final class TimelineView extends View {
  interface Listener {
    void selectionChanged(long startMs, long endMs, boolean finished);

    void seek(long ms, boolean finished);

    void handleTouched(int handle, boolean released);

    void viewChanged(long startMs, long endMs);
  }

  static final long MIN_MS = 1000, MAX_MS = 180_000;
  private static final int STRIP_TOP_DP = 24, STRIP_BOTTOM_DP = 78;

  enum DragTarget { NONE, START, END, SELECTION, PLAYHEAD }

  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF tmp = new RectF();
  private final Path clip = new Path();
  private final ScaleGestureDetector scale;
  private final float d;
  private final int touchSlop;

  private Listener listener;
  private long duration = 1, start = 0, end = 1, playhead = 0;
  private long viewStart = 0, viewEnd = 1;
  private Bitmap[] thumbs = new Bitmap[0];
  private Bitmap[] detail = new Bitmap[0];
  private long detailStart, detailEnd;
  private float[] heat;
  private List<Clip> suggestions = new ArrayList<>(), queued = new ArrayList<>();
  private int activeHandle = 0; // 0 start, 1 end
  private DragTarget dragTarget = DragTarget.NONE;
  private boolean selectionDragged, scrubbing;
  private float downX, scrubOffset;
  private long downStart, downEnd;
  private boolean scaling;

  TimelineView(Context c) {
    super(c);
    d = c.getResources().getDisplayMetrics().density;
    touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
    setLayoutDirection(LAYOUT_DIRECTION_LTR);
    frame.setStyle(Paint.Style.STROKE);
    frame.setStrokeWidth(3 * d);
    scale =
        new ScaleGestureDetector(
            c,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
              public boolean onScaleBegin(ScaleGestureDetector g) {
                scaling = true;
                return true;
              }

              public boolean onScale(ScaleGestureDetector g) {
                long span = viewEnd - viewStart;
                long next = (long) (span / g.getScaleFactor());
                next = Math.max(Math.min(duration, 3000), Math.min(duration, next));
                long focus = timeAt(g.getFocusX());
                float f = (g.getFocusX() - pad()) / Math.max(1f, getWidth() - 2 * pad());
                setView(focus - (long) (next * f), next);
                return true;
              }
            });
  }

  void setListener(Listener l) {
    listener = l;
  }

  void setDuration(long ms) {
    duration = Math.max(1, ms);
    viewStart = 0;
    viewEnd = duration;
    invalidate();
  }

  long duration() {
    return duration;
  }

  void setThumbs(Bitmap[] b) {
    thumbs = b;
    invalidate();
  }

  Bitmap[] thumbs() {
    return thumbs;
  }

  /** Sharper thumbnails for the zoomed-in range. */
  void setDetailThumbs(long s, long e, Bitmap[] b) {
    detailStart = s;
    detailEnd = e;
    detail = b;
    invalidate();
  }

  void setHeat(float[] h) {
    heat = h;
    invalidate();
  }

  float[] heat() {
    return heat;
  }

  void setSuggestions(List<Clip> s) {
    suggestions = new ArrayList<>(s);
    invalidate();
  }

  void setQueued(List<Clip> q) {
    queued = new ArrayList<>(q);
    invalidate();
  }

  void setSelection(long s, long e) {
    start = Math.max(0, s);
    end = Math.min(duration, Math.max(start + 1, e));
    ensureVisible();
    invalidate();
  }

  void setPlayhead(long ms) {
    if (scrubbing || playhead == ms) return;
    playhead = ms;
    invalidate();
  }

  long playhead() {
    return playhead;
  }

  boolean isScrubbing() {
    return scrubbing;
  }

  private void scrubTo(long ms, boolean finished) {
    scrubbing = !finished;
    playhead = ms;
    if (listener != null) listener.seek(ms, finished);
    invalidate();
  }

  void setActiveHandle(int h) {
    activeHandle = h;
    invalidate();
  }

  int activeHandle() {
    return activeHandle;
  }

  long start() {
    return start;
  }

  long end() {
    return end;
  }

  long viewStart() {
    return viewStart;
  }

  long viewEnd() {
    return viewEnd;
  }

  /** Horizontal position of a handle in this view's pixels. */
  float handleX(int h) {
    return x(h == 1 ? end : start);
  }

  /** Zoom so the selection fills ~60% of the strip. */
  void focusSelection() {
    long len = end - start;
    long span = Math.min(duration, Math.max(len * 5 / 3, 6000));
    setView(start - (span - len) / 2, span);
  }

  void centerOn(long ms) {
    long span = viewEnd - viewStart;
    setView(ms - span / 2, span);
  }

  private void ensureVisible() {
    long span = viewEnd - viewStart;
    if (end - start > span * 9 / 10 || start < viewStart || end > viewEnd) focusSelection();
  }

  private void setView(long s, long span) {
    span = Math.max(1, Math.min(duration, span));
    s = Math.max(0, Math.min(duration - span, s));
    boolean changed = s != viewStart || s + span != viewEnd;
    viewStart = s;
    viewEnd = s + span;
    invalidate();
    if (changed && listener != null) listener.viewChanged(viewStart, viewEnd);
  }

  private float pad() {
    return 22 * d;
  }

  private float x(long ms) {
    return pad() + (ms - viewStart) / (float) (viewEnd - viewStart) * (getWidth() - 2 * pad());
  }

  private long timeAt(float px) {
    float f = (px - pad()) / Math.max(1f, getWidth() - 2 * pad());
    return Math.max(0, Math.min(duration, viewStart + (long) (f * (viewEnd - viewStart))));
  }

  private long scrubTimeAt(float px) {
    return timeAt(Math.max(pad(), Math.min(getWidth() - pad(), px + scrubOffset)));
  }

  @Override
  protected void onMeasure(int w, int h) {
    setMeasuredDimension(MeasureSpec.getSize(w), (int) (102 * d));
  }

  private void drawThumbs(Canvas c, Bitmap[] set, long from, long to, float top, float bottom, float left, float right) {
    if (set.length == 0) return;
    float seg = (to - from) / (float) set.length;
    for (int i = 0; i < set.length; i++) {
      Bitmap b = set[i];
      if (b == null || b.isRecycled()) continue;
      float x0 = x((long) (from + i * seg)), x1 = x((long) (from + (i + 1) * seg));
      if (x1 < left || x0 > right) continue;
      float cellW = x1 - x0, cellH = bottom - top;
      float bs = Math.max(cellW / b.getWidth(), cellH / b.getHeight());
      float bw = b.getWidth() * bs, bh = b.getHeight() * bs;
      c.save();
      c.clipRect(x0, top, x1 + 1, bottom);
      tmp.set(x0 + (cellW - bw) / 2, top + (cellH - bh) / 2, x0 + (cellW + bw) / 2, top + (cellH + bh) / 2);
      c.drawBitmap(b, null, tmp, paint);
      c.restore();
    }
  }

  @Override
  protected void onDraw(Canvas c) {
    float w = getWidth();
    float top = STRIP_TOP_DP * d, bottom = STRIP_BOTTOM_DP * d, r = 12 * d;
    float left = pad(), right = w - pad();

    paint.setShader(null);
    paint.setAlpha(255);
    paint.setColor(Ui.CARD);
    tmp.set(left, top, right, bottom);
    c.drawRoundRect(tmp, r, r, paint);
    c.save();
    clip.reset();
    clip.addRoundRect(tmp, r, r, Path.Direction.CW);
    c.clipPath(clip);
    drawThumbs(c, thumbs, 0, duration, top, bottom, left, right);
    if (detail.length > 0 && detailEnd > detailStart) {
      c.save();
      c.clipRect(x(detailStart), top, x(detailEnd), bottom);
      drawThumbs(c, detail, detailStart, detailEnd, top, bottom, left, right);
      c.restore();
    }
    paint.setColor(0xb0000000);
    float sx = x(start), ex = x(end);
    c.drawRect(left, top, sx, bottom, paint);
    c.drawRect(ex, top, right, bottom, paint);
    c.restore();

    frame.setShader(new LinearGradient(sx, 0, Math.max(ex, sx + 1), 0, Ui.ACCENT, Ui.ACCENT2, Shader.TileMode.CLAMP));
    tmp.set(sx, top + 1.5f * d, ex, bottom - 1.5f * d);
    c.drawRoundRect(tmp, 6 * d, 6 * d, frame);
    drawHandle(c, sx, top, bottom, true, activeHandle == 0);
    drawHandle(c, ex, top, bottom, false, activeHandle == 1);

    // Interest curve under the strip.
    float hy0 = bottom + 7 * d, hy1 = hy0 + 7 * d;
    if (heat != null && heat.length > 0) {
      for (float px = left; px < right; px += 2 * d) {
        long t = timeAt(px);
        int i = (int) Math.min(heat.length - 1, t / Highlights.BIN_MS);
        float v = heat[i];
        paint.setColor(blend(Ui.ACCENT, Ui.ACCENT2, v));
        paint.setAlpha((int) (40 + 215 * v));
        float hh = (hy1 - hy0) * (.25f + .75f * v);
        c.drawRect(px, hy1 - hh, px + 1.4f * d, hy1, paint);
      }
      paint.setAlpha(255);
    }
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(1.4f * d);
    paint.setColor(0xccffffff);
    for (Clip s : suggestions) {
      float a = x(s.startMs), b = x(s.endMs);
      if (b < left || a > right) continue;
      tmp.set(Math.max(left, a), hy0 - 2 * d, Math.min(right, b), hy1 + 2 * d);
      c.drawRoundRect(tmp, 4 * d, 4 * d, paint);
    }
    paint.setStyle(Paint.Style.FILL);
    float qy = hy1 + 4 * d;
    paint.setColor(Ui.ACCENT2);
    for (Clip q : queued) {
      float a = Math.max(left, x(q.startMs)), b = Math.min(right, x(q.endMs));
      if (b <= a) continue;
      tmp.set(a, qy, b, qy + 3 * d);
      c.drawRoundRect(tmp, 1.5f * d, 1.5f * d, paint);
    }

    float px = x(playhead);
    if (px >= left - 1 && px <= right + 1) {
      paint.setColor(0xffffffff);
      c.drawRect(px - d, top - 7 * d, px + d, bottom + 4 * d, paint);
      tmp.set(px - 8 * d, 3 * d, px + 8 * d, top - 4 * d);
      c.drawRoundRect(tmp, 5 * d, 5 * d, paint);
    }
  }

  private void drawHandle(Canvas c, float x, float top, float bottom, boolean isStart, boolean active) {
    float hw = 15 * d;
    float x0 = isStart ? x - hw : x, x1 = isStart ? x : x + hw;
    paint.setShader(null);
    paint.setColor(active ? Ui.ACCENT2 : 0xffffffff);
    tmp.set(x0, top, x1, bottom);
    c.drawRoundRect(tmp, 6 * d, 6 * d, paint);
    paint.setColor(0xff1a1726);
    float cx = (x0 + x1) / 2, cy = (top + bottom) / 2;
    c.drawRoundRect(cx - 1.2f * d, cy - 10 * d, cx + 1.2f * d, cy + 10 * d, d, d, paint);
  }

  static int blend(int a, int b, float t) {
    t = Math.max(0, Math.min(1, t));
    int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
    int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
    return 0xff000000
        | ((int) (ar + (br - ar) * t) << 16)
        | ((int) (ag + (bg - ag) * t) << 8)
        | (int) (ab + (bb - ab) * t);
  }

  static DragTarget targetAt(float x, float y, float startX, float endX, float playheadX,
      float left, float right, float density) {
    if (y < STRIP_TOP_DP * density || y > STRIP_BOTTOM_DP * density) return DragTarget.PLAYHEAD;
    boolean playheadVisible = playheadX >= left && playheadX <= right;
    float distanceToPlayhead = Math.abs(x - playheadX);
    if (playheadVisible && distanceToPlayhead <= 4 * density) return DragTarget.PLAYHEAD;
    // The trim handles extend outward, leaving the playhead available on the selection boundary.
    float trimHit = 24 * density;
    if (x < startX && x >= startX - trimHit) return DragTarget.START;
    if (x > endX && x <= endX + trimHit) return DragTarget.END;
    if (playheadVisible && distanceToPlayhead <= 18 * density) {
      return DragTarget.PLAYHEAD;
    }
    return x >= startX && x <= endX ? DragTarget.SELECTION : DragTarget.PLAYHEAD;
  }

  @Override
  public boolean onTouchEvent(MotionEvent e) {
    scale.onTouchEvent(e);
    if (e.getPointerCount() > 1 || scaling) {
      if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
        scaling = false;
        getParent().requestDisallowInterceptTouchEvent(false);
      }
      if (scrubbing) scrubTo(playhead, true);
      dragTarget = DragTarget.NONE;
      return true;
    }
    float ex = e.getX();
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        getParent().requestDisallowInterceptTouchEvent(true);
        downX = ex;
        downStart = start;
        downEnd = end;
        selectionDragged = false;
        float ph = x(playhead), left = pad(), right = getWidth() - pad();
        dragTarget = targetAt(ex, e.getY(), x(start), x(end), ph, left, right, d);
        if (dragTarget == DragTarget.START || dragTarget == DragTarget.END) {
          activeHandle = dragTarget == DragTarget.START ? 0 : 1;
          if (listener != null) listener.handleTouched(activeHandle, false);
          performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        if (dragTarget == DragTarget.PLAYHEAD) {
          scrubOffset = ph >= left && ph <= right && Math.abs(ph - ex) <= 18 * d ? ph - ex : 0;
          scrubTo(scrubTimeAt(ex), false);
        }
        invalidate();
        return true;
      case MotionEvent.ACTION_MOVE:
        long dt = (long) ((ex - downX) / Math.max(1f, getWidth() - 2 * pad()) * (viewEnd - viewStart));
        if (dragTarget == DragTarget.START) {
          start = Math.max(0, Math.min(downStart + dt, end - MIN_MS));
          start = Math.max(start, end - MAX_MS);
          notifySel(false);
          if (listener != null) {
            listener.seek(start, false);
            listener.handleTouched(0, false);
          }
        } else if (dragTarget == DragTarget.END) {
          end = Math.min(duration, Math.max(downEnd + dt, start + MIN_MS));
          end = Math.min(end, start + MAX_MS);
          notifySel(false);
          if (listener != null) {
            listener.seek(end, false);
            listener.handleTouched(1, false);
          }
        } else if (dragTarget == DragTarget.SELECTION) {
          if (!selectionDragged && Math.abs(ex - downX) < touchSlop) return true;
          selectionDragged = true;
          long len = downEnd - downStart;
          start = Math.max(0, Math.min(duration - len, downStart + dt));
          end = start + len;
          notifySel(false);
          if (listener != null) listener.seek(start, false);
        } else if (dragTarget == DragTarget.PLAYHEAD) {
          scrubTo(scrubTimeAt(ex), false);
        }
        if (dragTarget != DragTarget.PLAYHEAD && dragTarget != DragTarget.NONE && viewEnd - viewStart < duration) {
          long span = viewEnd - viewStart;
          if (ex < pad() * 1.4f) setView(viewStart - span / 50, span);
          else if (ex > getWidth() - pad() * 1.4f) setView(viewStart + span / 50, span);
        }
        invalidate();
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        boolean cancelled = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
        if (dragTarget == DragTarget.PLAYHEAD) {
          scrubTo(cancelled ? playhead : scrubTimeAt(ex), true);
        } else if (dragTarget == DragTarget.SELECTION && !selectionDragged) {
          if (!cancelled) scrubTo(timeAt(ex), true);
        } else if (dragTarget != DragTarget.NONE) {
          notifySel(true);
          if (listener != null) {
            listener.seek(dragTarget == DragTarget.END ? end : start, true);
            if (dragTarget != DragTarget.SELECTION) listener.handleTouched(activeHandle, true);
          }
        }
        getParent().requestDisallowInterceptTouchEvent(false);
        dragTarget = DragTarget.NONE;
        return true;
    }
    return super.onTouchEvent(e);
  }

  private void notifySel(boolean finished) {
    if (listener != null) listener.selectionChanged(start, end, finished);
  }

  /** Thin bar for the whole video: where you are, what is selected, where it gets interesting. */
  static final class Overview extends View {
    private final TimelineView t;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final float d;

    Overview(Context c, TimelineView timeline) {
      super(c);
      t = timeline;
      d = c.getResources().getDisplayMetrics().density;
      setLayoutDirection(LAYOUT_DIRECTION_LTR);
    }

    @Override
    protected void onMeasure(int w, int h) {
      setMeasuredDimension(MeasureSpec.getSize(w), (int) (30 * d));
    }

    private float x(long ms) {
      float pad = 22 * d;
      return pad + ms / (float) t.duration * (getWidth() - 2 * pad);
    }

    @Override
    protected void onDraw(Canvas c) {
      float pad = 22 * d, top = 6 * d, bottom = 24 * d, rad = 7 * d;
      r.set(pad, top, getWidth() - pad, bottom);
      p.setShader(null);
      p.setAlpha(255);
      p.setColor(Ui.CARD);
      c.drawRoundRect(r, rad, rad, p);
      c.save();
      clip.reset();
      clip.addRoundRect(r, rad, rad, Path.Direction.CW);
      c.clipPath(clip);
      Bitmap[] th = t.thumbs;
      if (th.length > 0) {
        float seg = (r.right - r.left) / th.length;
        p.setAlpha(110);
        for (int i = 0; i < th.length; i++) {
          Bitmap b = th[i];
          if (b == null || b.isRecycled()) continue;
          RectF cell = new RectF(r.left + i * seg, top, r.left + (i + 1) * seg + 1, bottom);
          float s = Math.max(cell.width() / b.getWidth(), cell.height() / b.getHeight());
          float bw = b.getWidth() * s, bh = b.getHeight() * s;
          c.save();
          c.clipRect(cell);
          c.drawBitmap(b, null, new RectF(cell.centerX() - bw / 2, cell.centerY() - bh / 2, cell.centerX() + bw / 2, cell.centerY() + bh / 2), p);
          c.restore();
        }
        p.setAlpha(255);
      }
      float[] heat = t.heat;
      if (heat != null && heat.length > 0) {
        for (float px = r.left; px < r.right; px += 2 * d) {
          long ms = (long) ((px - r.left) / (r.right - r.left) * t.duration);
          float v = heat[(int) Math.min(heat.length - 1, ms / Highlights.BIN_MS)];
          p.setColor(blend(Ui.ACCENT, Ui.ACCENT2, v));
          p.setAlpha((int) (30 + 200 * v));
          c.drawRect(px, bottom - 4 * d * (.3f + .7f * v), px + 1.4f * d, bottom, p);
        }
        p.setAlpha(255);
      }
      p.setColor(Ui.ACCENT2);
      p.setAlpha(150);
      c.drawRect(x(t.start), top, Math.max(x(t.end), x(t.start) + 2 * d), bottom, p);
      p.setAlpha(255);
      c.restore();
      // visible window of the big timeline
      if (t.viewEnd - t.viewStart < t.duration) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f * d);
        p.setColor(0xffffffff);
        c.drawRoundRect(x(t.viewStart), top - 3 * d, Math.max(x(t.viewEnd), x(t.viewStart) + 4 * d), bottom + 3 * d, 4 * d, 4 * d, p);
        p.setStyle(Paint.Style.FILL);
      }
      p.setColor(0xffffffff);
      float ph = x(t.playhead);
      c.drawRect(ph - d, top - 3 * d, ph + d, bottom + 3 * d, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      float pad = 22 * d;
      float f = (e.getX() - pad) / Math.max(1f, getWidth() - 2 * pad);
      long ms = (long) (Math.max(0, Math.min(1, f)) * t.duration);
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          getParent().requestDisallowInterceptTouchEvent(true);
          // A tap and a drag both seek immediately.
        case MotionEvent.ACTION_MOVE:
          t.centerOn(ms);
          t.scrubTo(ms, false);
          invalidate();
          return true;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) ms = t.playhead;
          t.centerOn(ms);
          t.scrubTo(ms, true);
          invalidate();
          getParent().requestDisallowInterceptTouchEvent(false);
          return true;
      }
      return true;
    }
  }
}
