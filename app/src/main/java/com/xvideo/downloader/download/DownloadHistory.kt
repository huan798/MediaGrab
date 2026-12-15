package com.xvideo.downloader.download

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.historyStore by preferencesDataStore(name = "download_history")
private val KEY_ENTRIES = stringPreferencesKey("entries")

/**
 * 一条下载历史。发起下载时写入；进度/完成态不落库，
 * 而是通过保存的 DownloadManager 任务 id 实时查询（任务完成后系统仍保留记录）。
 */
data class HistoryEntry(
    val ids: List<Long>,
    val title: String,
    val quality: String,
    val time: Long,
    val location: String,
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
                HistoryEntry(
                    ids = ids,
                    title = o.optString("title"),
                    quality = o.optString("quality"),
                    time = o.optLong("time"),
                    location = o.optString("location"),
                )
            }
        }.getOrDefault(emptyList())
    }
}
