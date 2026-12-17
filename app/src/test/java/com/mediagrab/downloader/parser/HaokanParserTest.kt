package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaokanParserTest {

    @Test fun linkMatchAndVid() {
        assertTrue(HaokanParser.isHaokanLink("https://haokan.baidu.com/v?vid=10462569189601541782"))
        assertFalse(HaokanParser.isHaokanLink("https://www.baidu.com/"))
        assertEquals(
            "10462569189601541782",
            HaokanParser.extractVid("https://haokan.baidu.com/v?vid=10462569189601541782&pd=1"),
        )
        assertNull(HaokanParser.extractVid("https://haokan.baidu.com/"))
    }

    @Test fun shortShareLinkRecognition() {
        assertTrue(HaokanParser.isHaokanLink("https://mr.baidu.com/r/27Suoys2KIM?f=cp&u=x"))
        assertNull(HaokanParser.extractVid("https://mr.baidu.com/r/27Suoys2KIM?f=cp&u=x"))
        assertEquals(
            "6143471484753504587",
            HaokanParser.extractVid("https://haokan.baidu.com/v?vid=6143471484753504587&pd=haokan_copylink&context=%7B%7D"),
        )
    }

    @Test fun stateAndMedia() {
        val state = """
            {"curVideoMeta":{"title":"t","source_name":"作者","duration":676,"poster":"https://f7.baidu.com/x.jpg","clarityUrl":[
              {"key":"sd","rank":0,"title":"标清","url":"https://vd4.bdstatic.com/sd.mp4"},
              {"key":"hd","rank":1,"title":"高清","url":"https://vd4.bdstatic.com/hd.mp4"},
              {"key":"sc","rank":2,"title":"超清","url":"https://vd4.bdstatic.com/sc.mp4"},
              {"key":"1080p","rank":3,"title":"蓝光","url":"https://vd4.bdstatic.com/1080.mp4"}
            ]}}
        """.trimIndent()
        val html = "<script>window.__PRELOADED_STATE__ = $state;</script>"
        val root = HaokanParser.extractState(html)
        assertNotNull(root)
        val cur = root!!.getJSONObject("curVideoMeta")
        val m = HaokanParser.extractMedia(cur)
        assertEquals(4, m.variants.size)
        assertEquals("1080P", m.variants[0].quality)
        assertEquals("https://vd4.bdstatic.com/1080.mp4", m.variants[0].url)
        assertEquals("超清", m.variants[1].quality)
        assertEquals(676000L, m.durationMs)
        assertEquals(listOf("https://f7.baidu.com/x.jpg"), m.covers)
    }

    @Test fun fallbackMp4PlayurlOnly() {
        val cur = JSONObject(
            """{"title":"x","playurl":"https://vd4.bdstatic.com/a.mp4","html5_playurl":"https://baijiahao.baidu.com/page"}"""
        )
        // html5_playurl 是页面地址，不能当直链；playurl 是 mp4 才兜底
        val m = HaokanParser.extractMedia(cur)
        assertEquals(1, m.variants.size)
        assertEquals("https://vd4.bdstatic.com/a.mp4", m.variants[0].url)

        val onlyHtml5 = JSONObject(
            """{"title":"x","html5_playurl":"https://baijiahao.baidu.com/page"}"""
        )
        assertTrue(HaokanParser.extractMedia(onlyHtml5).variants.isEmpty())
    }
}
