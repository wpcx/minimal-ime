package org.minimalime.keyboard;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Offline pinyin dictionary loaded from assets/dict.txt.
 * Line format: syllable'syllable TAB word TAB weight, sorted by joined pinyin.
 * Supports exact match, prefix match, initials (jianpin) match and
 * whole-sentence segmentation via dynamic programming.
 */
public final class Dict {

    public static final class Candidate {
        public final String word;
        public final int consumed; // pinyin letters consumed
        public final double score;

        Candidate(String word, int consumed, double score) {
            this.word = word;
            this.consumed = consumed;
            this.score = score;
        }
    }

    private String[] pinyin = new String[0];   // joined, no apostrophes
    private String[] words = new String[0];
    private int[] weights = new int[0];
    private String[] initials = new String[0];
    private Integer[] byInitials = new Integer[0];
    private volatile boolean ready = false;

    // user learning: word -> boost count, supplied by the service
    private Map<String, Integer> boost = new HashMap<>();

    public boolean isReady() {
        return ready;
    }

    public int size() {
        return words.length;
    }

    public void setBoost(Map<String, Integer> boost) {
        this.boost = boost;
    }

    public synchronized void load(Context ctx) {
        try {
            load(ctx.getAssets().open("dict.txt"));
        } catch (Exception e) {
        }
    }

