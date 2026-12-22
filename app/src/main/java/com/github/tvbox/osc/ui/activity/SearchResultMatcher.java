package com.github.tvbox.osc.ui.activity;

import com.github.tvbox.osc.bean.Movie;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 搜索结果的纯 Java 匹配、去重、评分与合并逻辑。
 * 从 SearchActivity 拆出，便于单独维护和单元测试。
 */
final class SearchResultMatcher {
    private static final Pattern MATCH_SEPARATOR =
            Pattern.compile("[\\s·\\-:：_—/()（）\\[\\]【】《》<>]+");

    private SearchResultMatcher() {
    }

    static String normalizeForMatch(String text) {
        if (text == null) return "";
        return MATCH_SEPARATOR.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    static boolean matchesQuery(String text, String query) {
        if (text == null || text.isEmpty() || query == null) return false;
        String trimmedQuery = query.trim();
        if (trimmedQuery.isEmpty()) return false;
        String lowerText = text.toLowerCase(Locale.ROOT);
        String lowerQuery = trimmedQuery.toLowerCase(Locale.ROOT);
        if (lowerText.contains(lowerQuery)) {
            return true;
        }
        String normText = normalizeForMatch(text);
        String normQuery = normalizeForMatch(trimmedQuery);
        if (!normQuery.isEmpty() && normText.contains(normQuery)) {
            return true;
        }
        String[] tokens = lowerQuery.split("\\s+");
        if (tokens.length > 1) {
            for (String token : tokens) {
                if (!token.isEmpty() && !lowerText.contains(token)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    static boolean matchesVideo(Movie.Video video, String query) {
        if (video == null || query == null) return false;
        if (matchesVideoFields(video, query)) return true;
        String[] terms = query.trim().split("[\\s\\p{Z}]+");
        if (terms.length < 2) return false;
        for (String term : terms) {
            if (!term.isEmpty() && !matchesVideoFields(video, term)) return false;
        }
        return true;
    }

    private static boolean matchesVideoFields(Movie.Video video, String query) {
        return matchesQuery(video.name, query) || matchesQuery(video.actor, query)
                || matchesQuery(video.director, query);
    }

    /** 匹配度评分（同源内精准正片优先）：3=完全同名，2=前缀命中，1=片名包含，0=演员/导演命中 */
    static int matchScore(Movie.Video video, String query) {
        if (video == null || query == null) return 0;
        String normQuery = normalizeForMatch(query);
        if (normQuery.isEmpty()) return 0;
        String normName = normalizeForMatch(video.name);
        if (normName.equals(normQuery)) return 3;
        if (normName.startsWith(normQuery)) return 2;
        if (matchesQuery(video.name, query)) return 1;
        return 0;
    }

    static List<Movie.Video> mergeAndOrderResults(List<Movie.Video> existing,
                                                  List<Movie.Video> incoming,
                                                  Map<String, Integer> order,
                                                  int maxTotal) {
        return mergeAndOrderResults(existing, incoming, order, maxTotal, false, "");
    }

    static List<Movie.Video> mergeAndOrderResults(List<Movie.Video> existing,
                                                  List<Movie.Video> incoming,
                                                  Map<String, Integer> order,
                                                  int maxTotal,
                                                  boolean preserveExistingOrder) {
        return mergeAndOrderResults(existing, incoming, order, maxTotal, preserveExistingOrder, "");
    }

    static List<Movie.Video> mergeAndOrderResults(List<Movie.Video> existing,
                                                  List<Movie.Video> incoming,
                                                  Map<String, Integer> order,
                                                  int maxTotal,
                                                  boolean preserveExistingOrder,
                                                  String query) {
        Set<String> seen = new HashSet<>();
        List<Movie.Video> base = new ArrayList<>(existing == null ? 0 : existing.size());
        if (existing != null) {
            for (Movie.Video v : existing) {
                if (v == null) continue;
                if (seen.add(dedupeKeyOf(v))) {
                    base.add(v);
                }
            }
        }
        List<Movie.Video> fresh = new ArrayList<>(incoming == null ? 0 : incoming.size());
        if (incoming != null) {
            for (Movie.Video v : incoming) {
                if (v == null) continue;
                if (seen.add(dedupeKeyOf(v))) {
                    fresh.add(v);
                }
            }
        }
        if (preserveExistingOrder && !base.isEmpty()) {
            sortBySourceAndMatch(fresh, order, query);
            List<Movie.Video> combined = new ArrayList<>(base.size() + fresh.size());
            combined.addAll(base);
            combined.addAll(fresh);
            if (maxTotal > 0 && combined.size() > maxTotal) {
                combined.subList(maxTotal, combined.size()).clear();
            }
            return combined;
        }
        List<Movie.Video> combined = new ArrayList<>(base.size() + fresh.size());
        combined.addAll(base);
        combined.addAll(fresh);
        sortBySourceAndMatch(combined, order, query);
        if (maxTotal > 0 && combined.size() > maxTotal) {
            combined.subList(maxTotal, combined.size()).clear();
        }
        return combined;
    }

    private static void sortBySourceAndMatch(List<Movie.Video> list, Map<String, Integer> order, String query) {
        final boolean rankByMatch = query != null && !query.trim().isEmpty();
        Collections.sort(list, (a, b) -> {
            int orderA = (order != null && order.containsKey(a.sourceKey)) ? order.get(a.sourceKey) : Integer.MAX_VALUE;
            int orderB = (order != null && order.containsKey(b.sourceKey)) ? order.get(b.sourceKey) : Integer.MAX_VALUE;
            int cmp = Integer.compare(orderA, orderB);
            if (cmp != 0 || !rankByMatch) {
                return cmp;
            }
            return Integer.compare(matchScore(b, query), matchScore(a, query));
        });
    }

    private static String dedupeKeyOf(Movie.Video video) {
        String source = video.sourceKey == null ? "" : video.sourceKey;
        String id = video.id == null ? "" : video.id;
        if (!id.isEmpty()) {
            return source + "|" + id;
        }
        String name = video.name == null ? "" : video.name;
        return source + "||" + name;
    }
}