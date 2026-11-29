package com.mohammed.shorts;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import org.json.JSONArray;

/** Decodes only the chosen span and transcribes it locally with the bundled multilingual model. */
final class LocalCaptioner {
  private static final int RATE = 16_000;
  private static final String MODEL = "ggml-tiny-q5_1.bin";
  private static final long MODEL_BYTES = 32_152_673;

  interface Listener {
    boolean cancelled();
    void progress(int percent);
  }

  private static native byte[] transcribe(String model, float[] pcm, int threads, Listener listener);

  static List<CaptionTrack.Cue> generate(Context context, Uri uri, Clip clip, Listener listener)
      throws Exception {
    if (clip.length() < 1 || clip.length() > TimelineView.MAX_MS + 1_000) {
      throw new IOException("اختر جزءًا مدته ثلاث دقائق أو أقل");
    }
    try {
      System.loadLibrary("shorts_caption");
    } catch (LinkageError e) {
      throw new IOException("معالج هذا الجهاز غير مدعوم للتفريغ المحلي", e);
    }
    float[] pcm = readAudio(context, uri, clip, listener);
    checkCancelled(listener);
    float peak = 0;
    for (float value : pcm) peak = Math.max(peak, Math.abs(value));
    if (peak < .001f) return Collections.emptyList();
    File model = model(context, listener);
    byte[] result = transcribe(model.getAbsolutePath(), pcm,
        Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())), listener);
    checkCancelled(listener);
    if (result == null) throw new IOException("تعذّر تشغيل التفريغ المحلي");
    return CaptionTrack.fromRecognition(new JSONArray(new String(result, StandardCharsets.UTF_8)),
        clip.startMs, clip.endMs);
  }

  private static synchronized File model(Context context, Listener listener) throws IOException {
    File file = new File(context.getFilesDir(), MODEL);
    if (file.length() == MODEL_BYTES) return file;
    AtomicFile atomic = new AtomicFile(file);
    try (InputStream input = context.getAssets().open(MODEL)) {
      FileOutputStream out = atomic.startWrite();
      try {
        byte[] buffer = new byte[64 * 1024];
        int n;
        while ((n = input.read(buffer)) != -1) {
          checkCancelled(listener);
          out.write(buffer, 0, n);
        }
        if (out.getChannel().position() != MODEL_BYTES) throw new IOException("ملف نموذج العربي غير مكتمل");
        atomic.finishWrite(out);
      } catch (IOException | RuntimeException e) {
        atomic.failWrite(out);
        throw e;
      }
    }
    return file;
  }

  private static float[] readAudio(Context context, Uri uri, Clip clip, Listener listener)
      throws IOException {
    MediaExtractor extractor = new MediaExtractor();
    MediaCodec decoder = null;
    try {
      extractor.setDataSource(context, uri, null);
      MediaFormat source = selectAudio(extractor);
      long startUs = clip.startMs * 1000, endUs = clip.endMs * 1000;
      extractor.seekTo(Math.max(0, startUs - 100_000), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
      decoder = MediaCodec.createDecoderByType(source.getString(MediaFormat.KEY_MIME));
      decoder.configure(source, null, null, 0);
      decoder.start();

      Pcm pcm = new Pcm(clip);
      int rate = source.getInteger(MediaFormat.KEY_SAMPLE_RATE);
      int channels = source.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
      int encoding = AudioFormat.ENCODING_PCM_16BIT;
      MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
      boolean inputEnded = false, outputEnded = false;
      long lastProgress = SystemClock.elapsedRealtime();
      while (!outputEnded) {
        checkCancelled(listener);
        if (!inputEnded) {
          int i = decoder.dequeueInputBuffer(10_000);
          if (i >= 0) {
            long time = extractor.getSampleTime();
            // Decode briefly past the selection for codecs with delayed output.
            ByteBuffer input = decoder.getInputBuffer(i);
            int size = time < 0 || time >= endUs + 100_000 ? -1 : extractor.readSampleData(input, 0);
            if (size < 0) {
              decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
              inputEnded = true;
            } else {
              decoder.queueInputBuffer(i, 0, size, time, 0);
              extractor.advance();
            }
            lastProgress = SystemClock.elapsedRealtime();
          }
        }
        int index = decoder.dequeueOutputBuffer(info, 10_000);
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          MediaFormat format = decoder.getOutputFormat();
          rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
          channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
          encoding = format.containsKey(MediaFormat.KEY_PCM_ENCODING)
              ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
          if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) {
            throw new IOException("صيغة الصوت غير مدعومة للتفريغ");
          }
        } else if (index >= 0) {
          try {
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
              ByteBuffer bytes = decoder.getOutputBuffer(index).order(ByteOrder.LITTLE_ENDIAN);
              bytes.position(info.offset);
              bytes.limit(info.offset + info.size);
              pcm.write(bytes, info.presentationTimeUs, rate, channels,
                  encoding == AudioFormat.ENCODING_PCM_FLOAT);
            }
            outputEnded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
          } finally {
            decoder.releaseOutputBuffer(index, false);
          }
          lastProgress = SystemClock.elapsedRealtime();
        }
        if (SystemClock.elapsedRealtime() - lastProgress > 10_000) {
          throw new IOException("توقف فك الصوت قبل اكتمال القراءة");
        }
      }
      pcm.flush();
      return pcm.samples;
    } finally {
      try {
        if (decoder != null) decoder.release();
      } finally {
        extractor.release();
      }
    }
  }

  private static MediaFormat selectAudio(MediaExtractor extractor) throws IOException {
    for (int i = 0; i < extractor.getTrackCount(); i++) {
      MediaFormat format = extractor.getTrackFormat(i);
      String mime = format.getString(MediaFormat.KEY_MIME);
      if (mime != null && mime.startsWith("audio/")) {
        extractor.selectTrack(i);
        return format;
      }
    }
    throw new IOException("الفيديو ما فيه مسار صوت");
  }

  /** Averages samples in each 16 kHz bin. Empty timestamp gaps remain silent. */
  private static final class Pcm {
    final float[] samples;
    final long origin;
    int bin = -1, count;
    float sum;

    Pcm(Clip clip) {
      origin = clip.startMs * RATE / 1000;
      samples = new float[(int) (clip.length() * RATE / 1000)];
    }

    void write(ByteBuffer buffer, long ptsUs, int rate, int channels, boolean floating) {
      int frames = buffer.remaining() / (channels * (floating ? 4 : 2));
      long source = Math.round(ptsUs * rate / 1_000_000.0);
      for (int i = 0; i < frames; i++) {
        float mono = 0;
        for (int j = 0; j < channels; j++) {
          mono += floating ? buffer.getFloat() : buffer.getShort() / 32768f;
        }
        long dst = Math.floorDiv((source + i) * RATE, rate) - origin;
        if (dst < 0 || dst >= samples.length || dst < bin) continue;
        if (dst != bin) {
          flush();
          if (rate < RATE && bin >= 0 && dst - bin <= 4) {
            for (int fill = bin + 1; fill < dst; fill++) samples[fill] = samples[bin];
          }
          bin = (int) dst;
        }
        float value = mono / channels;
        sum += Float.isFinite(value) ? Math.max(-1, Math.min(1, value)) : 0;
        count++;
      }
    }

    void flush() {
      if (bin >= 0 && count > 0) samples[bin] = sum / count;
      count = 0;
      sum = 0;
    }
  }

  private static void checkCancelled(Listener listener) {
    if (listener.cancelled() || Thread.currentThread().isInterrupted()) throw new CancellationException();
  }
}
