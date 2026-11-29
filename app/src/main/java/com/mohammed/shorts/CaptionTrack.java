package com.mohammed.shorts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Immutable, in source-video milliseconds so trims, seeking and exports use the same clock. */
final class CaptionTrack {
  static final CaptionTrack EMPTY = new CaptionTrack(Collections.emptyList(), Fonts.DEFAULT, .067f);
  final List<Cue> cues;
  final String font;
  final float size;

  CaptionTrack(List<Cue> cues, String font, float size) {
    ArrayList<Cue> sorted = new ArrayList<>(cues);
    sorted.sort(Comparator.comparingLong(cue -> cue.start));
    this.cues = Collections.unmodifiableList(sorted);
    this.font = font;
    this.size = size;
  }

  static final class Cue {
    final long start, end;
    final String text;
    final List<Word> words;

    Cue(long start, long end, String text, List<Word> words) {
      this.start = start;
      this.end = end;
      this.text = text;
      this.words = Collections.unmodifiableList(new ArrayList<>(words));
    }

    int wordAt(long time) {
      for (int i = words.size() - 1; i >= 0; i--) {
        Word word = words.get(i);
        if (time >= word.start && time < word.end) return i;
      }
      return -1;
    }
  }

  static final class Word {
    final long start, end;
    final int from, to;

    Word(long start, long end, int from, int to) {
      this.start = start;
      this.end = end;
      this.from = from;
      this.to = to;
    }
  }

  Cue at(long time) {
    int low = 0, high = cues.size();
    while (low < high) {
      int mid = (low + high) >>> 1;
      if (cues.get(mid).start <= time) low = mid + 1;
      else high = mid;
    }
    for (int i = low - 1; i >= 0; i--) {
      Cue cue = cues.get(i);
      if (time < cue.end) return cue;
    }
    return null;
  }

  CaptionTrack appearance(String font, float size) {
    return new CaptionTrack(cues, font, size);
  }

  CaptionTrack edit(Cue original, Cue replacement) {
    ArrayList<Cue> edited = new ArrayList<>(cues);
    int index = edited.indexOf(original);
    if (index >= 0) {
      if (replacement == null) edited.remove(index);
      else edited.set(index, replacement);
    }
    return new CaptionTrack(edited, font, size);
  }

  JSONObject toJson() throws JSONException {
    JSONArray entries = new JSONArray();
    for (Cue cue : cues) {
      JSONArray words = new JSONArray();
      for (Word word : cue.words) {
        words.put(new JSONArray().put(word.start).put(word.end).put(word.from).put(word.to));
      }
      entries.put(new JSONArray().put(cue.start).put(cue.end).put(cue.text).put(words));
    }
    return new JSONObject().put("font", font).put("size", size).put("cues", entries);
  }

  static CaptionTrack fromJson(JSONObject o) {
    if (o == null) return EMPTY;
    List<Cue> cues = new ArrayList<>();
    JSONArray entries = o.optJSONArray("cues");
    for (int i = 0; entries != null && i < entries.length(); i++) {
      JSONArray entry = entries.optJSONArray(i);
      if (entry == null) continue;
      String text = entry.optString(2, "");
      long start = entry.optLong(0, -1), end = entry.optLong(1, -1);
      if (start < 0 || end <= start || text.isEmpty()) continue;
      JSONArray parts = entry.optJSONArray(3);
      List<Word> words = new ArrayList<>();
      for (int j = 0; parts != null && j < parts.length(); j++) {
        JSONArray word = parts.optJSONArray(j);
        if (word == null) continue;
        int from = word.optInt(2, -1), to = word.optInt(3, -1);
        if (from >= 0 && to > from && to <= text.length()) {
          words.add(new Word(word.optLong(0), word.optLong(1), from, to));
        }
      }
      cues.add(new Cue(start, end, text, words));
    }
    return new CaptionTrack(cues, o.optString("font", Fonts.DEFAULT),
        (float) o.optDouble("size", EMPTY.size));
  }

