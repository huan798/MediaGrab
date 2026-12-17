package com.mediagrab.downloader.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer

/**
 * DASH 音视频无损合成器 —— 系统 MediaExtractor + MediaMuxer remux（零依赖方案）。
 *
 * B 站免登录 1080P 只能拿 DASH（音视频分离流，fMP4 容器）：
 *   video.m4s + audio.m4s → 逐帧拷贝封装进单个 MP4，不重编码、秒级完成。
 * 对齐说明：B 站两条流时间戳均从 0 起，直接透传即可；
 * 旋转信息从视频轨格式读取并写入 muxer 方向提示。
 */
object DashMuxer {

    /**
     * @return true 合成成功；false 任一轨缺失或封装异常（调用方可降级只用视频流）
     */
    fun remux(videoPath: String, audioPath: String, outPath: String): Boolean {
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vEx.setDataSource(videoPath)
            aEx.setDataSource(audioPath)

            fun MediaExtractor.findTrack(prefix: String): Pair<Int, MediaFormat>? {
                for (i in 0 until trackCount) {
                    val f = getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith(prefix)) return i to f
                }
                return null
            }

            val v = vEx.findTrack("video/") ?: return false
            val a = aEx.findTrack("audio/") ?: return false
            vEx.selectTrack(v.first)
            aEx.selectTrack(a.first)

            muxer = MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val rotation = runCatching {
                v.second.getInteger(MediaFormat.KEY_ROTATION)
            }.getOrDefault(0)
            if (rotation != 0) muxer.setOrientationHint(rotation)
            val mv = muxer.addTrack(v.second)
            val ma = muxer.addTrack(a.second)
            muxer.start()

            // 2MB 单帧缓冲（覆盖 4K HEVC 高码率帧）
            val buf = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()

            fun drain(ex: MediaExtractor, track: Int) {
                while (true) {
                    if (ex.sampleTrackIndex < 0) break
                    buf.clear()
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = ex.sampleTime
                    info.flags = ex.sampleFlags
                    muxer!!.writeSampleData(track, buf, info)
                    ex.advance()
                }
            }

            drain(vEx, mv)
            drain(aEx, ma)
            muxer.stop()
            return true
        } catch (_: Exception) {
            return false
        } finally {
            runCatching { muxer?.release() }
            runCatching { vEx.release() }
            runCatching { aEx.release() }
        }
    }
}
