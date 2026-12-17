package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeiboParserTest {

    private val u = "https://m.weibo.cn/status/5339931342014513"

    @Test fun linkAndIdForms() {
        assertTrue(WeiboParser.isWeiboLink(u))
        assertEquals("5339931342014513", WeiboParser.extractWeiboId(u))
        assertEquals("5357208410000267", WeiboParser.extractWeiboId("https://m.weibo.cn/detail/5357208410000267"))
        assertEquals("5356869863344787", WeiboParser.extractWeiboId("https://m.weibo.cn/2/detail/5356869863344787"))
        assertEquals("RgKNo8s49", WeiboParser.extractWeiboId("https://weibo.com/3161347567/RgKNo8s49"))
        assertEquals("1034:633c288cc043d0ca7808030f1157da64", WeiboParser.extractWeiboId("https://video.weibo.com/show?fid=1034:633c288cc043d0ca7808030f1157da64"))
        assertEquals("1034:5339930738753551", WeiboParser.extractWeiboId("https://weibo.com/tv/show/1034:5339930738753551"))
        assertEquals("AX0CCdCG", WeiboParser.extractWeiboId("https://t.cn/AX0CCdCG"))
    }

    @Test fun videoShow_picksStreamsSorted() {
        val data = JSONObject(
            """
            {
              "text": "【视频】<a href=\"x\">标题</a><br/>第二行",
              "user": {"screen_name": "AKB48通讯社"},
              "page_info": {
                "type": "video",
                "page_title": "标题",
                "page_pic": {"url": "//i0.sinaimg.cn/cover.jpg"},
                "media_info": {"duration": 11.215, "stream_url_hd": "https://f.video.weibocdn.com/hd.mp4?x=1", "stream_url": "https://f.video.weibocdn.com/sd.mp4?x=1"},
                "urls": {"mp4_720p_mp4": "https://f.video.weibocdn.com/720.mp4?x=1", "mp4_hd_mp4": "https://f.video.weibocdn.com/hd2.mp4?x=1", "mp4_ld_mp4": "https://f.video.weibocdn.com/ld.mp4?x=1"}
              }
            }
            """.trimIndent()
        )
        val m = WeiboParser.extractMedia(data)
        assertEquals(4, m.variants.size)
        assertEquals("720P", m.variants[0].quality)
        assertEquals("https://f.video.weibocdn.com/720.mp4?x=1", m.variants[0].url)
        assertEquals(11215L, m.durationMs)
        assertEquals(listOf("https://i0.sinaimg.cn/cover.jpg"), m.covers)
        assertTrue(m.photos.isEmpty())
        assertEquals("【视频】标题\n第二行", WeiboParser.cleanText(data.optString("text")))
    }

    @Test fun componentUrls_addHigherVariants() {
        val data = JSONObject("""{"page_info":{"type":"video","urls":{"mp4_720p_mp4":"https://cdn/720.mp4"}}}""")
        val playinfo = JSONObject("""{"urls":{"高清 1080P":"https://cdn/1080.mp4","高清 720P":"https://cdn/720b.mp4","标清 480P":"https://cdn/480.mp4"},"duration_time":62.9,"cover_image":"http://i0/cover.jpg"}""")
        val m = WeiboParser.extractMedia(data, playinfo)
        assertEquals("1080P", m.variants[0].quality)
        assertEquals("https://cdn/1080.mp4", m.variants[0].url)
        assertTrue(m.variants.any { it.quality == "480P" })
        assertEquals(62900L, m.durationMs)
    }

    @Test fun realShape_dedupesByUrlAndTemplateScoresShortSide() {
        val b = "https://f.video.weibocdn.com/b.mp4?label=mp4_hd&template=540x960.24.0"
        val data = JSONObject(
            """
            {
              "page_info": {
                "type": "video",
                "media_info": {"stream_url_hd": "$b", "stream_url": "$b"},
                "urls": {
                  "mp4_720p_mp4": "https://f.video.weibocdn.com/a.mp4?label=mp4_720p&template=720x1280.24.0",
                  "mp4_hd_mp4": "$b",
                  "mp4_ld_mp4": "$b"
                }
              }
            }
            """.trimIndent()
        )
        val m = WeiboParser.extractMedia(data)
        assertEquals(2, m.variants.size)
        assertEquals("720P", m.variants[0].quality)
        assertEquals("https://f.video.weibocdn.com/a.mp4?label=mp4_720p&template=720x1280.24.0", m.variants[0].url)
        assertEquals("HD", m.variants[1].quality)
        assertEquals(b, m.variants[1].url)
        assertTrue(m.variants.none { it.quality == "LD" || it.quality == "SD" })
    }

    @Test fun album_picsAndPicInfosDedup() {
        val data = JSONObject(
            """
            {
              "pics": [{"large": {"url": "https://wx1.sinaimg.cn/large/a.jpg", "geo": {"width": 1080, "height": 1440}}}],
              "pic_infos": {
                "p1": {"large": {"url": "https://wx1.sinaimg.cn/large/a.jpg", "geo": {"width": 1080, "height": 1440}}},
                "p2": {"large": {"url": "https://wx2.sinaimg.cn/large/b.jpg"}}
              }
            }
            """.trimIndent()
        )
        val m = WeiboParser.extractMedia(data)
        assertEquals(listOf("https://wx1.sinaimg.cn/large/a.jpg", "https://wx2.sinaimg.cn/large/b.jpg"), m.photos.map { it.url })
        assertEquals(1080, m.photos[0].width)
        assertTrue(m.variants.isEmpty())
    }
}
