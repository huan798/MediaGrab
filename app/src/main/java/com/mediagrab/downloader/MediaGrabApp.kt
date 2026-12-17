package com.mediagrab.downloader

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.mediagrab.downloader.download.VideoDownloader
import okhttp3.OkHttpClient

/** 全局 Coil 图片加载器：按图片 URL 所属平台自动补请求头（Pixiv 图床必须带 Referer）。 */
class MediaGrabApp : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val headers = VideoDownloader.requestHeadersForUrl(request.url.toString())
                if (headers.isEmpty()) {
                    chain.proceed(request)
                } else {
                    val builder = request.newBuilder()
                    headers.forEach { (k, v) -> builder.header(k, v) }
                    chain.proceed(builder.build())
                }
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .build()
    }
}
