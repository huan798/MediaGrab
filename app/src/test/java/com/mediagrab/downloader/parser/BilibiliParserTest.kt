package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BilibiliParserTest {

    @Test fun dashVariant_prefersHighestQnAndAvcCodec() {
        val dash = JSONObject(
            """
            {"video":[
              {"id":32,"codecid":7,"baseUrl":"https://x/32.m4s","width":852,"height":480},
              {"id":80,"codecid":12,"baseUrl":"https://x/80h.m4s","width":1920,"height":1080},
              {"id":80,"codecid":7,"baseUrl":"https://x/80a.m4s","width":1920,"height":1080}
            ],"audio":[
              {"id":30216,"bandwidth":64000,"baseUrl":"https://x/a64.m4s"},
              {"id":30280,"bandwidth":192000,"baseUrl":"https://x/a192.m4s"}
            ]}
            """.trimIndent()
        )
        val v = BilibiliParser.dashVariant(dash)!!
        assertEquals("1080P 高清 DASH", v.quality)
        assertEquals("https://x/80a.m4s", v.url)
        assertEquals("https://x/a192.m4s", v.audioUrl)
        assertEquals(20_000_080, v.bitrate)
    }

    @Test fun dashVariant_pgcLowQualityLabels() {
        val d32 = JSONObject("""{"video":[{"id":32,"codecid":7,"baseUrl":"https://x/32.m4s"}],"audio":[]}""")
        assertEquals("480P 清晰 DASH", BilibiliParser.dashVariant(d32)!!.quality)
        val d16 = JSONObject("""{"video":[{"id":16,"codecid":7,"baseUrl":"https://x/16.m4s"}],"audio":[]}""")
        assertEquals("360P 流畅 DASH", BilibiliParser.dashVariant(d16)!!.quality)
    }

    @Test fun dashVariant_nullOrEmptyReturnsNull() {
        assertNull(BilibiliParser.dashVariant(null))
        assertNull(BilibiliParser.dashVariant(JSONObject("""{"video":[]}""")))
    }
}