    public synchronized void load(java.io.InputStream in) {
        if (ready) return;
        ArrayList<String> py = new ArrayList<>(420000);
        ArrayList<String> wd = new ArrayList<>(420000);
        ArrayList<Integer> wt = new ArrayList<>(420000);
        ArrayList<String> ini = new ArrayList<>(420000);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int t1 = line.indexOf('\t');
                int t2 = line.lastIndexOf('\t');
                if (t1 <= 0 || t2 <= t1) continue;
                String syl = line.substring(0, t1);
                String word = line.substring(t1 + 1, t2);
                int weight;
                try {
                    weight = Integer.parseInt(line.substring(t2 + 1));
                } catch (NumberFormatException e) {
                    continue;
                }
                StringBuilder joined = new StringBuilder(syl.length());
                StringBuilder init = new StringBuilder();
                boolean start = true;
                for (int i = 0; i < syl.length(); i++) {
                    char c = syl.charAt(i);
                    if (c == '\'') {
                        start = true;
                    } else {
                        joined.append(c);
                        if (start) {
                            init.append(c);
                            start = false;
                        }
                    }
                }
                py.add(joined.toString());
                wd.add(word);
                wt.add(weight);
                ini.add(init.toString());
            }
        } catch (Exception e) {
            // dictionary missing: keyboard still works for English/numbers
        }
        pinyin = py.toArray(new String[0]);
        words = wd.toArray(new String[0]);
        initials = ini.toArray(new String[0]);
        weights = new int[wt.size()];
        for (int i = 0; i < wt.size(); i++) weights[i] = wt.get(i);

        byInitials = new Integer[words.length];
        for (int i = 0; i < byInitials.length; i++) byInitials[i] = i;
        Arrays.sort(byInitials, new Comparator<Integer>() {
public int compare(Integer a, Integer b) { return initials[a].compareTo(initials[b]); }
});
        ready = true;
    }

    private double scoreOf(int idx) {
        double s = Math.log(weights[idx] + 1.0);
        Integer b = boost.get(words[idx]);
        if (b != null) s += Math.min(b, 50) * 0.35;
        return s;
    }

    /** first index with pinyin >= key */
    private int lowerBound(String key) {
        int lo = 0, hi = pinyin.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (pinyin[mid].compareTo(key) < 0) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private int lowerBoundInitials(String key) {
        int lo = 0, hi = byInitials.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (initials[byInitials[mid]].compareTo(key) < 0) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /**
     * Candidates for the composing pinyin string.
     * Order: sentence segmentation (long input), exact matches,
     * prefix matches, initials matches; each group by score.
     */
    public List<Candidate> query(String input, int limit) {
        ArrayList<Candidate> out = new ArrayList<>();
        if (!ready || input.isEmpty()) return out;
        HashSet<String> seen = new HashSet<>();

        // 1) whole-sentence segmentation for longer input
        if (input.length() >= 5) {
            Candidate sentence = segment(input);
            if (sentence != null && seen.add(sentence.word)) out.add(sentence);
        }

        // 2) exact + prefix matches over joined pinyin
        PriorityQueue<Candidate> exact = topQueue(limit);
        PriorityQueue<Candidate> prefix = topQueue(limit);
        int start = lowerBound(input);
        for (int i = start; i < pinyin.length && pinyin[i].startsWith(input); i++) {
            double s = scoreOf(i);
            if (pinyin[i].length() == input.length()) {
                offer(exact, new Candidate(words[i], input.length(), s), limit);
            } else {
                // prefer shorter completions slightly
                double ps = s - (pinyin[i].length() - input.length()) * 0.12;
                offer(prefix, new Candidate(words[i], input.length(), ps), limit);
            }
        }
        drain(exact, out, seen);
        drain(prefix, out, seen);

        // 3) initials (jianpin) matches, e.g. "nh" -> ni hao
        if (input.length() >= 2 && out.size() < limit) {
            PriorityQueue<Candidate> ini = topQueue(limit);
            int s0 = lowerBoundInitials(input);
            for (int j = s0; j < byInitials.length; j++) {
                int i = byInitials[j];
                if (!initials[i].startsWith(input)) break;
                if (initials[i].length() == input.length() && words[i].length() > 1) {
                    offer(ini, new Candidate(words[i], input.length(), scoreOf(i) - 1.5), limit);
                }
            }
            drain(ini, out, seen);
        }

        if (out.size() > limit) return out.subList(0, limit);
        return out;
    }

    private PriorityQueue<Candidate> topQueue(int limit) {
        return new PriorityQueue<Candidate>(Math.max(1, limit), new Comparator<Candidate>() {
public int compare(Candidate a, Candidate b) { return Double.compare(a.score, b.score); }
});
    }

    private void offer(PriorityQueue<Candidate> q, Candidate c, int limit) {
        if (q.size() < limit) {
            q.offer(c);
        } else if (limit > 0 && c.score > q.peek().score) {
            q.poll();
            q.offer(c);
        }
    }

    private void drain(PriorityQueue<Candidate> q, List<Candidate> out, HashSet<String> seen) {
        ArrayList<Candidate> tmp = new ArrayList<>(q);
        Collections.sort(tmp, new Comparator<Candidate>() {
public int compare(Candidate a, Candidate b) { return Double.compare(b.score, a.score); }
});
        for (Candidate c : tmp) {
            if (seen.add(c.word)) out.add(c);
        }
    }

    /** Best exact-match entry for a substring, or null. Returns {index}. */
    private int bestExact(String sub) {
        int start = lowerBound(sub);
        int best = -1;
        double bestScore = -1;
        for (int i = start; i < pinyin.length && i < start + 24 && pinyin[i].equals(sub); i++) {
            double s = scoreOf(i);
            if (s > bestScore) {
                bestScore = s;
                best = i;
            }
        }
        return best;
    }

    /** DP segmentation of the full input into dictionary words. */
    private Candidate segment(String input) {
        int n = input.length();
        double[] dp = new double[n + 1];
        int[] prev = new int[n + 1];
        int[] pick = new int[n + 1];
        Arrays.fill(dp, -1e18);
        dp[0] = 0;
        for (int i = 0; i < n; i++) {
            if (dp[i] <= -1e17) continue;
            int maxLen = Math.min(n, i + 24);
            for (int j = i + 1; j <= maxLen; j++) {
                int idx = bestExact(input.substring(i, j));
                if (idx < 0) continue;
                // log-probability style score: splitting into single
                // characters must not beat real words
                double v = dp[i] + Math.log((Math.min(weights[idx], 2000000) + 1.0) / 3.0e7) - 0.3;
                if (v > dp[j]) {
                    dp[j] = v;
                    prev[j] = i;
                    pick[j] = idx;
                }
            }
        }
        if (dp[n] <= -1e17 || prev[n] == 0) return null; // single word: exact match covers it
        StringBuilder sb = new StringBuilder();
        ArrayList<String> parts = new ArrayList<>();
        for (int pos = n; pos > 0; pos = prev[pos]) {
            parts.add(words[pick[pos]]);
        }
        for (int i = parts.size() - 1; i >= 0; i--) sb.append(parts.get(i));
        return new Candidate(sb.toString(), n, dp[n]);
    }
}
