package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZuiyouParserTest {

    @Test fun linkMatchAndId() {
        assertTrue(ZuiyouParser.isZuiyouLink("https://share.izuiyou.com/detail/429070190"))
        assertTrue(ZuiyouParser.isZuiyouLink("https://share.xiaochuankeji.cn/hybrid/share/post?pid=429070190"))
        assertFalse(ZuiyouParser.isZuiyouLink("https://example.com/detail/1"))
        assertEquals("429070190", ZuiyouParser.extractPostId("https://share.izuiyou.com/detail/429070190"))
        assertEquals(
            "429070190",
            ZuiyouParser.extractPostId("https://share.xiaochuankeji.cn/hybrid/share/post?pid=429070190"),
        )
        assertNull(ZuiyouParser.extractPostId("https://www.izuiyou.com/"))
    }

    @Test fun shortShareLinkResolvesViaRedirect() {
        assertTrue(ZuiyouParser.isZuiyouLink("https://s.izuiyou.com/s/25j7i"))
        assertNull(ZuiyouParser.extractPostId("https://s.izuiyou.com/s/25j7i"))
        val loc = "https://share.xiaochuankeji.cn/hybrid/share/post?pid=422303492&vid=2538951898&zy_to=applink"
        assertEquals("422303492", ZuiyouParser.extractPostId(loc))
    }

    @Test fun videoPostBuildsVariantsAndCover() {
        val post = JSONObject(
            """
            {"content":"戏曲人有自己的解压小视频","member":{"name":"主角死活不急观众"},
             "videos":{"2553098194":{"dur":74,"url":"http://web-v01.izuiyou.com/zyvqwz/v.mp4?auth_key=1"}},
             "imgs":[{"id":2553098194,"w":540,"h":960,"video":1,
                      "urls":{"origin":{"urls":["http://web-f01.izuiyou.com/img/view/id/2553098194/sz/src"]}}}]}
            """.trimIndent()
        )
        val m = ZuiyouParser.extractMedia(post)
        assertEquals(1, m.variants.size)
        assertEquals("原画", m.variants[0].quality)
        assertEquals("https://web-v01.izuiyou.com/zyvqwz/v.mp4?auth_key=1", m.variants[0].url)
        assertEquals(74000L, m.durationMs)
        assertEquals(listOf("https://web-f01.izuiyou.com/img/view/id/2553098194/sz/src"), m.covers)
        assertTrue(m.photos.isEmpty())
    }

    @Test fun imagePostBuildsPhotos() {
        val post = JSONObject(
            """
            {"content":"外国新闻就是好看","member":{"name":"戏卿欢"},
             "imgs":[
               {"id":2553157224,"w":886,"h":1920,"urls":{"origin":{"urls":["http://web-f01.izuiyou.com/img/view/id/2553157224/sz/src"]}}},
               {"id":2553157225,"w":886,"h":1920,"urls":{"360":{"urls":["http://web-f01.izuiyou.com/img/view/id/2553157225/sz/360"]}}}
             ]}
            """.trimIndent()
        )
        val m = ZuiyouParser.extractMedia(post)
        assertTrue(m.variants.isEmpty())
        assertEquals(2, m.photos.size)
        assertEquals("https://web-f01.izuiyou.com/img/view/id/2553157224/sz/src", m.photos[0].url)
        assertEquals(886, m.photos[0].width)
        assertEquals(1920, m.photos[0].height)
        assertEquals("https://web-f01.izuiyou.com/img/view/id/2553157225/sz/360", m.photos[1].url)
    }

    @Test fun stateFailureAndPostDetail() {
        val badHtml = """<script id="appState">window.APP_INITIAL_STATE={"sharePost":{"postDetail":{},"postFailure":{"ret":-18,"msg":"帖子不存在"}}}</script>"""
        val bad = ZuiyouParser.extractPost(badHtml)
        assertNull(bad.post)
        assertEquals("帖子不存在", bad.error)

        val okHtml = """<script id="appState">window.APP_INITIAL_STATE={"sharePost":{"postDetail":{"post":{"id":1,"content":"x"}},"postFailure":{}}}</script>"""
        val ok = ZuiyouParser.extractPost(okHtml)
        assertEquals("x", ok.post?.optString("content"))

        val missing = ZuiyouParser.extractPost("<html>no data</html>")
        assertNull(missing.post)
        assertTrue(missing.error.isNotBlank())
    }
}
