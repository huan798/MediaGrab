package com.mediagrab.downloader.download

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.historyStore by preferencesDataStore(name = "download_history")
private val KEY_ENTRIES = stringPreferencesKey("entries")

/** 一个已产出文件：文件名 + 相对目录（"Movies/XVideoDownloader" 或 "Pictures/XVideoDownloader"） */
data class HistoryFile(val name: String, val dir: String)

/**
 * 一条下载历史。发起下载时写入；进度/完成态不落库，
 * 而是通过保存的 DownloadManager 任务 id 实时查询（任务完成后系统仍保留记录）。
 * mediaUrl/thumbUrl 供缩略图、播放与「重新下载」使用；files 供本地文件存在性检查与删除。
 */
data class HistoryEntry(
    val ids: List<Long>,
    val title: String,
    val quality: String,
    val time: Long,
    val location: String,
    val kind: String = "video",     // video | photo | mixed
    val mediaUrl: String = "",      // 主媒体直链（播放/重新下载）
    val thumbUrl: String = "",      // 缩略图（视频封面帧或第一张图）
    val files: List<HistoryFile> = emptyList(),
)

/** 下载历史存储：DataStore + org.json 手工编解码（最多保留 100 条，新的在前） */
object DownloadHistory {

    suspend fun add(context: Context, entry: HistoryEntry) {
        context.historyStore.edit { prefs ->
            val list = decode(prefs[KEY_ENTRIES].orEmpty()).toMutableList()
            list.add(0, entry)
            prefs[KEY_ENTRIES] = encode(list.take(100))
        }
    }

    suspend fun list(context: Context): List<HistoryEntry> =
        decode(context.historyStore.data.first()[KEY_ENTRIES].orEmpty())

    suspend fun clear(context: Context) {
        context.historyStore.edit { it.remove(KEY_ENTRIES) }
    }

    /** 删除单条（按 time + title 定位） */
    suspend fun remove(context: Context, entry: HistoryEntry) {
        context.historyStore.edit { prefs ->
            val kept = decode(prefs[KEY_ENTRIES].orEmpty())
                .filterNot { it.time == entry.time && it.title == entry.title }
            prefs[KEY_ENTRIES] = encode(kept)
        }
    }

    /** 「重新下载」后替换任务 id（按 time + title 定位） */
    suspend fun updateIds(context: Context, entry: HistoryEntry, newIds: List<Long>) {
        context.historyStore.edit { prefs ->
            val updated = decode(prefs[KEY_ENTRIES].orEmpty()).map {
                if (it.time == entry.time && it.title == entry.title) it.copy(ids = newIds) else it
            }
            prefs[KEY_ENTRIES] = encode(updated)
        }
    }

    private fun encode(entries: List<HistoryEntry>): String {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("ids", JSONArray(e.ids.map { it.toString() }))
                    put("title", e.title)
                    put("quality", e.quality)
                    put("time", e.time)
                    put("location", e.location)
                    put("kind", e.kind)
                    put("mediaUrl", e.mediaUrl)
                    put("thumbUrl", e.thumbUrl)
                    put("files", JSONArray().apply {
                        e.files.forEach { f ->
                            put(JSONObject().apply {
                                put("name", f.name)
                                put("dir", f.dir)
                            })
                        }
                    })
                }
            )
        }
        return arr.toString()
    }

    private fun decode(raw: String): List<HistoryEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val ids = mutableListOf<Long>()
                val ja = o.optJSONArray("ids") ?: return@mapNotNull null
                for (j in 0 until ja.length()) {
                    ids.add(ja.optString(j).toLongOrNull() ?: return@mapNotNull null)
                }
                val files = mutableListOf<HistoryFile>()
                o.optJSONArray("files")?.let { fa ->
                    for (j in 0 until fa.length()) {
                        val fo = fa.optJSONObject(j) ?: continue
                        files.add(HistoryFile(fo.optString("name"), fo.optString("dir")))
                    }
                }
                HistoryEntry(
                    ids = ids,
                    title = o.optString("title"),
                    quality = o.optString("quality"),
                    time = o.optLong("time"),
                    location = o.optString("location"),
                    kind = o.optString("kind").ifBlank { "video" },
                    mediaUrl = o.optString("mediaUrl"),
                    thumbUrl = o.optString("thumbUrl"),
                    files = files,
                )
            }
        }.getOrDefault(emptyList())
    }
}
