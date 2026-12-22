package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.server.ControlManager;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lcstudio.commonsurport.L;
import com.lcstudio.commonsurport.util.NullUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public class DefaultConfig {

    /** 固定显示名称与顺序；使用片源真实分类 ID，缺失的类型保留占位。 */
    private static final String[][] FIXED_SORT = {
            {"电影", "剧情片", "动作片", "喜剧片", "爱情片", "电影", "影片"},
            {"电视剧", "国产剧", "内地剧", "连续剧", "电视剧", "剧集", "剧场", "电视"},
            {"综艺", "大陆综艺", "综艺", "娱乐", "真人秀"},
            {"动漫", "国产动漫", "中国动漫", "动漫", "动画", "番剧", "国漫", "日漫"},
            {"纪录片", "记录片", "纪录片", "纪录", "纪实", "探索"}
    };

    /**
     * 内置补充的主流采集源：{key, 显示名, api}
     * 配置文件里正规采集站只有 1 个，其余多是盘搜类站点，分类页点进去基本是网盘资源；
     * 这几个源为 CMS 采集接口（实测内容量 11 万～16 万条、当天有更新、支持关键词搜索），
     * 作为分类页与聚合搜索的优选源。
     */
    public static final String[][] EXTRA_SITES = {
            {"ffzy", "非凡┃影视", "https://cj.ffzyapi.com/api.php/provide/vod/"},
            {"lzi", "量子┃影视", "https://cj.lziapi.com/api.php/provide/vod/"},
            {"bfzy", "暴风┃影视", "https://bfzyapi.com/api.php/provide/vod/"},
            {"jszy", "极速┃影视", "https://jszyapi.com/api.php/provide/vod/"},
    };

    /**
     * 搜索源默认优先级：名字命中关键词的源排在默认顺序最前，数组顺序即优先级（越靠前越高）。
     * 默认 粉猪 > 文采/文才 > 非凡 > 量子 > 其余源（不同配置接口对“文采/文才”写法不同，两者同属第二梯队）。
     * 仅在用户没有自定义过搜索源顺序时生效（搜索源管理里重新勾选过则以用户顺序为准）。
     */
    public static final String[] SEARCH_SITE_PRIORITY = {"粉猪", "文采", "文才", "非凡", "量子"};

    public static List<MovieSort.SortData> adjustSort(String sourceKey, List<MovieSort.SortData> list, boolean withMy) {
        List<MovieSort.SortData> sortList = new ArrayList<>();
        List<MovieSort.SortData> pool = new ArrayList<>();
        if (list != null) {
            for (MovieSort.SortData sortData : list) {
                if (sortData == null || !sortData.available || sortData.id == null || sortData.id.isEmpty()) continue;
                pool.add(sortData);
            }
        }
        for (int slot = 0; slot < FIXED_SORT.length; slot++) {
            String[] rule = FIXED_SORT[slot];
            MovieSort.SortData hit = null;
            for (int alias = 1; alias < rule.length && hit == null; alias++) {
                for (int pass = 0; pass < 2 && hit == null; pass++) {
                    for (MovieSort.SortData raw : pool) {
                        if (raw.name == null) continue;
                        String name = raw.name.replaceAll("\\s+", "");
                        if (name.contains("伦理")) continue;
                        if (slot == 0 && (name.contains("动漫") || name.contains("动画")
                                || name.contains("纪录") || name.contains("记录"))) continue;
                        if (pass == 0 ? name.equals(rule[alias]) : name.contains(rule[alias])) {
                            hit = raw;
                            break;
                        }
                    }
                }
            }
            MovieSort.SortData category = new MovieSort.SortData(
                    "unavailable:" + slot, rule[0]);
            category.sourceKey = sourceKey;
            category.available = hit != null;
            if (category.available) {
                category.id = hit.id;
                if (hit.filters != null) category.filters = new ArrayList<>(hit.filters);
                if (hit.filterSelect != null) category.filterSelect.putAll(hit.filterSelect);
                pool.remove(hit);
            }
            sortList.add(category);
        }
        if (withMy) {
            sortList.add(0, new MovieSort.SortData("my0", "首页"));
        }
        return sortList;
    }

    private static final Pattern snifferMatch = Pattern.compile("http((?!http).){26,}?\\.(m3u8|mp4)\\?.*|http((?!http).){26,}\\.(m3u8|mp4)|http((?!http).){26,}?/m3u8\\?pt=m3u8.*|http((?!http).)*?default\\.ixigua\\.com/.*|http((?!http).)*?cdn-tos[^\\?]*|http((?!http).)*?/obj/tos[^\\?]*|http.*?/player/m3u8play\\.php\\?url=.*|http.*?/player/.*?[pP]lay\\.php\\?url=.*|http.*?/playlist/m3u8/\\?vid=.*|http.*?\\.php\\?type=m3u8&.*|http.*?/download.aspx\\?.*|http.*?/api/up_api.php\\?.*|https.*?\\.66yk\\.cn.*|http((?!http).)*?netease\\.com/file/.*");
    public static boolean isVideoFormat(String url) {
        if (url.contains("=http") || url.contains("=https") || url.contains("=https%3a%2f") || url.contains("=http%3a%2f")) {
            return false;
        }
        if (snifferMatch.matcher(url).find()) {
            L.d("snifferMatch.matcher(url).find()");
            if (url.contains("cdn-tos") && (url.contains(".js") || url.contains(".css"))) {
                return false;
            }
            return true;
        }
        return false;
    }

    public static boolean isVideoFormat2(String url) {
        if (url.startsWith("http") && url.endsWith("m3u8")) {
            return true;
        }
        if (url.startsWith("http") && url.endsWith("mp4")) {
            return true;
        }
        return false;
    }


    public static String safeJsonString(JsonObject obj, String key, String defaultVal) {
        try {
            if (obj.has(key))
                return obj.getAsJsonPrimitive(key).getAsString().trim();
            else
                return defaultVal;
        } catch (Throwable th) {
        }
        return defaultVal;
    }

    /**
     * 解析站点或解析器的 ext 字段：同时兼容字符串、JSON 对象（如 {"Cloud-drive":"tvfan/Cloud-drive.txt"}、
     * {"config":"AppV7Fz"}）与 JSON 数组，避免非基本类型被 safeJsonString 静默丢成空串。
     */
    public static String safeJsonExt(JsonObject obj, String key) {
        try {
            if (obj == null || !obj.has(key)) return "";
            JsonElement el = obj.get(key);
            if (el == null || el.isJsonNull()) return "";
            if (el.isJsonPrimitive()) return el.getAsString().trim();
            if (el.isJsonObject() || el.isJsonArray()) return el.toString();
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static int safeJsonInt(JsonObject obj, String key, int defaultVal) {
        try {
            if (obj.has(key))
                return obj.getAsJsonPrimitive(key).getAsInt();
            else
                return defaultVal;
        } catch (Throwable th) {
        }
        return defaultVal;
    }

    public static ArrayList<String> safeJsonStringList(JsonObject obj, String key) {
        ArrayList<String> result = new ArrayList<>();
        try {
            if (obj.has(key)) {
                if (obj.get(key).isJsonObject()) {
                    result.add(obj.get(key).getAsString());
                } else {
                    for (JsonElement opt : obj.getAsJsonArray(key)) {
                        result.add(opt.getAsString());
                    }
                }
            }
        } catch (Throwable th) {
        }
        return result;
    }

    public static String checkReplaceProxy(String urlOri) {
        if (urlOri.startsWith("proxy://"))
            return urlOri.replace("proxy://", ControlManager.get().getAddress(true) + "proxy?");
        return urlOri;
    }

}
