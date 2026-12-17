package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeishiParserTest {

    @Test fun linkMatchAndFeedId() {
        assertTrue(WeishiParser.isWeishiLink("https://weishi.qq.com/webshare/7QuyePbfa1RWA2qqe"))
        assertTrue(WeishiParser.isWeishiLink("https://m.weishi.qq.com/vise/share/index.html?id=88kOYeIBu1XBzZHmu"))
        assertFalse(WeishiParser.isWeishiLink("https://example.com/webshare/abc"))
        assertEquals("7QuyePbfa1RWA2qqe", WeishiParser.extractFeedId("https://weishi.qq.com/webshare/7QuyePbfa1RWA2qqe"))
        assertEquals(
            "88kOYeIBu1XBzZHmu",
            WeishiParser.extractFeedId("https://m.weishi.qq.com/vise/share/index.html?id=88kOYeIBu1XBzZHmu"),
        )
        assertEquals(
            "7QuyePbfa1RWA2qqe",
            WeishiParser.extractFeedId("https://h5.weishi.qq.com/weishi/feed/7QuyePbfa1RWA2qqe"),
        )
        assertNull(WeishiParser.extractFeedId("https://weishi.qq.com/"))
    }

    @Test fun videoShortLinkRecognition() {
        assertTrue(WeishiParser.isWeishiLink("https://video.weishi.qq.com/dTDBo0XA"))
        assertNull(WeishiParser.extractFeedId("https://video.weishi.qq.com/dTDBo0XA"))
        val loc = "https://isee.weishi.qq.com/ws/app-pages/share/index.html?wxplay=1&id=7btQpTPD81XoNxWcg&dramaid=dEZWZD5Zk0eGHmoy"
        assertEquals("7btQpTPD81XoNxWcg", WeishiParser.extractFeedId(loc))
    }

    @Test fun qualityLabelUsesShortSide() {
        assertEquals("480P", WeishiParser.qualityLabel(486, 864))
        assertEquals("720P", WeishiParser.qualityLabel(720, 1280))
        assertEquals("720P", WeishiParser.qualityLabel(1280, 720))
        assertEquals("1080P", WeishiParser.qualityLabel(1080, 1920))
        assertEquals("原画", WeishiParser.qualityLabel(0, 0))
    }

    @Test fun mediaDedupesSpecsPrefersH264() {
        val feed = JSONObject(
            """
            {"feed_desc":"居家瘦肚子","poster":{"nick":"玲姐姐谈养生"},
             "video":{"duration":18000,"width":1080,"height":1920},
             "video_cover":{"static_cover":{"url":"https://xp.qpic.cn/oscar_pic/cover"}},
             "video_spec_urls":{
               "1":{"url":"http://q.weishi.qq.com/a.f622.mp4?dis_k=1","width":486,"height":864,"size":"1026783","videoQuality":1,"videoCoding":1},
               "21":{"url":"http://q.weishi.qq.com/a.f632.mp4?dis_k=2","width":720,"height":1280,"size":"1644130","videoQuality":2,"videoCoding":1},
               "45":{"url":"http://q.weishi.qq.com/a.f2063.mp4?dis_k=3","width":720,"height":1280,"size":"1319341","videoQuality":2,"videoCoding":2},
               "5":{"url":"http://q.weishi.qq.com/a.f61.mp4?dis_k=4","width":720,"height":1280,"size":"1246814","videoQuality":3,"videoCoding":2}
             }}
            """.trimIndent()
        )
        val m = WeishiParser.extractMedia(feed)
        assertEquals(2, m.variants.size)
        assertEquals("720P", m.variants[0].quality)
        assertEquals("https://q.weishi.qq.com/a.f632.mp4?dis_k=2", m.variants[0].url)
        assertEquals("480P", m.variants[1].quality)
        assertEquals("https://q.weishi.qq.com/a.f622.mp4?dis_k=1", m.variants[1].url)
        assertEquals(18000L, m.durationMs)
        assertEquals(listOf("https://xp.qpic.cn/oscar_pic/cover"), m.covers)
    }

    @Test fun mediaFallsBackToVideoUrl() {
        val feed = JSONObject(
            """
            {"feed_desc":"x","video":{"duration":5000,"width":720,"height":1280},
             "video_url":"http://q.weishi.qq.com/fallback.mp4?x=1","video_spec_urls":{}}
            """.trimIndent()
        )
        val m = WeishiParser.extractMedia(feed)
        assertEquals(1, m.variants.size)
        assertEquals("720P", m.variants[0].quality)
        assertEquals("https://q.weishi.qq.com/fallback.mp4?x=1", m.variants[0].url)
    }
}
