package com.github.tvbox.osc.api;

import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.bean.SiteBean;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CategorySourceFailoverTest {
    private static SiteBean site(String key, String name, int type, int searchable) {
        SiteBean b = new SiteBean();
        b.setKey(key);
        b.setName(name);
        b.setType(type);
        b.setSearchable(searchable);
        b.setApi("https://example.com/" + key);
        return b;
    }

    private static MovieSort.SortData sort(String sourceKey, String id, String name, boolean available) {
        MovieSort.SortData s = new MovieSort.SortData(id, name);
        s.sourceKey = sourceKey;
        s.available = available;
        return s;
    }

    @Test
    public void prioritizesCollectSitesSkipsPanSitesAndTriedKeys() {
        List<SiteBean> all = Arrays.asList(
                site("wogg", "玩偶哥哥┃4K", 3, 1),
                site("csp_normal", "普通影视", 3, 1),
                site("csp_fast", "文采┃秒播", 3, 1),
                site("ffzy", "非凡┃影视", 1, 1),
                site("lzi", "量子┃影视", 1, 1),
                site("hidden", "不可搜", 1, 0)
        );
        Set<String> tried = new HashSet<>(Collections.singletonList("ffzy"));
        List<SiteBean> ordered = CategorySourceFailover.orderedCandidates(all, tried);
        assertEquals(3, ordered.size());
        assertEquals("lzi", ordered.get(0).getKey());
        assertEquals("csp_fast", ordered.get(1).getKey());
        assertEquals("csp_normal", ordered.get(2).getKey());

        SiteBean nextHttp = CategorySourceFailover.nextHttpCollectCandidate(all, tried);
        assertNotNull(nextHttp);
        assertEquals("lzi", nextHttp.getKey());

        tried.add("lzi");
        assertNull(CategorySourceFailover.nextHttpCollectCandidate(all, tried));
    }

    @Test
    public void mergesOnlyMissingCategorySlotsWithoutOverwritingPrimary() {
        List<MovieSort.SortData> primary = Arrays.asList(
                sort("ffzy", "my0", "首页", true),
                sort("ffzy", "1", "电影", true),
                sort("ffzy", "2", "剧集", true),
                sort("ffzy", "", "短剧", false)
        );
        List<MovieSort.SortData> backup = Arrays.asList(
                sort("lzi", "my0", "首页", true),
                sort("lzi", "10", "电影", true),
                sort("lzi", "55", "短剧", true)
        );

        assertTrue(CategorySourceFailover.hasMissingCategory(primary));
        List<MovieSort.SortData> merged = CategorySourceFailover.mergeMissingCategories(primary, backup);
        assertEquals(4, merged.size());
        assertEquals("ffzy", merged.get(1).sourceKey);
        assertEquals("1", merged.get(1).id);
        assertEquals("lzi", merged.get(3).sourceKey);
        assertEquals("55", merged.get(3).id);
        assertTrue(merged.get(3).available);
        assertFalse(CategorySourceFailover.hasMissingCategory(merged));
    }

    @Test
    public void parsesCmsClassArrayForCrossSourceSupplement() {
        String json = "{\"class\":[{\"type_id\":1,\"type_name\":\"电影\"},{\"type_id\":\"42\",\"type_name\":\"短剧\"}]}";
        List<MovieSort.SortData> parsed = CategorySourceFailover.parseHttpCollectClasses(json, "bfzy");
        assertEquals(2, parsed.size());
        assertEquals("1", parsed.get(0).id);
        assertEquals("电影", parsed.get(0).name);
        assertEquals("bfzy", parsed.get(0).sourceKey);
        assertEquals("42", parsed.get(1).id);
        assertEquals("短剧", parsed.get(1).name);
        assertTrue(CategorySourceFailover.parseHttpCollectClasses("not-json", "bfzy").isEmpty());
    }
}