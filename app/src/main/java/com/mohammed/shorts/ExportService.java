package com.mohammed.shorts;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.SonicAudioProcessor;
import androidx.media3.effect.FrameDropEffect;
import androidx.media3.effect.SpeedChangeEffect;
import androidx.media3.transformer.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Exports a list of parts one after another, each as its own vertical Short. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class ExportService extends Service {
  static final int UHD_WIDTH = 2160;
  static final String CHANNEL = "export";
  static final int NOTE = 81, NOTE_DONE = 82;

  /** What the editor shows while exporting. Read on the UI thread only. */
  static final class Status {
    boolean starting, running, cancelling, completed;
    int index, total, percent;
    String message = "";
    String error;
    final List<Uri> outputs = new ArrayList<>();

    boolean isBusy() {
      return starting || running;
    }
  }

  static final Status status = new Status();
  private static ExportService active;
  private static AudioData pendingAudio;
  private static List<ClipDraft> pendingClips;

  static void requestStart(Context context, Intent request, List<ClipDraft> clips, AudioData audio) {
    if (status.isBusy()) return;
    status.starting = true;
    status.cancelling = false;
    status.completed = false;
    status.error = null;
    status.outputs.clear();
    status.total = clips.size();
    status.index = 0;
    status.percent = 0;
    status.message = "جارٍ التجهيز…";
    pendingAudio = audio;
    pendingClips = new ArrayList<>(clips);
    try {
      // The export button is in a visible Activity. Let the service attempt promotion itself.
      // If Android rejects promotion, report the error without leaving a foreground-start deadline.
      if (context.startService(request) == null) {
        throw new IllegalStateException("Export service is unavailable");
      }
    } catch (RuntimeException e) {
      ErrorLog.record("Unable to start from the editor", e);
      pendingAudio = null;
      pendingClips = null;
      status.starting = false;
      status.error = "تعذّر تشغيل خدمة التصدير";
      status.message = status.error;
    }
  }

  static void requestCancel() {
    if (active != null) active.cancel();
  }

  private final Handler main = new Handler(Looper.getMainLooper());
  private Transformer transformer;
  private volatile boolean cancelled;
  private boolean backgroundWork;
  private Uri source;
  private String baseName;
  private List<ClipDraft> clips;
  private AudioData exportAudio;
  private int outputWidth, outputHeight, failures;
  private String firstFailure;
  /** The clip that already had its second try. */
  private int retried;
  private ShortStyle style;
  private boolean cap30;
  private float sourceFps;
  private File temp;
  private long clipStartedAt;

  /** Media time for the layers: the clip's start plus the time since its first frame. */
  private static final class ExportClock implements LayerRenderer.Clock {
    private final long clipStart;
    private final float speed;
    private long firstPts = -1;

    ExportClock(long clipStart, float speed) {
      this.clipStart = clipStart;
      this.speed = speed;
    }

    public synchronized long mediaMs(long pts) {
      if (firstPts < 0) firstPts = pts;
      // Frames arrive already sped up; layers follow the source video.
      return clipStart + (long) (Math.max(0, pts - firstPts) * (double) speed / 1000);
    }

    public long clipStartMs() {
      return clipStart;
    }
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    active = this;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent == null) {
      pendingAudio = null;
      pendingClips = null;
      status.starting = false;
      stopSelf();
      return START_NOT_STICKY;
    }
    if ("cancel".equals(intent.getAction())) {
      if (status.running) cancel();
      else if (!status.starting) stopSelf(startId);
      return START_NOT_STICKY;
    }
    if (status.running) return START_NOT_STICKY;
    exportAudio = pendingAudio;
    pendingAudio = null;
    source = intent.getData();
    clips = pendingClips;
    pendingClips = null;
    if (source == null || clips == null || clips.isEmpty()) {
      status.starting = false;
      status.error = "ما وصل فيديو صالح للتصدير";
      status.message = status.error;
      stopSelf();
      return START_NOT_STICKY;
    }
    baseName = intent.getStringExtra("name");
    cap30 = intent.getBooleanExtra("cap30", false);
    sourceFps = intent.getFloatExtra("sourceFps", 30f);
    cancelled = false;
    failures = 0;
    retried = -1;
    firstFailure = null;
    outputWidth = intent.getIntExtra("w", 1080);
    outputHeight = intent.getIntExtra("h", 1920);
    status.starting = false;
    status.running = true;
    try {
      getSystemService(NotificationManager.class)
          .createNotificationChannel(
              new NotificationChannel(CHANNEL, "تصدير الشورتات", NotificationManager.IMPORTANCE_LOW));
      Notification n = notification(status.message, -1);
      if (Build.VERSION.SDK_INT >= 35)
        startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
      else startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    } catch (RuntimeException e) {
      ErrorLog.record("Unable to promote export service", e);
      finish(null, "تعذّر تشغيل خدمة التصدير (" + e.getClass().getSimpleName() + ")");
      return START_NOT_STICKY;
    }
    boolean needsAudio = false;
    for (ClipDraft draft : clips) {
      for (Layer layer : draft.style.layers) needsAudio |= layer.type == Layer.WAVE;
    }
    if (needsAudio && exportAudio == null) {
      update("جارٍ تجهيز الصوت للموجات…");
      Uri src = source;
      backgroundWork = true;
      new Thread(() -> {
        AudioData decoded = null;
        try {
          long dur = Clip.Info.read(this, src).durationMs;
          decoded = AudioData.load(this, src, dur, new Highlights.Listener() {
            public void progress(float f) {}
            public boolean cancelled() { return cancelled; }
          });
        } catch (Exception | OutOfMemoryError e) {
          if (!cancelled) ErrorLog.record("Unable to prepare audio for the waveform", e);
        }
        AudioData prepared = decoded;
        main.post(() -> {
          if (!status.running || active != this) return;
          exportAudio = prepared;
          backgroundWork = false;
          next();
        });
      }).start();
    } else next();
    return START_NOT_STICKY;
  }

  private void next() {
    if (!status.running || active != this) return;
    if (cancelled) {
      finish("تم الإلغاء", null);
      return;
    }
    if (status.index >= clips.size()) {
      if (failures > 0) {
        finish(null, "تم حفظ " + status.outputs.size() + " من " + clips.size() + " · " + firstFailure);
      } else {
        finish(clips.size() == 1 ? "تم حفظ الشورت في الاستديو"
            : "تم حفظ " + clips.size() + " شورتات في الاستديو", null);
      }
      return;
    }
    final int attempt = status.index;
    ClipDraft draft = clips.get(attempt);
    Clip c = draft.clip;
    style = draft.style;
    style.outW = outputWidth;
    style.outH = outputHeight;
    style.layersVersion = 1;
    style.audio = exportAudio;
    style.clock = new ExportClock(c.startMs, style.speed);
    status.percent = 0;
    update("شورت " + (status.index + 1) + " من " + status.total + " · جارٍ البدء…");
    try {
      temp = new File(getCacheDir(), "short-" + UUID.randomUUID() + ".mp4");
      float fps = sourceFps * style.speed;
      boolean high = !cap30 && fps > 40;
      boolean uhd = style.outW == UHD_WIDTH;
      int bitrate = (int) Math.min(uhd && high ? 56_000_000L : 40_000_000L,
          (long) style.outW * style.outH * (high ? 7 : 5));
      transformer =
          new Transformer.Builder(this)
              .setVideoMimeType(MimeTypes.VIDEO_H264)
              .setAudioMimeType(MimeTypes.AUDIO_AAC)
              .setEncoderFactory(
                  new DefaultEncoderFactory.Builder(this)
                      .setEnableFallback(true)
                      .setRequestedVideoEncoderSettings(
                          new VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                      .build())
              .addListener(
                  new Transformer.Listener() {
                    @Override
                    public void onCompleted(Composition composition, ExportResult result) {
                      if (!isCurrent(attempt)) return;
                      if (cancelled) {
                        finish("تم الإلغاء", null);
                        return;
                      }
                      main.removeCallbacks(poll);
                      transformer = null;
                      backgroundWork = true;
                      status.percent = 98;
                      update("جارٍ حفظ الشورت…");
                      File encoded = temp;
                      int index = status.index, total = status.total;
                      int width = style.outW, height = style.outH;
                      new Thread(() -> save(encoded, index, total, width, height)).start();
                    }

                    @Override
                    public void onError(
                        Composition composition, ExportResult result, ExportException e) {
                      if (!isCurrent(attempt)) return;
                      transformer = null;
                      ErrorLog.record("Encoding failed at " + style.outW + "x" + style.outH, e);
                      // A busy phone can leave the encoder stuck; a fresh start usually gets through.
                      if (e.errorCode == ExportException.ERROR_CODE_MUXING_TIMEOUT && retried != attempt && !cancelled) {
                        retried = attempt;
                        main.removeCallbacks(poll);
                        if (temp != null) temp.delete();
                        main.post(ExportService.this::next);
                        return;
                      }
                      failClip(attempt, encodeError(uhd, e.getErrorCodeName()));
                    }
                  })
              .build();
      List<Effect> video = new ArrayList<>();
      if (style.speed != 1) video.add(new SpeedChangeEffect(style.speed));
      if (cap30) video.add(new FrameRateLimit());
      else if (fps > 70) video.add(FrameDropEffect.createDefaultFrameDropEffect(60f));
      video.add(new ShortFrameEffect(style));
      List<AudioProcessor> sound = new ArrayList<>();
      if (style.speed != 1) {
        SonicAudioProcessor tempo = new SonicAudioProcessor();
        tempo.setSpeed(style.speed);
        sound.add(tempo);
      }
      if (style.videoVolume != 1) sound.add(new VolumeProcessor(style.videoVolume));
      MediaItem item =
          new MediaItem.Builder()
              .setUri(source)
              .setClippingConfiguration(
                  new MediaItem.ClippingConfiguration.Builder()
                      .setStartPositionMs(c.startMs)
                      .setEndPositionMs(c.endMs)
                      .build())
              .build();
      EditedMediaItem edited =
          new EditedMediaItem.Builder(item)
              .setRemoveAudio(style.videoVolume <= 0)
              .setEffects(new Effects(sound, video))
              .build();
      List<EditedMediaItemSequence> sequences = new ArrayList<>();
      sequences.add(new EditedMediaItemSequence.Builder(Collections.singletonList(edited)).build());
      if (hasMusic()) sequences.add(musicFor((long) (c.length() * 1000 / style.speed)));
      Composition composition =
          new Composition.Builder(sequences)
              .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
              .build();
      clipStartedAt = SystemClock.elapsedRealtime();
      transformer.start(composition, temp.getAbsolutePath());
      main.post(poll);
    } catch (IOException | RuntimeException | OutOfMemoryError e) {
      ErrorLog.record("Unable to configure or start the encoder", e);
      failClip(attempt, encodeError(style.outW == UHD_WIDTH, e.getClass().getSimpleName()));
    }
  }

  private boolean hasMusic() {
    return !style.music.isEmpty() && style.musicVolume > 0 && new File(style.music).exists();
  }

  /** The music repeated and cut to exactly the length of the Short. */
  private EditedMediaItemSequence musicFor(long totalUs) throws IOException {
    long fileUs;
    android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
    try {
      r.setDataSource(style.music);
      fileUs = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)) * 1000;
    } finally {
      r.release();
    }
    if (fileUs < 500_000) throw new IOException("ملف الموسيقى قصير جدًا");
    EditedMediaItemSequence.Builder sequence = new EditedMediaItemSequence.Builder(Collections.emptyList());
    for (long at = 0; totalUs - at > 50_000; at += fileUs) {
      MediaItem.ClippingConfiguration part =
          new MediaItem.ClippingConfiguration.Builder().setEndPositionUs(Math.min(fileUs, totalUs - at)).build();
      sequence.addItem(
          new EditedMediaItem.Builder(
                  new MediaItem.Builder().setUri(Uri.fromFile(new File(style.music))).setClippingConfiguration(part).build())
              .setRemoveVideo(true)
              .setEffects(
                  new Effects(Collections.singletonList(new VolumeProcessor(style.musicVolume)), Collections.emptyList()))
              .build());
    }
    return sequence.build();
  }

  private final Runnable poll =
      new Runnable() {
        public void run() {
          if (!status.running || transformer == null || cancelled) return;
          ProgressHolder h = new ProgressHolder();
          if (transformer.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) {
            status.percent = Math.min(97, h.progress);
            update(
                "شورت " + (status.index + 1) + " من " + status.total + " · " + h.progress + "٪"
                    + remaining(h.progress));
          }
          main.postDelayed(this, 500);
        }
      };

  private String remaining(int percent) {
    if (percent < 4) return "";
    long elapsed = SystemClock.elapsedRealtime() - clipStartedAt;
    long left = elapsed * (100 - percent) / percent / 1000;
    return left < 60 ? " · باقي " + Math.max(1, left) + " ث" : " · باقي " + (left / 60 + 1) + " د";
  }

  private static String uhdError() {
    return "تعذّر التصدير بدقة 4K. جرّب حتى 30 إطار/ث أو اختر 1440p.";
  }

  private static String encodeError(boolean uhd, String code) {
    return (uhd ? uhdError() : "تعذّر التصدير على هذا الجهاز") + "\n(" + code + ")";
  }

  /** Copies the finished file into Movies/ShortsMaker so it shows up in the gallery. */
  private void save(File encoded, int index, int total, int width, int height) {
    Uri output = null;
    try {
      if (cancelled) throw new InterruptedIOException();
      if (width == UHD_WIDTH) {
        Clip.Info actual = Clip.Info.read(this, Uri.fromFile(encoded));
        if (actual.width != width || actual.height != height) {
          main.post(() -> failClip(index, uhdError()));
          return;
        }
      }
      String clean =
          (baseName == null ? "Video" : baseName)
              .replaceAll("\\.[^.]+$", "")
              .replaceAll("[^\\p{L}\\p{N}._ -]", "_");
      if (clean.length() > 50) clean = clean.substring(0, 50);
      String name =
          clean
              + "_short"
              + (total > 1 ? (index + 1) : "")
              + "_"
              + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date())
              + ".mp4";
      ContentValues v = new ContentValues();
      v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
      v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
      v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ShortsMaker");
      v.put(MediaStore.Video.Media.IS_PENDING, 1);
      output = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
      if (output == null) throw new IOException("تعذّر إنشاء الملف");
      try (InputStream in = new FileInputStream(encoded);
          OutputStream out = getContentResolver().openOutputStream(output, "w")) {
        byte[] buf = new byte[1 << 20];
        int n;
        while ((n = in.read(buf)) != -1) {
          if (cancelled) throw new InterruptedIOException();
          out.write(buf, 0, n);
        }
      }
      if (cancelled) throw new InterruptedIOException();
      ContentValues ready = new ContentValues();
      ready.put(MediaStore.Video.Media.IS_PENDING, 0);
      getContentResolver().update(output, ready, null, null);
      Uri done = output;
      main.post(
          () -> {
            if (!isCurrent(index)) return;
            backgroundWork = false;
            encoded.delete();
            status.outputs.add(done);
            status.index++;
            next();
          });
    } catch (Exception e) {
      if (output != null)
        try {
          getContentResolver().delete(output, null, null);
        } catch (Exception ignored) {
        }
      main.post(() -> failClip(index, "تعذّر حفظ الشورت: " + e.getMessage()));
    }
  }

  private boolean isCurrent(int index) {
    return status.running && active == this && status.index == index;
  }

  private void failClip(int index, String error) {
    if (!isCurrent(index)) return;
    if (cancelled) {
      finish("تم الإلغاء", null);
      return;
    }
    main.removeCallbacks(poll);
    backgroundWork = false;
    if (firstFailure == null) firstFailure = "المقطع " + (index + 1) + " · " + error;
    failures++;
    status.index++;
    stopEncoder();
    if (temp != null) temp.delete();
    main.post(this::next);
  }

  private void update(String text) {
    status.message = text;
    try {
      postNotification(NOTE, notification(text, status.percent));
    } catch (RuntimeException e) {
      ErrorLog.record("Unable to update the export notification", e);
    }
  }

  private void finish(String message, String error) {
    if (!status.running || active != this) return;
    if (cancelled) {
      message = "تم الإلغاء";
      error = null;
    }
    status.completed = !cancelled && error == null;
    status.cancelling = false;
    status.running = false;
    status.error = error;
    status.message = error != null ? error : message;
    backgroundWork = false;
    stopEncoder();
    clips = null;
    style = null;
    exportAudio = null;
    main.removeCallbacks(poll);
    if (temp != null) temp.delete();
    try {
      stopForeground(STOP_FOREGROUND_REMOVE);
      if (!cancelled) {
        Notification.Builder b =
            new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(error != null ? "ما اكتمل التصدير" : "الشورتات جاهزة")
                .setContentText(status.message)
                .setAutoCancel(true)
                .setContentIntent(openApp());
        postNotification(NOTE_DONE, b.build());
      }
    } catch (RuntimeException e) {
      ErrorLog.record("Unable to finish the export notification", e);
    } finally {
      stopSelf();
    }
  }

  private void cancel() {
    if (!status.running || cancelled) return;
    cancelled = true;
    if (backgroundWork) {
      status.cancelling = true;
      update("جارٍ إلغاء التصدير…");
      return;
    }
    finish("تم الإلغاء", null);
  }

  private void stopEncoder() {
    Transformer current = transformer;
    transformer = null;
    if (current == null) return;
    try {
      current.cancel();
    } catch (RuntimeException e) {
      ErrorLog.record("Unable to release the encoder", e);
    }
  }

  private PendingIntent openApp() {
    Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(
        this, 81, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private Notification notification(String text, int value) {
    Intent cancel = new Intent(this, ExportService.class).setAction("cancel");
    PendingIntent c =
        PendingIntent.getService(
            this, 83, cancel, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle("صانع الشورت")
        .setContentText(text)
        .setContentIntent(openApp())
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(100, Math.max(0, value), value < 0)
        .addAction(new Notification.Action.Builder(null, "إلغاء", c).build())
        .build();
  }

  private void postNotification(int id, Notification n) {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return;
    getSystemService(NotificationManager.class).notify(id, n);
  }

  @Override
  public void onTimeout(int startId, int fgsType) {
    cancel();
    if (status.running) finish("تم الإلغاء", null);
  }

  @Override
  public void onDestroy() {
    main.removeCallbacksAndMessages(null);
    if (active == this && status.running) {
      cancelled = true;
      stopEncoder();
      status.running = false;
      status.cancelling = false;
      status.error = "توقّف التصدير";
      status.message = status.error;
    }
    if (active == this) active = null;
    super.onDestroy();
  }
}
