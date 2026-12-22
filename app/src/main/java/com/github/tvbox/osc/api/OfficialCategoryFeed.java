package com.github.tvbox.osc.api;

import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.util.HawkConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lcstudio.commonsurport.L;
import com.orhanobut.hawk.Hawk;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 首页固定 5 大分类（电影 / 电视剧 / 综艺 / 动漫 / 纪录片）的官方分类引擎。
 * 采用三层官方公开片库自动容灾：豆瓣官方分类（主源，跨平台片库最全） -> 爱奇艺官方频道（备源1） -> B 站官方 PGC 索引（备源2）。
 * 点击卡片后沿用现有全源聚合搜索播放，彻底摆脱不稳定第三方采集站对分类页的影响。
 */
public final class OfficialCategoryFeed {
    public static final String OFFICIAL_SOURCE_KEY = "__official_category__";
    public static final String ID_MOVIE = "official_movie";
    public static final String ID_TV = "official_tv";
    public static final String ID_VARIETY = "official_variety";
    public static final String ID_ANIME = "official_anime";
    public static final String ID_DOC = "official_doc";

    private static final int PAGE_SIZE = 20;
    private static final int TIMEOUT_MS = 6000;
    private static final long DOUBAN_COOLDOWN_MS = 10 * 60 * 1000L;
    private static volatile long doubanBlockedUntilMs = 0L;

    private OfficialCategoryFeed() {
    }

    public static boolean isOfficialCategory(MovieSort.SortData data) {
        return data != null && OFFICIAL_SOURCE_KEY.equals(data.sourceKey);
    }

    public static List<MovieSort.SortData> buildOfficialCategories(boolean withHome) {
        List<MovieSort.SortData> list = new ArrayList<>();
        if (withHome) {
            MovieSort.SortData home = new MovieSort.SortData("my0", "首页");
            home.sourceKey = OFFICIAL_SOURCE_KEY;
            home.available = true;
            list.add(home);
        }
        list.add(createCategory(ID_MOVIE, "电影",
                new String[]{"剧情", "喜剧", "动作", "科幻", "悬疑", "动画", "犯罪", "惊悚", "爱情", "奇幻"}));
        list.add(createCategory(ID_TV, "电视剧",
                new String[]{"剧情", "古装", "悬疑", "喜剧", "爱情", "科幻", "犯罪", "动作", "家庭"}));
        list.add(createCategory(ID_VARIETY, "综艺",
                new String[]{"真人秀", "脱口秀", "音乐", "搞笑", "情感", "文化"}));
        list.add(createCategory(ID_ANIME, "动漫",
                new String[]{"动作", "奇幻", "科幻", "冒险", "校园", "搞笑", "悬疑", "治愈"}));
        list.add(createCategory(ID_DOC, "纪录片",
                new String[]{"自然", "历史", "社会", "人文", "科学", "美食", "探险", "人物"}));
        return list;
    }

    private static MovieSort.SortData createCategory(String id, String name, String[] genres) {
        MovieSort.SortData data = new MovieSort.SortData(id, name);
        data.sourceKey = OFFICIAL_SOURCE_KEY;
        data.available = true;
        data.filters = new ArrayList<>();

        LinkedHashMap<String, String> sortMap = new LinkedHashMap<>();
        sortMap.put("近期热门", "U");
        sortMap.put("评分最高", "S");
        sortMap.put("最新上映", "R");
        sortMap.put("标记最多", "T");
        data.filters.add(makeFilter("sort", "排序", sortMap));

        LinkedHashMap<String, String> countryMap = new LinkedHashMap<>();
        countryMap.put("全部", "");
        countryMap.put("中国大陆", "中国大陆");
        countryMap.put("中国香港", "中国香港");
        countryMap.put("中国台湾", "中国台湾");
        countryMap.put("美国", "美国");
        countryMap.put("日本", "日本");
        countryMap.put("韩国", "韩国");
        countryMap.put("英国", "英国");
        countryMap.put("欧洲", "欧洲");
        data.filters.add(makeFilter("countries", "地区", countryMap));

        LinkedHashMap<String, String> genreMap = new LinkedHashMap<>();
        genreMap.put("全部", "");
        for (String g : genres) {
            genreMap.put(g, g);
        }
        data.filters.add(makeFilter("genres", "类型", genreMap));

        LinkedHashMap<String, String> yearMap = new LinkedHashMap<>();
        yearMap.put("全部", "");
        yearMap.put("2026", "2026,2026");
        yearMap.put("2025", "2025,2025");
        yearMap.put("2024", "2024,2024");
        yearMap.put("2023", "2023,2023");
        yearMap.put("2020-2022", "2020,2022");
        yearMap.put("2010-2019", "2010,2019");
        data.filters.add(makeFilter("year_range", "年份", yearMap));

        return data;
    }

