package com.github.tvbox.osc.api;

import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.MovieSort;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class OfficialCategoryFeedTest {
    @Test
    public void buildsAllFiveAvailableOfficialCategoriesWithFilters() {
        List<MovieSort.SortData> categories = OfficialCategoryFeed.buildOfficialCategories(true);
        assertEquals(6, categories.size());
        assertEquals("my0", categories.get(0).id);
        assertEquals("电影", categories.get(1).name);
        assertEquals("电视剧", categories.get(2).name);
        assertEquals("综艺", categories.get(3).name);
        assertEquals("动漫", categories.get(4).name);
        assertEquals("纪录片", categories.get(5).name);
        for (int i = 1; i < categories.size(); i++) {
            assertTrue(categories.get(i).available);
            assertTrue(OfficialCategoryFeed.isOfficialCategory(categories.get(i)));
            assertEquals(4, categories.get(i).filters.size());
        }
    }

    @Test
    public void parsesDoubanAndDetectsRateLimit() {
        assertTrue(OfficialCategoryFeed.isDoubanBlockedResponse("{\"msg\":\"检测到有异常请求\"}"));
        assertNull(OfficialCategoryFeed.parseDouban("{\"msg\":\"blocked\"}", OfficialCategoryFeed.ID_MOVIE, 1));

        String json = "{\"data\":[{\"id\":\"123\",\"title\":\"沙丘2\",\"rate\":\"8.3\",\"cover\":\"http://img1.doubanio.com/a.jpg\"}]}";
        AbsXml res = OfficialCategoryFeed.parseDouban(json, OfficialCategoryFeed.ID_MOVIE, 1);
        assertNotNull(res);
        assertEquals(1, res.movie.videoList.size());
        assertEquals("沙丘2", res.movie.videoList.get(0).name);
        assertEquals("8.3", res.movie.videoList.get(0).note);
        assertEquals("https://img1.doubanio.com/a.jpg", res.movie.videoList.get(0).pic);
        assertEquals(1, res.movie.pagecount);
    }

    @Test
    public void parsesIqiyiAndBilibiliFallbackResponses() {
        String iqiyi = "{\"data\":{\"list\":[{\"albumId\":99,\"name\":\"云初令\",\"score\":0,\"latestOrder\":24,\"imageUrl\":\"http://pic.iqiyipic.com/a.jpg\"}]}}";
        AbsXml iqRes = OfficialCategoryFeed.parseIqiyi(iqiyi, OfficialCategoryFeed.ID_TV, 2);
        assertNotNull(iqRes);
        assertEquals("云初令", iqRes.movie.videoList.get(0).name);
        assertEquals("更新至24集", iqRes.movie.videoList.get(0).note);
        assertEquals("https://pic.iqiyipic.com/a.jpg", iqRes.movie.videoList.get(0).pic);

        String bili = "{\"code\":0,\"data\":{\"has_next\":1,\"list\":[{\"season_id\":41937,\"title\":\"守护解放西3\",\"score\":\"9.8\",\"index_show\":\"全10集\",\"cover\":\"http://i0.hdslb.com/b.png\"}]}}";
        AbsXml biRes = OfficialCategoryFeed.parseBilibili(bili, OfficialCategoryFeed.ID_DOC, 1);
        assertNotNull(biRes);
        assertEquals("守护解放西3", biRes.movie.videoList.get(0).name);
        assertEquals("9.8", biRes.movie.videoList.get(0).note);
        assertEquals("https://i0.hdslb.com/b.png", biRes.movie.videoList.get(0).pic);
        assertEquals(2, biRes.movie.pagecount);
    }

    @Test
    public void buildsOfficialUrlsWithFilterAndPageMapping() {
        Map<String, String> filters = new HashMap<>();
        filters.put("sort", "S");
        filters.put("countries", "日本");
        filters.put("year_range", "2025,2025");
        String dbUrl = OfficialCategoryFeed.buildDoubanUrl(OfficialCategoryFeed.ID_ANIME, 2, filters);
        assertTrue(dbUrl.contains("sort=S"));
        assertTrue(dbUrl.contains("start=20"));
        assertTrue(dbUrl.contains("countries="));
        assertTrue(dbUrl.contains("year_range=2025"));

        String iqUrl = OfficialCategoryFeed.buildIqiyiUrl(OfficialCategoryFeed.ID_ANIME, 2, filters);
        assertTrue(iqUrl.contains("channel_id=4"));
        assertTrue(iqUrl.contains("mode=8"));
        assertTrue(iqUrl.contains("page_id=2"));

        String biUrl = OfficialCategoryFeed.buildBilibiliUrl(OfficialCategoryFeed.ID_DOC, 3, filters);
        assertTrue(biUrl.contains("season_type=3"));
        assertTrue(biUrl.contains("order=4"));
        assertTrue(biUrl.contains("page=3"));
        assertFalse(OfficialCategoryFeed.isOfficialCategory(new MovieSort.SortData("1", "电影")));
    }
}