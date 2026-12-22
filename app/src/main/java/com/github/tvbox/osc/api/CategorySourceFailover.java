package com.github.tvbox.osc.api;

import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.bean.SiteBean;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 首页分类源健康容灾与缺项分类跨源补位策略（纯 Java，便于单元测试）。
 */
public final class CategorySourceFailover {
    private CategorySourceFailover() {
    }

    public static List<SiteBean> orderedCandidates(List<SiteBean> allSites, Set<String> excludedKeys) {
        List<SiteBean> result = new ArrayList<>();
        if (allSites == null || allSites.isEmpty()) return result;
        Set<String> seen = new HashSet<>();
        for (SiteBean bean : allSites) {
            if (!isEligibleCategorySource(bean)) continue;
            String key = bean.getKey();
            if (excludedKeys != null && excludedKeys.contains(key)) continue;
            if (seen.add(key)) {
                result.add(bean);
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(candidateRank(a), candidateRank(b)));
        return result;
    }

    public static SiteBean nextCandidate(List<SiteBean> allSites, Set<String> triedKeys) {
        List<SiteBean> candidates = orderedCandidates(allSites, triedKeys);
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    public static SiteBean nextHttpCollectCandidate(List<SiteBean> allSites, Set<String> excludedKeys) {
        for (SiteBean bean : orderedCandidates(allSites, excludedKeys)) {
            if (bean.getType() == 0 || bean.getType() == 1) {
                return bean;
            }
        }
        return null;
    }

    public static boolean isEligibleCategorySource(SiteBean bean) {
        if (bean == null || !bean.isSearchable()) return false;
        String key = bean.getKey();
        if (key == null || key.trim().isEmpty()) return false;
        int type = bean.getType();
        if (type != 0 && type != 1 && type != 3) return false;
        if (type == 3 && isPanOrDriveSite(bean)) return false;
        return true;
    }

    private static int candidateRank(SiteBean bean) {
        int type = bean.getType();
        if (type == 0 || type == 1) return 0;
        String name = bean.getName() == null ? "" : bean.getName();
        if (name.contains("秒播") || name.contains("不卡") || name.contains("多线")
                || name.contains("文采") || name.contains("文才") || name.contains("粉猪")
                || name.contains("厂长") || name.contains("瓜子") || name.contains("独播")
                || name.contains("立播") || name.contains("糯米") || name.contains("南瓜")) {
            return 1;
        }
        return 2;
    }

    private static boolean isPanOrDriveSite(SiteBean bean) {
        String key = bean.getKey() == null ? "" : bean.getKey();
        String name = bean.getName() == null ? "" : bean.getName();
        String api = bean.getApi() == null ? "" : bean.getApi();
        String combined = (key + " " + name + " " + api).toLowerCase(Locale.ROOT);
        return name.contains("网盘") || name.contains("云盘") || name.contains("盘搜")
                || name.contains("四盘") || name.contains("盘库") || name.contains("原盘")
                || name.contains("夸父") || name.contains("嘟嘟") || name.contains("搜搜")
                || name.contains("玩偶") || name.contains("花卷") || name.contains("蜗牛")
                || combined.contains("pan") || combined.contains("wogg");
    }

    public static boolean hasMissingCategory(List<MovieSort.SortData> categories) {
        if (categories == null) return false;
        for (MovieSort.SortData data : categories) {
            if (data != null && !"my0".equals(data.id) && !data.available) {
                return true;
            }
        }
        return false;
    }

    /**
     * 仅用补位源的可用分类填补主源中缺失（available=false）的槽位，不覆盖主源已有分类。
     */
    public static List<MovieSort.SortData> mergeMissingCategories(List<MovieSort.SortData> primary,
                                                                  List<MovieSort.SortData> supplement) {
        List<MovieSort.SortData> merged = new ArrayList<>();
        if (primary == null) return merged;
        Map<String, MovieSort.SortData> backupByName = new HashMap<>();
        if (supplement != null) {
            for (MovieSort.SortData item : supplement) {
                if (item != null && item.available && !"my0".equals(item.id)
                        && item.name != null && !backupByName.containsKey(item.name)) {
                    backupByName.put(item.name, item);
                }
            }
        }
        for (MovieSort.SortData slot : primary) {
            if (slot != null && !"my0".equals(slot.id) && !slot.available && slot.name != null) {
                MovieSort.SortData replacement = backupByName.get(slot.name);
                if (replacement != null) {
                    merged.add(replacement);
                    continue;
                }
            }
            merged.add(slot);
        }
        return merged;
    }

    /**
     * 解析标准 CMS JSON（type=1）中的 class 数组为 SortData 列表，供缺项分类跨源补位使用。
     */
    public static List<MovieSort.SortData> parseHttpCollectClasses(String json, String sourceKey) {
        List<MovieSort.SortData> list = new ArrayList<>();
        if (json == null || json.trim().isEmpty() || sourceKey == null || sourceKey.isEmpty()) {
            return list;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root == null || !root.isJsonObject()) return list;
            JsonObject obj = root.getAsJsonObject();
            JsonElement arrEl = obj.has("class") ? obj.get("class") : obj.get("classes");
            if (arrEl == null || !arrEl.isJsonArray()) return list;
            JsonArray arr = arrEl.getAsJsonArray();
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject item = el.getAsJsonObject();
                JsonElement idEl = item.get("type_id");
                JsonElement nameEl = item.get("type_name");
                if (idEl == null || idEl.isJsonNull() || nameEl == null || nameEl.isJsonNull()) continue;
                String id = idEl.getAsString().trim();
                String name = nameEl.getAsString().trim();
                if (id.isEmpty() || name.isEmpty()) continue;
                MovieSort.SortData data = new MovieSort.SortData(id, name);
                data.sourceKey = sourceKey;
                data.available = true;
                list.add(data);
            }
        } catch (Throwable ignored) {
        }
        return list;
    }
}