    private static MovieSort.SortFilter makeFilter(String key, String name, LinkedHashMap<String, String> values) {
        MovieSort.SortFilter filter = new MovieSort.SortFilter();
        filter.key = key;
        filter.name = name;
        filter.values = values;
        return filter;
    }

    public static AbsXml fetchPage(String categoryId, int page, Map<String, String> filters) {
        int safePage = Math.max(1, page);
        long now = System.currentTimeMillis();

        // Layer 1: 豆瓣官方分类（全网片库最全，支持地区/类型/年份/排序）
        if (now >= doubanBlockedUntilMs) {
            String url = buildDoubanUrl(categoryId, safePage, filters);
            String json = ApiConfig.getWithHeaders(url, doubanHeaders(), TIMEOUT_MS);
            if (isDoubanBlockedResponse(json)) {
                doubanBlockedUntilMs = now + DOUBAN_COOLDOWN_MS;
                L.w("OfficialCategoryFeed 豆瓣触发风控，10分钟内自动切换官方备源");
            } else {
                AbsXml douban = parseDouban(json, categoryId, safePage);
                if (hasVideos(douban)) {
                    return douban;
                }
            }
        }

        // Layer 2: 爱奇艺官方频道片库（更新快、国内直连稳）
        String iqiyiUrl = buildIqiyiUrl(categoryId, safePage, filters);
        String iqiyiJson = ApiConfig.getWithHeaders(iqiyiUrl, browserHeaders("https://www.iqiyi.com/"), TIMEOUT_MS);
        AbsXml iqiyi = parseIqiyi(iqiyiJson, categoryId, safePage);
        if (hasVideos(iqiyi)) {
            L.w("OfficialCategoryFeed 使用爱奇艺官方片库 cat=" + categoryId + " page=" + safePage);
            return iqiyi;
        }

        // Layer 3: B 站官方 PGC 索引（速度极快、零风控）
        String biliUrl = buildBilibiliUrl(categoryId, safePage, filters);
        String biliJson = ApiConfig.getWithHeaders(biliUrl, browserHeaders("https://www.bilibili.com/"), TIMEOUT_MS);
        AbsXml bili = parseBilibili(biliJson, categoryId, safePage);
        if (hasVideos(bili)) {
            L.w("OfficialCategoryFeed 使用B站官方片库 cat=" + categoryId + " page=" + safePage);
            return bili;
        }

        return null;
    }

    static boolean isDoubanBlockedResponse(String json) {
        return json != null && json.contains("\"msg\"") && !json.contains("\"data\"");
    }

    static String buildDoubanUrl(String categoryId, int page, Map<String, String> filters) {
        String tag = doubanTag(categoryId);
        String sort = filterVal(filters, "sort");
        if (sort.isEmpty()) sort = "U";
        int start = Math.max(0, (page - 1) * PAGE_SIZE);
        StringBuilder sb = new StringBuilder("https://movie.douban.com/j/new_search_subjects?sort=");
        sb.append(encode(sort)).append("&range=0,10&tags=").append(encode(tag))
                .append("&start=").append(start);
        String countries = filterVal(filters, "countries");
        if (!countries.isEmpty()) sb.append("&countries=").append(encode(countries));
        String genres = filterVal(filters, "genres");
        if (!genres.isEmpty()) sb.append("&genres=").append(encode(genres));
        String yearRange = filterVal(filters, "year_range");
        if (!yearRange.isEmpty()) sb.append("&year_range=").append(encode(yearRange));
        return sb.toString();
    }

