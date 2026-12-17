package com.mohammed.shorts;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import androidx.media3.common.util.GlUtil;
import java.util.List;

/**
 * Keeps the layers in three GL textures so the GPU upload per frame stays small:
 *
 * <ul>
 *   <li>layers below the first moving layer — redrawn only when something is edited,
 *   <li>the moving part (waves, looping video and anything between them) — redrawn every frame,
 *       but only inside its bounding box,
 *   <li>layers above the last moving layer — redrawn only when edited.
 * </ul>
 *
 * Stacking order is kept exactly.
 */
final class LayerTextures {
  final LayerRenderer renderer = new LayerRenderer();
  int below = -1, moving = -1, above = -1;
  boolean belowOn, movingOn, aboveOn;
  private int w, h, version = -1, shown;
  private Bitmap full, dynBmp;
  private Canvas fullCanvas, dynCanvas;
  private Rect lastRegion;

  /** {@code clipMs}: time in the finished Short, which layers with their own timing follow. */
  void update(List<Layer> all, int version, int W, int H, long media, long clipMs, AudioData audio)
      throws GlUtil.GlException {
    if (full == null || W != w || H != h) init(W, H);
    List<Layer> layers = new java.util.ArrayList<>();
    int set = 1;
    for (Layer l : all) {
      boolean on = l.visibleAt(clipMs);
      if (on) layers.add(l);
      set = set * 31 + (on ? 1 : 0);
    }
    int first = -1, last = -1;
    for (int i = 0; i < layers.size(); i++)
      if (layers.get(i).animated()) {
        if (first < 0) first = i;
        last = i;
      }
    List<Layer> bl = first < 0 ? layers : layers.subList(0, first);
    List<Layer> ml = first < 0 ? layers.subList(0, 0) : layers.subList(first, last + 1);
    List<Layer> al = first < 0 ? layers.subList(0, 0) : layers.subList(last + 1, layers.size());

    if (version != this.version || set != shown) {
      this.version = version;
      shown = set;
      belowOn = drawStatic(bl, below, media, clipMs, audio, belowOn);
      aboveOn = drawStatic(al, above, media, clipMs, audio, aboveOn);
    }

    if (!ml.isEmpty()) {
      renderer.now = media;
      Rect cur = bounds(ml);
      Rect region = new Rect(cur);
      if (lastRegion != null && !lastRegion.equals(cur)) region.union(lastRegion);
      region.intersect(0, 0, w, h);
      if (region.width() > 0 && region.height() > 0) {
        if (dynBmp == null || dynBmp.getWidth() != region.width() || dynBmp.getHeight() != region.height()) {
          if (dynBmp != null) dynBmp.recycle();
          dynBmp = Bitmap.createBitmap(region.width(), region.height(), Bitmap.Config.ARGB_8888);
          dynCanvas = new Canvas(dynBmp);
        }
        dynBmp.eraseColor(0);
        int save = dynCanvas.save();
        dynCanvas.translate(-region.left, -region.top);
        renderer.draw(dynCanvas, w, h, ml, media, clipMs, audio);
        dynCanvas.restoreToCount(save);
        upload(moving, region.left, region.top, dynBmp);
      }
      lastRegion = cur;
      movingOn = true;
    } else if (movingOn) {
      if (lastRegion != null) clear(moving, lastRegion);
      lastRegion = null;
      movingOn = false;
    }
  }

  private boolean drawStatic(List<Layer> group, int tex, long media, long clipMs, AudioData audio, boolean wasOn)
      throws GlUtil.GlException {
    if (group.isEmpty()) {
      if (wasOn) {
        full.eraseColor(0);
        upload(tex, 0, 0, full);
      }
      return false;
    }
    full.eraseColor(0);
    renderer.draw(fullCanvas, w, h, group, media, clipMs, audio);
    upload(tex, 0, 0, full);
    return true;
  }

  /** Rotation-aware box around the moving layers, with room for shadows and outlines. */
  private Rect bounds(List<Layer> group) {
    float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
    float pad = Math.max(8, w * .05f);
    for (Layer x : group) {
      float[] s = renderer.size(x, w);
      double a = Math.toRadians(x.rotation);
      float c = (float) Math.abs(Math.cos(a)), sn = (float) Math.abs(Math.sin(a));
      float ex = s[0] / 2 * c + s[1] / 2 * sn + pad, ey = s[0] / 2 * sn + s[1] / 2 * c + pad;
      float cx = x.x * w, cy = x.y * h;
      l = Math.min(l, cx - ex);
      t = Math.min(t, cy - ey);
      r = Math.max(r, cx + ex);
      b = Math.max(b, cy + ey);
    }
    Rect out = new Rect((int) Math.floor(l), (int) Math.floor(t), (int) Math.ceil(r), (int) Math.ceil(b));
    out.intersect(0, 0, w, h);
    return out;
  }

  private void clear(int tex, Rect r) throws GlUtil.GlException {
    if (r.width() <= 0 || r.height() <= 0) return;
    Bitmap empty = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888);
    upload(tex, r.left, r.top, empty);
    empty.recycle();
  }

  private static void upload(int tex, int x, int y, Bitmap b) throws GlUtil.GlException {
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
    GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, x, y, b);
    GlUtil.checkGlError();
  }

  private void init(int W, int H) throws GlUtil.GlException {
    release();
    w = W;
    h = H;
    full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    fullCanvas = new Canvas(full);
    // Start fully transparent (uploading the empty bitmap defines the contents).
    below = GlUtil.createTexture(full);
    moving = GlUtil.createTexture(full);
    above = GlUtil.createTexture(full);
    version = -1;
    lastRegion = null;
    belowOn = movingOn = aboveOn = false;
  }

  void release() throws GlUtil.GlException {
    if (below != -1) GlUtil.deleteTexture(below);
    if (moving != -1) GlUtil.deleteTexture(moving);
    if (above != -1) GlUtil.deleteTexture(above);
    below = moving = above = -1;
    if (full != null) full.recycle();
    if (dynBmp != null) dynBmp.recycle();
    full = dynBmp = null;
    renderer.release();
  }
}
