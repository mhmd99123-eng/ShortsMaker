package com.mohammed.shorts;

import android.content.Context;
import androidx.media3.common.GlObjectsProvider;
import androidx.media3.common.GlTextureInfo;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;
import androidx.media3.effect.PassthroughShaderProgram;

/** Keeps the first source frame in each 30 fps interval while preserving source timestamps. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
final class FrameRateLimit implements GlEffect {
  @Override
  public GlShaderProgram toGlShaderProgram(Context context, boolean useHdr) {
    return new PassthroughShaderProgram() {
      private long firstTimeUs;
      private long lastInterval = -1;

      @Override
      public void queueInputFrame(
          GlObjectsProvider provider, GlTextureInfo texture, long presentationTimeUs) {
        if (lastInterval < 0) firstTimeUs = presentationTimeUs;
        // Allow one microsecond of timestamp rounding at a 30 fps boundary.
        long interval = ((presentationTimeUs - firstTimeUs) * 30 + 29) / 1_000_000;
        if (interval > lastInterval) {
          lastInterval = interval;
          super.queueInputFrame(provider, texture, presentationTimeUs);
        } else {
          getInputListener().onInputFrameProcessed(texture);
          getInputListener().onReadyToAcceptInputFrame();
        }
      }

      @Override
      public void signalEndOfCurrentInputStream() {
        lastInterval = -1;
        super.signalEndOfCurrentInputStream();
      }

      @Override
      public void flush() {
        lastInterval = -1;
        super.flush();
      }
    };
  }
}
