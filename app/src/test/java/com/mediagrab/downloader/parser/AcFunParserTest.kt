package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcFunParserTest {

    private val sampleInfo = JSONObject(
        """
        {
          "title": "听说…穿旗袍的女子都很香",
          "description": "desc",
          "coverUrl": "https://tx-free-imgs.acfun.cn/cover.jpeg",
          "dougaId": "47125398",
          "durationMillis": 82014,
          "user": {"id": "72127948", "name": "小师妹下山咯"},
          "currentVideoInfo": {
            "durationMillis": 82014,
            "ksPlayJson": "{\"adaptationSet\":[{\"representation\":[{\"qualityLabel\":\"1080P\",\"qualityType\":\"1080p\",\"width\":1920,\"height\":1080,\"url\":\"https://tx-safety-video.acfun.cn/1080.m3u8?pkey=1\"},{\"qualityLabel\":\"720P\",\"qualityType\":\"720p\",\"width\":1280,\"height\":720,\"url\":\"https://tx-safety-video.acfun.cn/720.m3u8?pkey=1\"},{\"qualityLabel\":\"360P\",\"qualityType\":\"360p\",\"width\":640,\"height\":360,\"url\":\"https://tx-safety-video.acfun.cn/360.m3u8?pkey=1\"}]}]}"
          }
        }
        """.trimIndent()
    )

    @Test fun linkAndIdForms() {
        assertTrue(AcFunParser.isAcFunLink("https://www.acfun.cn/v/ac47125398"))
        assertEquals("47125398", AcFunParser.extractAcfunId("https://www.acfun.cn/v/ac47125398"))
        assertEquals("47125398", AcFunParser.extractAcfunId("https://m.acfun.cn/v/?ac=47125398"))
        assertEquals("aa6000617", AcFunParser.extractAcfunId("https://www.acfun.cn/bangumi/aa6000617"))
        assertEquals("aa6000617_36188_2129599", AcFunParser.extractAcfunId("https://www.acfun.cn/bangumi/aa6000617_36188_2129599"))
        assertEquals("aa6148007_0_2203947", AcFunParser.extractAcfunId("https://m.acfun.cn/v/?ab=6148007_2203947&contentType=0&sid=c2be56662d1974c6"))
        assertEquals("48476652", AcFunParser.extractAcfunId("https://www.acfun.cn/a/ac48476652"))
        assertEquals(null, AcFunParser.extractAcfunId("https://example.com/x"))
    }

    @Test fun bangumiPage_usesPageInfoAnchor() {
        // 番剧页锚点是 window.pageInfo = window.bangumiData = {...}（前面还有 window.videoInfo 的 JS 引用干扰）
        val html = "<script>var x = window.videoInfo ? 1 : 0;</script>" +
            "<script>window.pageInfo = window.bangumiData = {\"bangumiTitle\":\"冰上的尤里\",\"episodeName\":\"第1集\"," +
            "\"bangumiCoverImageV\":\"https://imgs.aixifan.com/cover.jpg?imageView2/1/w/135/h/184\"," +
            "\"currentVideoInfo\":{\"durationMillis\":1410000,\"ksPlayJson\":\"{\\\"adaptationSet\\\":[{\\\"representation\\\":[{\\\"qualityLabel\\\":\\\"1080P\\\",\\\"height\\\":1080,\\\"url\\\":\\\"https://tx-safety-video.acfun.cn/bgm.m3u8?pkey=1\\\"}]}]}\"}}</script>"
        val info = AcFunParser.extractVideoInfo(html)
        assertNotNull(info)
        assertEquals("冰上的尤里", info!!.optString("bangumiTitle"))
        val m = AcFunParser.extractMedia(info)
        assertEquals(1, m.variants.size)
        assertEquals("https://tx-safety-video.acfun.cn/bgm.m3u8?pkey=1", m.variants[0].url)
        assertTrue(m.variants[0].isHls)
        assertEquals(listOf("https://imgs.aixifan.com/cover.jpg"), m.covers)
        assertEquals(1410000L, m.durationMs)
    }

    @Test fun article_parsesImagesFromParts() {
        val html = "<script>window.articleInfo = {\"articleId\":\"48476652\",\"title\":\"【2026AcFun19周年庆活动】\",\"coverUrl\":\"https://tx-free-imgs.acfun.cn/cover.jpeg?imageslim\"," +
            "\"user\":{\"name\":\"AcFun活动\"},\"parts\":[{\"title\":\"part 1\",\"content\":\"<p>看图</p><img src=\\\"https://imgs.aixifan.com/newUpload/a.jpeg\\\"><img src='https://imgs.aixifan.com/newUpload/b.png'><img src=\\\"https://imgs.aixifan.com/newUpload/a.jpeg\\\">\"}]}</script>"
        val info = AcFunParser.extractArticleInfo(html)
        assertNotNull(info)
        val photos = AcFunParser.extractArticlePhotos(info!!)
        assertEquals(listOf("https://imgs.aixifan.com/newUpload/a.jpeg", "https://imgs.aixifan.com/newUpload/b.png"), photos.map { it.url })
        assertEquals("https://tx-free-imgs.acfun.cn/cover.jpeg", info.optString("coverUrl").substringBefore('?'))
    }

    @Test fun videoPage_isNotMistakenForArticle() {
        val html = "<script>window.pageInfo = window.videoInfo = {\"title\":\"t\",\"currentVideoInfo\":{}}</script>"
        assertEquals(null, AcFunParser.extractArticleInfo(html))
    }

    @Test fun extractVideoInfoFromHtml() {
        val html = "<html><script>window.pageInfo = window.videoInfo = {\"title\":\"t\",\"currentVideoInfo\":{}}</script></html>"
        val info = AcFunParser.extractVideoInfo(html)
        assertNotNull(info)
        assertEquals("t", info!!.optString("title"))
        assertEquals(null, AcFunParser.extractVideoInfo("<html>nothing</html>"))
    }

    @Test fun media_allHlsVariantsSorted() {
        val m = AcFunParser.extractMedia(sampleInfo)
        assertEquals(3, m.variants.size)
        assertEquals("1080P", m.variants[0].quality)
        assertEquals("https://tx-safety-video.acfun.cn/1080.m3u8?pkey=1", m.variants[0].url)
        assertTrue(m.variants.all { it.isHls })
        assertEquals("360P", m.variants[2].quality)
        assertEquals(82014L, m.durationMs)
        assertEquals(listOf("https://tx-free-imgs.acfun.cn/cover.jpeg"), m.covers)
    }

    @Test fun ksPlayJsonAsObjectAlsoWorks() {
        val info = JSONObject("""{"currentVideoInfo":{"ksPlayJson":{"adaptationSet":[{"representation":[{"qualityLabel":"720P","height":720,"url":"https://x/720.m3u8"}]}]}}}""")
        val m = AcFunParser.extractMedia(info)
        assertEquals(1, m.variants.size)
        assertEquals("https://x/720.m3u8", m.variants[0].url)
    }
}
