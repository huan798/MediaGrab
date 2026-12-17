package com.mediagrab.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KuaishouParserTest {

    private fun photoJson(extra: String = ""): JSONObject = JSONObject(
        """
        {
          "photoId": "5194620910750811989",
          "caption": "今日 #立冬 微寒",
          "userName": "央视频\u3164",
          "duration": 14600,
          "timestamp": 1793980826273,
          "mainMvUrls": [{"url": "https://v23-3.kwaicdn.com/main_720p.mp4"}],
          "manifest": {"adaptationSet": [{"representation": [
            {"url": "https://v23-3.kwaicdn.com/a_720p.mp4", "qualityType": "720p", "width": 720, "height": 1280, "fileSize": 3403227},
            {"url": "https://v23-3.kwaicdn.com/b_720p.mp4", "qualityType": "720p", "width": 720, "height": 1280, "fileSize": 1811820}
          ]}]},
          "coverUrls": [{"url": "https://p2.a.yximgs.com/cover.jpg"}]
          $extra
        }
        """.trimIndent()
    )

    @Test fun linkMatch() {
        assertTrue(KuaishouParser.isKuaishouLink("https://v.kuaishou.com/5hFdnB"))
        assertTrue(KuaishouParser.isKuaishouLink("https://www.kuaishou.com/short-video/3xi3ri8nkj32njk"))
        assertTrue(KuaishouParser.isKuaishouLink("https://v.m.chenzhongtech.com/fw/photo/3xi3ri8nkj32njk"))
        assertTrue(!KuaishouParser.isKuaishouLink("https://example.com/fw/photo/x"))
    }

    @Test fun extractIdForms() {
        assertEquals("3xi3ri8nkj32njk", KuaishouParser.extractKuaishouId("https://www.kuaishou.com/short-video/3xi3ri8nkj32njk?authorId=x"))
        assertEquals("3x3nx2kzg3ve9ie", KuaishouParser.extractKuaishouId("https://v.m.chenzhongtech.com/fw/photo/3x3nx2kzg3ve9ie?cc=share_copylink"))
        assertEquals("3xzjbmsi3btw33k", KuaishouParser.extractKuaishouId("https://www.kuaishou.com/f/?photoId=3xzjbmsi3btw33k"))
        assertEquals("5hFdnB", KuaishouParser.extractKuaishouId("https://v.kuaishou.com/5hFdnB"))
    }

    @Test fun extractPhotoFromInitStateHtml() {
        val html = "<html><script>window.INIT_STATE = {\"tusjoh.0t\": {\"photo\": {\"photoId\": \"1\", \"caption\": \"c\"}}}</script></html>"
        val photo = KuaishouParser.extractPhoto(html)
        assertEquals("1", photo?.optString("photoId"))
        assertEquals(null, KuaishouParser.extractPhoto("<html>no data</html>"))
    }

    @Test fun videoMedia_picksBestRepresentationPerQuality() {
        val m = KuaishouParser.extractMedia(photoJson())
        assertEquals(1, m.variants.size)
        assertEquals("https://v23-3.kwaicdn.com/a_720p.mp4", m.variants[0].url) // 同 720p 取 fileSize 大的
        assertEquals("720P", m.variants[0].quality)
        assertEquals(14600L, m.durationMs)
        assertEquals(listOf("https://p2.a.yximgs.com/cover.jpg"), m.covers)
        assertTrue(m.photos.isEmpty())
    }

    @Test fun atlasMedia_buildsPhotoUrls() {
        val p = JSONObject("""{"photoId":"1","ext_params":{"atlas":{"cdnList":[{"cdn":"p2.a.yximgs.com"}],"list":["a.jpg","b.jpg"]}}}""")
        val m = KuaishouParser.extractMedia(p)
        assertEquals(listOf("https://p2.a.yximgs.com/a.jpg", "https://p2.a.yximgs.com/b.jpg"), m.photos.map { it.url })
    }
}
