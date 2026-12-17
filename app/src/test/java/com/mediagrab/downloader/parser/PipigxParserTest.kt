package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipigxParserTest {

    @Test fun linkMatchAndId() {
        assertTrue(PipigxParser.isPipigxLink("https://h5.ippzone.com/pp/post/904511279097"))
        assertTrue(PipigxParser.isPipigxLink("https://www.pipigx.com/pp/post/904511279097"))
        assertFalse(PipigxParser.isPipigxLink("https://example.com/pp/post/1"))
        assertEquals("904511279097", PipigxParser.extractPid("https://h5.ippzone.com/pp/post/904511279097"))
        assertEquals("904511279097", PipigxParser.extractPid("https://www.ippzone.com/pp/post/904511279097?from=share"))
        assertNull(PipigxParser.extractPid("https://www.ippzone.com/"))
    }

    @Test fun extractPostHandlesSuccessAndError() {
        val ok = PipigxParser.extractPost(JSONObject("""{"ret":1,"data":{"post":{"id":904511279097,"content":"x"}}}"""))
        assertEquals("x", ok.post?.optString("content"))
        assertEquals("", ok.error)

        val bad = PipigxParser.extractPost(JSONObject("""{"ret":-1,"msg":"该帖子不存在"}"""))
        assertNull(bad.post)
        assertEquals("该帖子不存在", bad.error)
    }

    @Test fun videoPostBuildsVariantsAndCover() {
        val post = JSONObject(
            """
            {"content":"前面的人游的慢，我这样超过，结果…","id":904511279097,
             "videos":{"2539942382":{"dur":10,"url":"http://video03.szsttkj.com/zyvqwz/v.mp4",
               "qualities":[{"resolution":540,"urls":[{"url":"http://video03.szsttkj.com/zyvqwz/v.mp4"}]}],
               "cover_urls":["http://bd-file.ippzone.com/img/frame/id/2539942382?w=540&delogo=0"]}},
             "imgs":[{"id":2539942382,"w":540,"h":960,"video":1,
               "urls":{"540":{"w":540,"h":960,"urls":["http://file.ippzone.com/img/frame/id/2539942382?w=540&delogo=0"]}}}]}
            """.trimIndent()
        )
        val m = PipigxParser.extractMedia(post)
        assertEquals(1, m.variants.size)
        assertEquals("540P", m.variants[0].quality)
        assertEquals("https://video03.szsttkj.com/zyvqwz/v.mp4", m.variants[0].url)
        assertEquals(10000L, m.durationMs)
        assertTrue(m.covers.any { it.startsWith("https://bd-file.ippzone.com/") })
        assertTrue(m.photos.isEmpty())
    }

    @Test fun imagePostBuildsPhotosFromUrlsMap() {
        val post = JSONObject(
            """
            {"content":"图文","imgs":[
              {"w":800,"h":1200,"video":0,"urls":{"540":{"urls":["http://bd-file.ippzone.com/img/view/id/1"]}}},
              {"w":800,"h":1200,"video":0,"urls":{"540_webp":{"urls":["http://file.ippzone.com/img/webp/id/2"]}}}
            ]}
            """.trimIndent()
        )
        val m = PipigxParser.extractMedia(post)
        assertTrue(m.variants.isEmpty())
        assertEquals(2, m.photos.size)
        assertEquals("https://bd-file.ippzone.com/img/view/id/1", m.photos[0].url)
        assertEquals("https://file.ippzone.com/img/webp/id/2", m.photos[1].url)
        assertEquals(800, m.photos[0].width)
    }
}
