package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder
import java.util.Base64

class ToutiaoParserTest {

    @Test fun linkMatchAndId() {
        assertTrue(ToutiaoParser.isToutiaoLink("https://m.toutiao.com/video/7590214821405000235/"))
        assertTrue(ToutiaoParser.isToutiaoLink("https://www.ixigua.com/7590214821405000235"))
        assertTrue(ToutiaoParser.isToutiaoLink("https://m.toutiao.com/group/7647398276647453238/"))
        assertFalse(ToutiaoParser.isToutiaoLink("https://example.com/video/123"))
        assertTrue(ToutiaoParser.isXiguaLink("https://www.ixigua.com/7590214821405000235"))
        assertFalse(ToutiaoParser.isXiguaLink("https://m.toutiao.com/video/7590214821405000235/"))

        assertEquals("7590214821405000235", ToutiaoParser.extractItemId("https://m.toutiao.com/video/7590214821405000235/"))
        assertEquals("7590214821405000235", ToutiaoParser.extractItemId("https://www.ixigua.com/7590214821405000235"))
        assertEquals("7649683548529754666", ToutiaoParser.extractItemId("https://m.toutiao.com/a7649683548529754666/"))
    }

    @Test fun shortLinkResolvesToRedirectTarget() {
        // 分享短链本身无作品 ID，靠 302 Location 取
        assertNull(ToutiaoParser.extractItemId("https://m.toutiao.com/is/Ed41a4YZ5uU/"))
        val location = "https://m.toutiao.com/video/7719855017695461907/?app=news_article&share_token=x"
        assertEquals("7719855017695461907", ToutiaoParser.extractItemId(location))
    }

    @Test fun renderDataDecodesUrlEncodedJson() {
        val raw = """{"type":"","articleInfo":{"title":"测试标题","mediaUser":{"screenName":"作者"},"playAuthTokenV2":"","threadImageList":["https://p3-sign.toutiaoimg.com/a.jpg"],"videoDuration":25,"content":"<p>x</p>"}}"""
        val html = "<html><script id=\"RENDER_DATA\" type=\"application/json\">${URLEncoder.encode(raw, "UTF-8")}</script></html>"
        val root = ToutiaoParser.extractRenderData(html)
        assertNotNull(root)
        val meta = ToutiaoParser.extractMeta(root!!)!!
        assertEquals("测试标题", meta.title)
        assertEquals("作者", meta.author)
        assertEquals(25000L, meta.durationMs)
        assertEquals(listOf("https://p3-sign.toutiaoimg.com/a.jpg"), meta.photos.map { it.url })
        assertNull(ToutiaoParser.extractRenderData("<html>no</html>"))
    }

    @Test fun articleContentImagesBecomePhotos() {
        val ai = JSONObject(
            """{"title":"图文","content":"<p>a</p><img src=\"https://p3-sign.toutiaoimg.com/a.jpg\"><img src=\"https://p3-sign.toutiaoimg.com/b.jpg\"><img src=\"https://other.example/c.jpg\">","mediaUser":{"screenName":"x"}}"""
        )
        val photos = ToutiaoParser.extractPhotos(ai, null)
        assertEquals(
            listOf("https://p3-sign.toutiaoimg.com/a.jpg", "https://p3-sign.toutiaoimg.com/b.jpg"),
            photos.map { it.url },
        )
    }

    @Test fun threadBaseImagesFallback() {
        val ai = JSONObject("""{"title":"微头条"}""")
        val tb = JSONObject(
            """{"largeImageList":[{"url":"http://p3-sign.toutiaoimg.com/t1.jpg"},{"url":"http://p3-sign.toutiaoimg.com/t2.jpg"}]}"""
        )
        val photos = ToutiaoParser.extractPhotos(ai, tb)
        assertEquals(
            listOf("https://p3-sign.toutiaoimg.com/t1.jpg", "https://p3-sign.toutiaoimg.com/t2.jpg"),
            photos.map { it.url },
        )
    }

    @Test fun decodeTokenAndParseVod() {
        val token = Base64.getEncoder()
            .encodeToString("""{"GetPlayInfoToken":"Action=GetPlayInfo&Version=2019-03-15"}""".toByteArray())
        assertEquals("Action=GetPlayInfo&Version=2019-03-15", ToutiaoParser.decodePlayAuthToken(token))
        assertNull(ToutiaoParser.decodePlayAuthToken(""))

        val vod = JSONObject(
            """
            {"Result":{"Data":{"CoverUrl":"http://p3.toutiaoimg.com/c.jpg","PlayInfoList":[
              {"MainPlayUrl":"https://v26-cha.toutiaovod.com/720.mp4","Bitrate":986567,"Width":918,"Height":720,"Duration":25.567},
              {"MainPlayUrl":"https://v26-cha.toutiaovod.com/1080.mp4","Bitrate":1111843,"Width":1378,"Height":1080,"Duration":25.534}
            ]}}}
            """.trimIndent()
        )
        val m = ToutiaoParser.parseVodResponse(vod)
        assertEquals(2, m.variants.size)
        assertEquals("1080P", m.variants[0].quality)
        assertEquals("https://v26-cha.toutiaovod.com/1080.mp4", m.variants[0].url)
        assertEquals("720P", m.variants[1].quality)
        assertEquals("https://p3.toutiaoimg.com/c.jpg", m.cover)
        assertEquals(25567L, m.durationMs)
    }
}