  /** Parsed segments from Whisper, with token timestamps converted to whole words. */
  static List<Cue> fromRecognition(JSONArray segments, long offset, long limit) {
    List<Cue> result = new ArrayList<>();
    for (int i = 0; i < segments.length(); i++) {
      JSONArray entry = segments.optJSONArray(i);
      if (entry == null) continue;
      long start = cap(offset + entry.optLong(0), offset, limit);
      long end = cap(offset + entry.optLong(1), start, limit);
      String text = entry.optString(2).trim();
      if (start >= end || text.isEmpty()) continue;
      JSONArray tokens = entry.optJSONArray(3);
      List<TimedText> words = collectWords(tokens, offset, start, end);
      StringBuilder recognized = new StringBuilder();
      for (TimedText word : words) {
        if (recognized.length() > 0) recognized.append(' ');
        recognized.append(word.text);
      }
      if (words.isEmpty() || !text.replaceAll("\\s+", " ").equals(recognized.toString())) {
        result.add(new Cue(start, end, text, Collections.emptyList()));
        continue;
      }
      List<Cue> groups = new ArrayList<>();
      for (int first = 0; first < words.size(); ) {
        int last = first;
        StringBuilder line = new StringBuilder();
        List<Word> timings = new ArrayList<>();
        while (last < words.size() && last < first + 4) {
          TimedText word = words.get(last++);
          if (line.length() > 0) line.append(' ');
          int from = line.length();
          line.append(word.text);
          timings.add(new Word(word.start, word.end, from, line.length()));
          if (word.text.length() > 0 && ".!?؟".indexOf(word.text.charAt(word.text.length() - 1)) >= 0) break;
        }
        long groupStart = first == 0 ? start : words.get(first).start;
        long groupEnd = last == words.size() ? end : words.get(last).start;
        if (groupEnd <= groupStart) {
          groups.clear();
          groups.add(new Cue(start, end, text, Collections.emptyList()));
          break;
        }
        groups.add(new Cue(groupStart, groupEnd, line.toString(), timings));
        first = last;
      }
      result.addAll(groups);
    }
    return result;
  }

  private static final class TimedText {
    final String text;
    final long start, end;
    TimedText(String text, long start, long end) {
      this.text = text;
      this.start = start;
      this.end = end;
    }
  }

  private static List<TimedText> collectWords(JSONArray tokens, long offset, long start, long end) {
    if (tokens == null) return Collections.emptyList();
    List<TimedText> words = new ArrayList<>();
    StringBuilder word = new StringBuilder();
    long wordStart = -1, wordEnd = -1;
    for (int i = 0; i < tokens.length(); i++) {
      JSONArray token = tokens.optJSONArray(i);
      if (token == null) continue;
      long t0 = token.optLong(0, -1), t1 = token.optLong(1, -1);
      String part = token.optString(2, "");
      if (!part.trim().isEmpty() && (t0 < 0 || t1 < t0)) return Collections.emptyList();
      for (int j = 0; j < part.length(); j++) {
        char ch = part.charAt(j);
        if (Character.isWhitespace(ch)) {
          if (word.length() > 0) words.add(new TimedText(word.toString(), wordStart, wordEnd));
          word.setLength(0);
          continue;
        }
        if (word.length() == 0) wordStart = cap(offset + t0, start, end);
        wordEnd = Math.max(wordStart, cap(offset + t1, start, end));
        word.append(ch);
      }
    }
    if (word.length() > 0) words.add(new TimedText(word.toString(), wordStart, wordEnd));
    for (int i = 1; i < words.size(); i++) {
      if (words.get(i).start < words.get(i - 1).start) return Collections.emptyList();
    }
    return words;
  }

  private static long cap(long value, long low, long high) {
    return Math.max(low, Math.min(high, value));
  }
}
