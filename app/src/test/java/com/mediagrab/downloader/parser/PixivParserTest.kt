package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixivParserTest {

    @Test fun linkMatchAndId() {
        assertTrue(PixivParser.isPixivLink("https://www.pixiv.net/artworks/153222738"))
        assertFalse(PixivParser.isPixivLink("https://example.com/artworks/1"))
        assertEquals("153222738", PixivParser.extractIllustId("https://www.pixiv.net/artworks/153222738"))
        assertEquals("153222738", PixivParser.extractIllustId("https://www.pixiv.net/en/artworks/153222738?lang=zh"))
        assertEquals("153209280", PixivParser.extractIllustId("https://www.pixiv.net/i/153209280"))
        assertEquals("12345", PixivParser.extractIllustId("https://www.pixiv.net/member_illust.php?mode=medium&illust_id=12345"))
    }

    @Test fun extractPagesAllOriginals() {
        val pages = JSONObject(
            """
            {"error":false,"body":[
              {"urls":{"original":"https://i.pximg.net/img-original/img/2026/12/14/11/04/50/153222738_p0.png","regular":"https://i.pximg.net/regular0.jpg"},"width":1886,"height":1335},
              {"urls":{"original":"https://i.pximg.net/img-original/img/2026/12/14/11/04/50/153222738_p1.png"},"width":1886,"height":1335}
            ]}
            """.trimIndent()
        )
        val photos = PixivParser.extractPages(pages)
        assertEquals(2, photos.size)
        assertEquals("https://i.pximg.net/img-original/img/2026/12/14/11/04/50/153222738_p0.png", photos[0].url)
        assertEquals(1886, photos[0].width)
        assertEquals("https://i.pximg.net/img-original/img/2026/12/14/11/04/50/153222738_p1.png", photos[1].url)
        assertTrue(PixivParser.extractPages(JSONObject("""{"error":true,"message":"x"}""")).isEmpty())
    }

    @Test fun errorMessageMapping() {
        assertTrue(PixivParser.pixivErrorMessage("").contains("公开作品"))
        assertTrue(PixivParser.pixivErrorMessage("ログインが必要です").contains("登录"))
        assertTrue(PixivParser.pixivErrorMessage("Please login to view").contains("登录"))
        assertEquals("Pixiv：作品がありません", PixivParser.pixivErrorMessage("作品がありません"))
    }
}
