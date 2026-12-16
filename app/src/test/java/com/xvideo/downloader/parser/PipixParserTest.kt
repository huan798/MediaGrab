package com.xvideo.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class PipixParserTest {

    @Test fun linkMatchAndId() {
        assertTrue(PipixParser.isPipixLink("https://h5.pipix.com/item/7497609388727736627?app_id=1319"))
        assertTrue(PipixParser.isPipixLink("https://h5.pipix.com/s/VkcsqDMwf5g/"))
        assertFalse(PipixParser.isPipixLink("https://example.com/item/1"))
        assertEquals(
            "7497609388727736627",
            PipixParser.extractItemId("https://h5.pipix.com/item/7497609388727736627?app_id=1319"),
        )
        assertEquals(
            "7497609388727736627",
            PipixParser.extractItemId("https://h5.pipix.com/ppx/item/7497609388727736627"),
        )
        assertNull(PipixParser.extractItemId("https://h5.pipix.com/s/VkcsqDMwf5g/"))
    }

    @Test fun renderDataAndVideoMedia() {
        val raw = """
            {"ppxItemDetail":{"item":{
              "content":"DNF获得深渊史诗光环和深渊票",
              "author":{"name":"DNF龙骑士"},
              "cover":{"url_list":[{"url":"https://p9-ppx-sign.byteimg.com/cover.jpg"}]},
              "video":{"duration":18.567,"video_width":720,"video_height":1280,
                "video_high":null,
                "video_download":{"width":720,"height":1280,
                  "url_list":[{"url":"https://v26-cdn-tos.ppxvod.com/video/v.mp4?a=1319"}]}}
            }}}
        """.trimIndent()
        val html = "<script id=\"RENDER_DATA\" type=\"application/json\">${URLEncoder.encode(raw, "UTF-8")}</script>"
        val root = PipixParser.extractRenderData(html)
        assertNotNull(root)
        val m = PipixParser.extractMediaFromRender(root!!)!!
        assertEquals(1, m.variants.size)
        assertEquals("720P", m.variants[0].quality)
        assertEquals(720 * 1280, m.variants[0].bitrate)
        assertEquals("https://v26-cdn-tos.ppxvod.com/video/v.mp4?a=1319", m.variants[0].url)
        assertEquals(18567L, m.durationMs)
        assertEquals(listOf("https://p9-ppx-sign.byteimg.com/cover.jpg"), m.covers)
        assertTrue(m.photos.isEmpty())
    }

    @Test fun imageItemBecomesPhotos() {
        val item = JSONObject(
            """
            {"content":"图","images":[
              {"width":1080,"height":1440,"url_list":[{"url":"https://p3-ppx-sign.byteimg.com/a.jpg"}]},
              {"width":1080,"height":1440,"url_list":[{"url":"https://p3-ppx-sign.byteimg.com/b.jpg"}]}
            ]}
            """.trimIndent()
        )
        val m = PipixParser.extractMedia(item)
        assertTrue(m.variants.isEmpty())
        assertEquals(2, m.photos.size)
        assertEquals("https://p3-ppx-sign.byteimg.com/a.jpg", m.photos[0].url)
    }
}
