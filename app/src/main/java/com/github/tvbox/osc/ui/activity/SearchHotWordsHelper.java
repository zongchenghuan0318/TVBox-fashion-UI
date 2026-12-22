package com.github.tvbox.osc.ui.activity;

import com.github.tvbox.osc.bean.Movie;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 搜索热词与联想标题的纯 Java 清洗、轮换与缓存选择逻辑。
 * 从 SearchActivity 拆出，便于单独维护和单元测试。
 */
final class SearchHotWordsHelper {
    static final int HOT_WORDS_VISIBLE = 10;
    static final int HOT_WORDS_CACHE_LIMIT = 40;
    static final long HOT_WORDS_MAX_AGE_MS = 24 * 60 * 60 * 1000L;

    private SearchHotWordsHelper() {
    }

    /** 清理热词/联想标题：保留连字符 `-` 与中英文词间空格，避免破坏 X-Men / 007-幽灵党 / Spider Man */
    static String cleanHotWordTitle(String raw) {
        if (raw == null) return "";
        return raw.trim().replaceAll("[<>《》]", "").replaceAll("\\s+", " ").trim();
    }

    static SearchActivity.HotWordsCache selectHotWordsCache(SearchActivity.HotWordsCache home,
                                                            SearchActivity.HotWordsCache saved,
                                                            String sourceScope,
                                                            long now) {
        if (home != null && home.isFresh(now)) return home;
        if (saved == null || (saved.sourceScope != null && !saved.sourceScope.equals(sourceScope))) return home;
        return saved.isFresh(now) || home == null || saved.updatedAt > home.updatedAt ? saved : home;
    }

    static void addHotWordTitles(Set<String> words, List<Movie.Video> videos) {
        if (videos == null) return;
        for (Movie.Video video : videos) {
            if (words.size() >= HOT_WORDS_CACHE_LIMIT) return;
            if (video == null || video.isMore || SearchActivity.isFolderItem(video)) continue;
            String title = cleanHotWordTitle(video.name);
            if (!title.isEmpty()) words.add(title);
        }
    }

    static List<String> hotWordsBatch(List<String> words, int offset) {
        int size = words.size();
        if (size <= HOT_WORDS_VISIBLE) return new ArrayList<>(words);
        List<String> batch = new ArrayList<>(HOT_WORDS_VISIBLE);
        int start = offset % size;
        for (int i = 0; i < HOT_WORDS_VISIBLE; i++) {
            batch.add(words.get((start + i) % size));
        }
        return batch;
    }
}