    static String buildIqiyiUrl(String categoryId, int page, Map<String, String> filters) {
        int channelId = iqiyiChannelId(categoryId);
        String sort = filterVal(filters, "sort");
        int mode = "S".equals(sort) ? 8 : ("R".equals(sort) ? 4 : 11);
        return "https://pcw-api.iqiyi.com/search/recommend/list?channel_id=" + channelId
                + "&data_type=1&mode=" + mode + "&page_id=" + Math.max(1, page) + "&ret_num=" + PAGE_SIZE;
    }

    static String buildBilibiliUrl(String categoryId, int page, Map<String, String> filters) {
        int st = bilibiliSeasonType(categoryId);
        String sort = filterVal(filters, "sort");
        int order = "S".equals(sort) ? 4 : ("R".equals(sort) ? 0 : 2);
        return "https://api.bilibili.com/pgc/season/index/result?st=" + st
                + "&order=" + order
                + "&area=-1&style_id=-1&release_date=-1&season_status=-1&sort=0"
                + "&page=" + Math.max(1, page) + "&season_type=" + st + "&pagesize=" + PAGE_SIZE + "&type=1";
    }

    static AbsXml parseDouban(String json, String categoryId, int page) {
        if (json == null || json.isEmpty() || isDoubanBlockedResponse(json)) return null;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root == null || !root.isJsonObject()) return null;
            JsonElement dataEl = root.getAsJsonObject().get("data");
            if (dataEl == null || !dataEl.isJsonArray()) return null;
            JsonArray arr = dataEl.getAsJsonArray();
            List<Movie.Video> videos = new ArrayList<>();
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                String title = str(obj, "title");
                if (title.isEmpty()) continue;
                Movie.Video v = new Movie.Video();
                v.id = "db_" + str(obj, "id");
                v.name = title;
                v.pic = toHttps(str(obj, "cover"));
                String rate = str(obj, "rate");
                v.note = rate.isEmpty() ? doubanTag(categoryId) : rate;
                v.sourceKey = OFFICIAL_SOURCE_KEY;
                videos.add(v);
            }
            return wrapPage(videos, page, arr.size() >= PAGE_SIZE);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static AbsXml parseIqiyi(String json, String categoryId, int page) {
        if (json == null || json.isEmpty()) return null;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root == null || !root.isJsonObject()) return null;
            JsonObject dataObj = obj(root.getAsJsonObject(), "data");
            if (dataObj == null) return null;
            JsonElement listEl = dataObj.get("list");
            if (listEl == null || !listEl.isJsonArray()) return null;
            JsonArray arr = listEl.getAsJsonArray();
            List<Movie.Video> videos = new ArrayList<>();
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject item = el.getAsJsonObject();
                String name = str(item, "name");
                if (name.isEmpty()) continue;
                Movie.Video v = new Movie.Video();
                v.id = "iq_" + str(item, "albumId");
                v.name = name;
                v.pic = toHttps(str(item, "imageUrl"));
                String score = str(item, "score");
                int latest = intVal(item, "latestOrder");
                if (!score.isEmpty() && !"0".equals(score) && !"0.0".equals(score)) {
                    v.note = score;
                } else if (latest > 1) {
                    v.note = "更新至" + latest + "集";
                } else {
                    v.note = doubanTag(categoryId);
                }
                v.sourceKey = OFFICIAL_SOURCE_KEY;
                videos.add(v);
            }
            return wrapPage(videos, page, arr.size() >= PAGE_SIZE);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static AbsXml parseBilibili(String json, String categoryId, int page) {
        if (json == null || json.isEmpty()) return null;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root == null || !root.isJsonObject()) return null;
            JsonObject dataObj = obj(root.getAsJsonObject(), "data");
            if (dataObj == null) return null;
            JsonElement listEl = dataObj.get("list");
            if (listEl == null || !listEl.isJsonArray()) return null;
            JsonArray arr = listEl.getAsJsonArray();
            List<Movie.Video> videos = new ArrayList<>();
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject item = el.getAsJsonObject();
                String title = str(item, "title");
                if (title.isEmpty()) continue;
                Movie.Video v = new Movie.Video();
                v.id = "bl_" + str(item, "season_id");
                v.name = title;
                v.pic = toHttps(str(item, "cover"));
                String score = str(item, "score");
                String indexShow = str(item, "index_show");
                if (!score.isEmpty()) {
                    v.note = score;
                } else if (!indexShow.isEmpty()) {
                    v.note = indexShow;
                } else {
                    v.note = doubanTag(categoryId);
                }
                v.sourceKey = OFFICIAL_SOURCE_KEY;
                videos.add(v);
            }
            boolean hasNext = intVal(dataObj, "has_next") == 1 || arr.size() >= PAGE_SIZE;
            return wrapPage(videos, page, hasNext);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static AbsXml wrapPage(List<Movie.Video> videos, int page, boolean hasMore) {
        if (videos == null || videos.isEmpty()) return null;
        AbsXml absXml = new AbsXml();
        Movie movie = new Movie();
        movie.videoList = videos;
        movie.page = page;
        movie.pagecount = hasMore ? (page + 1) : page;
        movie.pagesize = PAGE_SIZE;
        movie.recordcount = hasMore ? ((page + 1) * PAGE_SIZE) : videos.size();
        absXml.movie = movie;
        return absXml;
    }

    private static boolean hasVideos(AbsXml absXml) {
        return absXml != null && absXml.movie != null
                && absXml.movie.videoList != null && !absXml.movie.videoList.isEmpty();
    }

    private static String doubanTag(String categoryId) {
        if (ID_TV.equals(categoryId)) return "电视剧";
        if (ID_VARIETY.equals(categoryId)) return "综艺";
        if (ID_ANIME.equals(categoryId)) return "动漫";
        if (ID_DOC.equals(categoryId)) return "纪录片";
        return "电影";
    }

    private static int iqiyiChannelId(String categoryId) {
        if (ID_TV.equals(categoryId)) return 2;
        if (ID_VARIETY.equals(categoryId)) return 6;
        if (ID_ANIME.equals(categoryId)) return 4;
        if (ID_DOC.equals(categoryId)) return 3;
        return 1;
    }

    private static int bilibiliSeasonType(String categoryId) {
        if (ID_TV.equals(categoryId)) return 5;
        if (ID_VARIETY.equals(categoryId)) return 7;
        if (ID_ANIME.equals(categoryId)) return 1;
        if (ID_DOC.equals(categoryId)) return 3;
        return 2;
    }

    private static Map<String, String> doubanHeaders() {
        Map<String, String> headers = browserHeaders("https://movie.douban.com/");
        headers.put("Cookie", "bid=" + doubanBid());
        return headers;
    }

    private static Map<String, String> browserHeaders(String referer) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Referer", referer);
        headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        return headers;
    }

    private static String doubanBid() {
        try {
            if (Hawk.isBuilt()) {
                String bid = Hawk.get(HawkConfig.DOU_BAN_BID, "");
                if (bid != null && !bid.isEmpty()) return bid;
                String generated = randomBid();
                Hawk.put(HawkConfig.DOU_BAN_BID, generated);
                return generated;
            }
        } catch (Throwable ignored) {
        }
        return randomBid();
    }

    private static String randomBid() {
        String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        Random r = new Random();
        StringBuilder sb = new StringBuilder(11);
        for (int i = 0; i < 11; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    private static String filterVal(Map<String, String> filters, String key) {
        if (filters == null || key == null) return "";
        String v = filters.get(key);
        return v == null ? "" : v.trim();
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    private static String toHttps(String url) {
        if (url == null) return "";
        if (url.startsWith("http://")) return "https://" + url.substring(7);
        return url;
    }

    private static JsonObject obj(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static String str(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return "";
        return el.getAsString().trim();
    }

    private static int intVal(JsonObject parent, String key) {
        try {
            JsonElement el = parent.get(key);
            if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return 0;
            return el.getAsInt();
        } catch (Throwable ignored) {
            return 0;
        }
    }
}