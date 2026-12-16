package com.xvideo.downloader.parser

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
        assertEquals(null, AcFunParser.extractAcfunId("https://example.com/x"))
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
