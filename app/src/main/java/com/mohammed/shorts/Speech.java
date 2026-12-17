package com.mohammed.shorts;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Writes down what is said in the video, on the phone itself. The internet is used once per model,
 * to download it. One job runs at a time and keeps going if the editor screen is recreated.
 */
final class Speech {
  static final class Model {
    final String file, title, note, size, url, sha;

    Model(String file, String title, String note, String size, String url, String sha) {
      this.file = file;
      this.title = title;
      this.note = note;
      this.size = size;
      this.url = url == null ? null : url + file;
      this.sha = sha;
    }

    /** Nothing to download before it can listen. */
    boolean ready(Context c) {
      return url == null || installed(c, this);
    }

    boolean english() {
      return file.contains("parakeet");
    }
  }

  private static final String WHISPER =
      "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/";
  private static final String PARAKEET =
      "https://huggingface.co/ggml-org/parakeet-GGUF/resolve/35156454d1a39de06863303dd209fd2bed6ee079/";

  static final Model[] MODELS = {
    new Model("ggml-small-q8_0.bin", "عربي وكل اللغات · سريع", "مناسب لأغلب المقاطع", "264 MB", WHISPER,
        "49c8fb02b65e6049d5fa6c04f81f53b867b5ec9540406812c643f177317f779f"),
    new Model("ggml-large-v3-turbo-q5_0.bin", "عربي وكل اللغات · أدق", "أفضل للهجة، لكنه أبطأ", "574 MB", WHISPER,
        "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"),
    new Model("ggml-parakeet-tdt-0.6b-v3-q8_0.bin", "إنجليزي · Parakeet", "سريع ودقيق للإنجليزي، وما يفهم العربي", "669 MB", PARAKEET,
        "4d64e9e96c2792186d072fde0034df0ad670cf680a2f53069052ead827fd600e"),
    new Model("ggml-tiny-q5_1.bin", "مدمج · بدون إنترنت", "مسودة سريعة، وأخطاؤه كثيرة بالعربي", "32 MB", null, null),
  };

  /** What the editor shows. Written by the worker, polled by the UI. */
  static volatile boolean running;
  static volatile int percent;
  static volatile String message = "", error;

  /** A finished job waiting for the editor of the same video. */
  static final class Result {
    final String uri;
    final List<Clip> clips;
    /** The draft each clip came from. */
    final List<String> ids;
    final List<List<Cue.Word>> words;

    Result(String uri, List<Clip> clips, List<String> ids, List<List<Cue.Word>> words) {
      this.uri = uri;
      this.clips = clips;
      this.ids = ids;
      this.words = words;
    }
  }

  private static Result result;
  private static volatile boolean cancelled;
  private static Boolean ready;

  static synchronized Result take(String uri) {
    Result r = result;
    if (r == null || !r.uri.equals(uri)) return null;
    result = null;
    return r;
  }

