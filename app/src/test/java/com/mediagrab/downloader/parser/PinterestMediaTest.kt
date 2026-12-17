package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinterestMediaTest {

    private val mp4 = "https://v1.pinimg.com/videos/iht/expMp4/e2/fa/b5/e2fab5788429df376819d6c54e66fdf5_720w.mp4"
    private val m3u8 = "https://v1.pinimg.com/videos/iht/hls/e2/fa/b5/e2fab5788429df376819d6c54e66fdf5.m3u8"
    private val thumb =
        "https://i.pinimg.com/videos/thumbnails/originals/e2/fa/b5/e2fab5788429df376819d6c54e66fdf5.0000000.jpg"
    private val coverImg = "https://i.pinimg.com/originals/59/34/b8/5934b8a24a53a3f2948e305ace521751.jpg"
    private val pageImg = "https://i.pinimg.com/originals/e4/57/d9/e457d93135301818313d11d143206561.jpg"

    private fun imgObj(url: String, w: Int = 1080, h: Int = 1920) =
        """{"url": "$url", "width": $w, "height": $h}"""

    private fun videoEntry(url: String) =
        """{"width": 1080, "height": 1920, "duration": 19067.0, "url": "$url", "thumbnail": "$thumb"}"""

    private fun parse(json: String) = PinterestParser.extractMedia(JSONObject(json))

    // 实测 pin 1005006473113198362：detailed 字段集下 video_list 为嵌套形态（外层请求画质 → 内层画质）
    @Test
    fun storyPin_nestedVideoList_extractsMp4AndSkipsCoverPhotos() {
        val json = """
            {
              "images": {"orig": ${imgObj(coverImg)}},
              "videos": null,
              "story_pin_data": {"pages": [{
                "image": {"images": {"originals": ${imgObj(pageImg)}}},
                "blocks": [{
                  "block_type": 3,
                  "type": "story_pin_video_block",
                  "video": {"video_list": {
                    "V_HLSV4": {"V_HLSV4": ${videoEntry(m3u8)}, "V_720P": ${videoEntry(mp4)}},
                    "V_720P": {"V_HLSV4": ${videoEntry(m3u8)}, "V_720P": ${videoEntry(mp4)}}
                  }}
                }]
              }]}
            }
        """.trimIndent()
        val m = parse(json)
        assertEquals(1, m.variants.size)
        assertEquals(mp4, m.variants[0].url)
        assertEquals("1080×1920", m.variants[0].quality)
        assertEquals(19067L, m.durationMs)
        assertTrue("视频页封面不当独立图片", m.photos.isEmpty())
        assertEquals(listOf(thumb), m.covers)
    }

    // 扁平形态（pidgets / unauth_react_main_pin 字段集）：block.video.video_list 直接是 画质 → 媒体
    @Test
    fun storyPin_flatVideoList_extractsMp4() {
        val json = """
            {
              "story_pin_data": {"pages": [{
                "image": {"images": {"originals": ${imgObj(pageImg)}}},
                "blocks": [{
                  "block_type": 3,
                  "video": {"video_list": {
                    "V_HLSV4": ${videoEntry(m3u8)},
                    "V_720P": ${videoEntry(mp4)}
                  }}
                }]
              }]}
            }
        """.trimIndent()
        val m = parse(json)
        assertEquals(1, m.variants.size)
        assertEquals(mp4, m.variants[0].url)
        assertTrue(m.photos.isEmpty())
    }

    // block.video 为空时，视频只在 block.video_data（嵌套 video_list）
    @Test
    fun storyPin_videoOnlyInVideoData_extractsMp4() {
        val json = """
            {
              "story_pin_data": {"pages": [{
                "blocks": [{
                  "block_type": 3,
                  "video_data": {"video_list": {
                    "V_HLSV4": {"V_720P": ${videoEntry(mp4)}}
                  }}
                }]
              }]}
            }
        """.trimIndent()
        val m = parse(json)
        assertEquals(1, m.variants.size)
        assertEquals(mp4, m.variants[0].url)
    }

    // 图片页（无视频）：page.image 是内容图，应保留
    @Test
    fun storyPin_imagePage_keepsPhoto() {
        val json = """
            {
              "images": {"orig": ${imgObj(coverImg)}},
              "story_pin_data": {"pages": [{
                "image": {"images": {"originals": ${imgObj(pageImg)}}},
                "blocks": []
              }]}
            }
        """.trimIndent()
        val m = parse(json)
        assertTrue(m.variants.isEmpty())
        assertEquals(listOf(pageImg), m.photos.map { it.url })
    }

    // 多页 Idea Pin：视频页 + 图片页 → 1 视频 + 1 图片，无封面重复
    @Test
    fun storyPin_mixedPages_videoPlusImage() {
        val json = """
            {
              "images": {"orig": ${imgObj(coverImg)}},
              "story_pin_data": {"pages": [
                {
                  "image": {"images": {"originals": ${imgObj(pageImg)}}},
                  "blocks": [{"block_type": 3, "video": {"video_list": {"V_720P": ${videoEntry(mp4)}}}}]
                },
                {
                  "image": {"images": {"originals": ${imgObj(pageImg)}}},
                  "blocks": []
                }
              ]}
            }
        """.trimIndent()
        val m = parse(json)
        assertEquals(1, m.variants.size)
        assertEquals(listOf(pageImg), m.photos.map { it.url })
    }

    // 普通图片 pin：images.orig 原图
    @Test
    fun imagePin_keepsOrigPhoto() {
        val json = """{"images": {"orig": ${imgObj(coverImg)}}}"""
        val m = parse(json)
        assertTrue(m.variants.isEmpty())
        assertEquals(listOf(coverImg), m.photos.map { it.url })
    }

    // 普通视频 pin：顶层 videos 拿到视频后，images.orig 只是封面，不当图片
    @Test
    fun videoPin_topLevelVideos_noCoverPhoto() {
        val json = """
            {
              "images": {"orig": ${imgObj(coverImg)}},
              "videos": {"video_list": {
                "V_HLSV4": {"V_720P": ${videoEntry(mp4)}}
              }}
            }
        """.trimIndent()
        val m = parse(json)
        assertEquals(1, m.variants.size)
        assertEquals(mp4, m.variants[0].url)
        assertTrue(m.photos.isEmpty())
    }
}
