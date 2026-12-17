package com.mediagrab.downloader.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer

/**
 * MPEG-TS → MP4 无损转封装（单文件，视频+音频轨一起搬）。
 * AcFun 的 HLS 分片拼接成 .ts 后用它转成标准 MP4；失败调用方降级。
 */
object TsMuxer {

    fun remux(tsPath: String, outPath: String): Boolean {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            ex.setDataSource(tsPath)
            val trackMap = HashMap<Int, Int>() // extractor track → muxer track
            muxer = MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                ex.selectTrack(i)
                trackMap[i] = muxer.addTrack(fmt)
            }
            if (trackMap.isEmpty()) return false
            muxer.start()
            val buf = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val dst = trackMap[ex.sampleTrackIndex]
                if (dst != null) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = ex.sampleTime
                    info.flags = ex.sampleFlags
                    muxer.writeSampleData(dst, buf, info)
                }
                ex.advance()
            }
            muxer.stop()
            return true
        } catch (_: Exception) {
            return false
        } finally {
            runCatching { muxer?.release() }
            runCatching { ex.release() }
        }
    }
}