  /** The engine is built for modern 64-bit phones (int8 instructions). */
  static synchronized boolean supported() {
    if (ready != null) return ready;
    ready = false;
    if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) return false;
    try {
      String cpu = new String(Files.readAllBytes(new File("/proc/cpuinfo").toPath()), StandardCharsets.UTF_8);
      if (!cpu.contains("asimddp") || !cpu.contains("i8mm")) return false;
      System.loadLibrary("shortspeech");
      ready = true;
    } catch (Throwable e) {
      ErrorLog.record("Speech engine", e);
    }
    return ready;
  }

  private static File dir(Context c) {
    File d = new File(c.getFilesDir(), "speech");
    d.mkdirs();
    return d;
  }

  static boolean installed(Context c, Model m) {
    return new File(dir(c), m.file).exists();
  }

  static void delete(Context c, Model m) {
    if (!running) new File(dir(c), m.file).delete();
  }

  static void cancel() {
    if (!running) return;
    cancelled = true;
    message = "جارٍ الإيقاف…";
    if (Boolean.TRUE.equals(ready)) nativeCancel(true);
  }

  static synchronized void start(Context context, Uri uri, List<Clip> clips, List<String> ids, Model m, String language) {
    if (running || !supported()) return;
    Context c = context.getApplicationContext();
    running = true;
    cancelled = false;
    result = null;
    error = null;
    percent = 0;
    message = "جارٍ التجهيز…";
    nativeCancel(false);
    Thread t = new Thread(() -> {
      try {
        File model = new File(dir(c), m.file);
        if (!model.exists()) {
          if (m.url == null) unpack(c, m, model);
          else download(c, m, model);
        }
        List<List<Cue.Word>> all = new ArrayList<>();
        for (int i = 0; i < clips.size(); i++) {
          stopIfCancelled();
          Clip clip = clips.get(i);
          String part = clips.size() > 1 ? " · مقطع " + (i + 1) + " من " + clips.size() : "";
          int base = i * 100 / clips.size(), share = 100 / clips.size();
          percent = base;
          message = "أسمع الكلام…" + part;
          float[] pcm = audio(c, uri, clip.startMs, clip.endMs);
          List<Cue.Word> words = new ArrayList<>();
          nativeTranscribe(model.getAbsolutePath(), pcm, pcm.length, m.english() ? "en" : language, new Sink() {
            public void word(long start, long end, byte[] utf8, boolean opens) {
              String s = new String(utf8, StandardCharsets.UTF_8).trim();
              if (!s.isEmpty() && !isNoise(s)) words.add(new Cue.Word(s, clip.startMs + start, clip.startMs + end, opens));
            }

            public void progress(int p) {
              if (cancelled) return;
              percent = base + p * share / 100;
              message = "أكتب الكلام… " + percent + "٪" + part;
            }
          });
          stopIfCancelled();
          all.add(words);
        }
        synchronized (Speech.class) {
          result = new Result(uri.toString(), clips, ids, all);
        }
        percent = 100;
      } catch (InterruptedException e) {
        message = "توقفت الكتابة";
      } catch (Throwable e) {
        if (!cancelled) {
          ErrorLog.record("Speech", e);
          error = e instanceof Problem ? e.getMessage() : "ما قدرت أكتب الكلام. التفاصيل في سجل الأخطاء.";
        }
      } finally {
        running = false;
      }
    }, "speech");
    t.start();
  }

  /** "[موسيقى]", "♪": sounds, not speech. */
  static boolean isNoise(String word) {
    return word.startsWith("[") || word.endsWith("]") || word.startsWith("♪") || !word.matches("(?s).*[\\p{L}\\p{N}].*");
  }

  private static final class Problem extends Exception {
    Problem(String arabic) {
      super(arabic);
    }
  }

  private static void stopIfCancelled() throws InterruptedException {
    if (cancelled) throw new InterruptedException();
  }

  // ---------------------------------------------------------------- model download

  private static void unpack(Context c, Model m, File target) throws Exception {
    File part = new File(dir(c), m.file + ".part");
    try (InputStream in = c.getAssets().open(m.file); OutputStream out = new FileOutputStream(part)) {
      byte[] buf = new byte[1 << 17];
      for (int n; (n = in.read(buf)) > 0; ) {
        stopIfCancelled();
        out.write(buf, 0, n);
      }
    }
    if (!part.renameTo(target)) throw new Problem("ما قدرت أحفظ ملف اللغة.");
    new File(c.getFilesDir(), m.file).delete(); // where versions before 1.6 kept it
  }

  private static void download(Context c, Model m, File target) throws Exception {
    File part = new File(dir(c), m.file + ".part");
    message = "أنزّل ملف اللغة (مرة وحدة فقط)…";
    for (int attempt = 0; ; attempt++) {
      try {
        fetch(c, m, part);
        break;
      } catch (IOException e) {
        stopIfCancelled();
        // What arrived is kept, so the next try (or the next tap) continues from there.
        if (attempt >= 3) throw new Problem("انقطع التنزيل. تأكد من الإنترنت واضغط مرة ثانية، وبيكمل من مكانه.");
        Thread.sleep(1500L * (attempt + 1));
      }
    }
    message = "أتأكد من سلامة الملف…";
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new FileInputStream(part)) {
      byte[] buf = new byte[1 << 20];
      for (int n; (n = in.read(buf)) > 0; ) {
        stopIfCancelled();
        digest.update(buf, 0, n);
      }
    }
    StringBuilder hex = new StringBuilder();
    for (byte b : digest.digest()) hex.append(String.format(Locale.US, "%02x", b));
    if (!hex.toString().equals(m.sha)) {
      part.delete();
      throw new Problem("ملف اللغة وصل ناقص أو تالف. اضغط مرة ثانية لتنزيله من جديد.");
    }
    if (!part.renameTo(target)) throw new Problem("ما قدرت أحفظ ملف اللغة.");
  }

  private static void fetch(Context c, Model m, File part) throws Exception {
    long have = part.length();
    HttpURLConnection http = (HttpURLConnection) new URL(m.url).openConnection();
    try {
      http.setConnectTimeout(20_000);
      http.setReadTimeout(30_000);
      http.setRequestProperty("Accept-Encoding", "identity");
      if (have > 0) http.setRequestProperty("Range", "bytes=" + have + "-");
      int code = http.getResponseCode();
      if (code == 416) return; // already complete; the checksum decides
      if (code != 200 && code != 206) throw new IOException("HTTP " + code);
      if (code == 200) have = 0;
      long length = http.getContentLengthLong(), total = have + length;
      if (length > 0 && dir(c).getUsableSpace() < length + (64L << 20)) throw new Problem("ما فيه مساحة كافية في الجوال. يحتاج " + m.size + ".");
      try (InputStream in = http.getInputStream();
          OutputStream out = new FileOutputStream(part, code == 206)) {
        byte[] buf = new byte[1 << 17];
        for (int n; (n = in.read(buf)) > 0; ) {
          stopIfCancelled();
          out.write(buf, 0, n);
          have += n;
          if (length > 0) {
            percent = (int) (have * 100 / total);
            message = "أنزّل ملف اللغة (مرة وحدة فقط)… " + (have >> 20) + " من " + (total >> 20) + " MB";
          }
        }
      }
      if (length > 0 && have < total) throw new IOException("cut off");
    } finally {
      http.disconnect();
    }
  }

  // ---------------------------------------------------------------- audio

  private static final int RATE = 16000;

  /** One part of the video's sound as 16 kHz mono; sample 0 is exactly {@code fromMs}. */
  private static float[] audio(Context c, Uri uri, long fromMs, long toMs) throws Exception {
    MediaExtractor ex = new MediaExtractor();
    MediaCodec codec = null;
    try {
      ex.setDataSource(c, uri, null);
      MediaFormat format = null;
      for (int i = 0; i < ex.getTrackCount() && format == null; i++) {
        MediaFormat f = ex.getTrackFormat(i);
        String mime = f.getString(MediaFormat.KEY_MIME);
        if (mime != null && mime.startsWith("audio/")) {
          format = f;
          ex.selectTrack(i);
        }
      }
      if (format == null) throw new Problem("هذا الفيديو ما فيه صوت.");
      ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
      codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
      codec.configure(format, null, null, 0);
      codec.start();
      int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
      int encoding = AudioFormat.ENCODING_PCM_16BIT;
      float[] mono = null;
      MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
      boolean inDone = false;
      while (true) {
        stopIfCancelled();
        if (!inDone) {
          int in = codec.dequeueInputBuffer(2000);
          if (in >= 0) {
            int size = ex.readSampleData(codec.getInputBuffer(in), 0);
            if (size < 0 || ex.getSampleTime() > toMs * 1000 + 200_000) {
              codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
              inDone = true;
            } else {
              codec.queueInputBuffer(in, 0, size, ex.getSampleTime(), 0);
              ex.advance();
            }
          }
        }
        int out = codec.dequeueOutputBuffer(info, 2000);
        if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          MediaFormat f = codec.getOutputFormat();
          rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
          channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
          if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING);
        } else if (out >= 0) {
          if (info.size > 0) {
            if (mono == null) mono = new float[(int) ((toMs - fromMs) * rate / 1000) + 1];
            ByteBuffer buf = codec.getOutputBuffer(out);
            buf.position(info.offset);
            buf.limit(info.offset + info.size);
            buf.order(ByteOrder.LITTLE_ENDIAN);
            boolean isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT;
            int frames = info.size / ((isFloat ? 4 : 2) * channels);
            // Placed by timestamp, so gaps stay gaps and words keep their place in the video.
            long at = Math.round((info.presentationTimeUs - fromMs * 1000) * (double) rate / 1_000_000);
            for (int i = 0; i < frames; i++, at++) {
              float v = 0;
              for (int ch = 0; ch < channels; ch++) v += isFloat ? buf.getFloat() : buf.getShort() / 32768f;
              if (at >= 0 && at < mono.length) mono[(int) at] = v / channels;
            }
          }
          codec.releaseOutputBuffer(out, false);
          if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
      }
      if (mono == null) throw new Problem("ما لقيت صوت في هذا الجزء.");
      return resample(mono, rate);
    } finally {
      if (codec != null) codec.release();
      ex.release();
    }
  }

  /** Band-limited conversion to 16 kHz (windowed sinc), without delay. */
  static float[] resample(float[] in, int rate) {
    if (rate == RATE) return in;
    double step = rate / (double) RATE, cutoff = Math.min(1, 1 / step) * .94;
    int reach = (int) Math.ceil(12 / cutoff), phases = 256;
    float[][] taps = new float[phases + 1][2 * reach + 1];
    for (int p = 0; p <= phases; p++) {
      double sum = 0;
      for (int k = -reach; k <= reach; k++) {
        double d = k - p / (double) phases;
        double sinc = Math.abs(d) < 1e-9 ? cutoff : Math.sin(Math.PI * cutoff * d) / (Math.PI * d);
        double v = Math.abs(d) >= reach ? 0 : sinc * (.5 + .5 * Math.cos(Math.PI * d / reach));
        taps[p][k + reach] = (float) v;
        sum += v;
      }
      for (int k = 0; k <= 2 * reach; k++) taps[p][k] /= (float) sum;
    }
    float[] out = new float[(int) (in.length / step)];
    for (int i = 0; i < out.length; i++) {
      double pos = i * step;
      int centre = (int) pos;
      float[] t = taps[(int) Math.round((pos - centre) * phases)];
      float v = 0;
      for (int k = Math.max(-reach, -centre); k <= reach && centre + k < in.length; k++) v += in[centre + k] * t[k + reach];
      out[i] = v;
    }
    return out;
  }

  // ---------------------------------------------------------------- native engine

  interface Sink {
    void word(long start, long end, byte[] utf8, boolean opens);

    void progress(int percent);
  }

  private static native void nativeCancel(boolean value);

  private static native void nativeTranscribe(String model, float[] pcm, int count, String language, Sink sink);
}
