package com.mohammed.shorts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One piece of written speech. Times are source-video milliseconds. Immutable. */
final class Cue {
  final long start, end;
  final String text;
  /** Start of each word in {@link #text}, or null when unknown (estimated from word lengths). */
  final long[] starts;

  Cue(long start, long end, String text, long[] starts) {
    this.start = start;
    this.end = Math.max(start + 1, end);
    this.text = text.trim().replaceAll("\\s+", " ");
    this.starts = starts != null && starts.length == words(this.text).length ? starts : null;
  }

  /** A recognised word. {@code opens} marks the first word of a sentence-like segment. */
  static final class Word {
    final String text;
    final long start, end;
    final boolean opens;

    Word(String text, long start, long end, boolean opens) {
      this.text = text;
      this.start = start;
      this.end = end;
      this.opens = opens;
    }
  }

  static String[] words(String text) {
    String t = text.trim();
    return t.isEmpty() ? new String[0] : t.split("\\s+");
  }

  /** New text in the same slot; word times survive when the number of words did not change. */
  Cue withText(String t) {
    return new Cue(start, end, t, starts);
  }

  long wordStart(int i) {
    if (starts != null) return starts[i];
    String[] w = words(text);
    int before = 0, total = 0;
    for (int k = 0; k < w.length; k++) {
      if (k < i) before += w[k].length() + 1;
      total += w[k].length() + 1;
    }
    return start + (end - start) * before / Math.max(1, total);
  }

  /** Index of the word being spoken. */
  int wordAt(long ms) {
    int n = words(text).length, found = 0;
    for (int i = 1; i < n && wordStart(i) <= ms; i++) found = i;
    return found;
  }

  // ---------------------------------------------------------------- lists

  /** The cue on screen at a time, or null. Cues are sorted and do not overlap. */
  static Cue at(List<Cue> cues, long ms) {
    int i = indexBefore(cues, ms);
    return i >= 0 && ms < cues.get(i).end ? cues.get(i) : null;
  }

  /** The cue on screen, or the closest one, so the editor always has something to frame. */
  static Cue near(List<Cue> cues, long ms) {
    if (cues.isEmpty()) return null;
    int i = Math.max(0, indexBefore(cues, ms));
    if (ms < cues.get(i).end || i + 1 == cues.size()) return cues.get(i);
    return ms - cues.get(i).end <= cues.get(i + 1).start - ms ? cues.get(i) : cues.get(i + 1);
  }

  private static int indexBefore(List<Cue> cues, long ms) {
    int lo = 0, hi = cues.size() - 1, found = -1;
    while (lo <= hi) {
      int mid = (lo + hi) >>> 1;
      if (cues.get(mid).start <= ms) {
        found = mid;
        lo = mid + 1;
      } else hi = mid - 1;
    }
    return found;
  }

  /** Swaps everything that starts inside [from, to) for the new cues. */
  static List<Cue> replace(List<Cue> old, long from, long to, List<Cue> fresh) {
    List<Cue> out = new ArrayList<>(fresh);
    for (Cue c : old) if (c.start < from || c.start >= to) out.add(c);
    return tidy(out);
  }

  /** Sorted, with overlaps cut so only one cue shows at a time. */
  static List<Cue> tidy(List<Cue> cues) {
    List<Cue> in = new ArrayList<>(cues);
    in.sort((a, b) -> Long.compare(a.start, b.start));
    List<Cue> out = new ArrayList<>();
    for (int i = 0; i < in.size(); i++) {
      Cue c = in.get(i);
      if (c.text.isEmpty()) continue;
      long end = i + 1 < in.size() ? Math.min(c.end, Math.max(c.start + 1, in.get(i + 1).start)) : c.end;
      out.add(new Cue(c.start, end, c.text, c.starts));
    }
    return Collections.unmodifiableList(out);
  }

  private static final int LONGEST = 12;
  private static final long PAUSE = 700, HOLD = 450, TAIL = 250;

  /** Puts words on screen {@code most} at a time; 0 keeps whole sentences together. */
  static List<Cue> group(List<Word> words, int most) {
    List<Cue> out = new ArrayList<>();
    int limit = most <= 0 ? LONGEST : most;
    int from = 0;
    for (int i = 1; i <= words.size(); i++) {
      boolean cut = i == words.size() || i - from >= limit;
      if (!cut) {
        Word a = words.get(i - 1), b = words.get(i);
        cut = b.opens || b.start - a.end > PAUSE || a.text.matches(".*[.!?؟…]$");
      }
      if (!cut) continue;
      StringBuilder text = new StringBuilder();
      List<Long> starts = new ArrayList<>();
      for (int k = from; k < i; k++) {
        if (text.length() > 0) text.append(' ');
        text.append(words.get(k).text);
        starts.add(words.get(k).start);
      }
      // Stay up through short gaps so captions do not flicker.
      long end = words.get(i - 1).end + TAIL;
      if (i < words.size()) {
        long next = words.get(i).start;
        if (next - words.get(i - 1).end <= HOLD) end = next;
        end = Math.min(end, next);
      }
      long[] s = new long[starts.size()];
      for (int k = 0; k < s.length; k++) s[k] = starts.get(k);
      out.add(new Cue(words.get(from).start, end, text.toString(), s));
      from = i;
    }
    return tidy(out);
  }

  /** The same words (edits included) split another way. */
  static List<Cue> regroup(List<Cue> cues, int most) {
    List<Word> words = new ArrayList<>();
    for (Cue c : cues) {
      String[] w = words(c.text);
      for (int i = 0; i < w.length; i++)
        words.add(new Word(w[i], c.wordStart(i), i + 1 < w.length ? c.wordStart(i + 1) : c.end, false));
    }
    return group(words, most);
  }

  // ---------------------------------------------------------------- SRT

  private static final Pattern TIMES =
      Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})\\s*-->\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})");

  /** Reads SRT (and plain VTT). Unreadable blocks are skipped. */
  static List<Cue> parseSrt(String data) {
    List<Cue> out = new ArrayList<>();
    String clean = data.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
    for (String block : clean.split("\\n[ \\t]*\\n+")) {
      Matcher m = TIMES.matcher(block);
      if (!m.find()) continue;
      int line = block.indexOf('\n', m.end());
      if (line < 0) continue;
      String text = block.substring(line).replaceAll("<[^>]*>|\\{\\\\[^}]*\\}", "").trim();
      long start = time(m, 1), end = time(m, 5);
      if (!text.isEmpty() && end > start) out.add(new Cue(start, end, text, null));
    }
    return tidy(out);
  }

  private static long time(Matcher m, int g) {
    long h = m.group(g) == null ? 0 : Long.parseLong(m.group(g));
    String frac = (m.group(g + 3) + "00").substring(0, 3);
    return ((h * 60 + Long.parseLong(m.group(g + 1))) * 60 + Long.parseLong(m.group(g + 2))) * 1000 + Long.parseLong(frac);
  }
}
