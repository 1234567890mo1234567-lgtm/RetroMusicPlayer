/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.downloads

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class DownloadItem(
    val id: String,
    val url: String,
    val isAudio: Boolean,
    val quality: Int,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Int = 0,
    val statusText: String = "",
    val title: String = "",
    val fileUri: String = "",
)

object DownloadQueueStore {
    private const val PREFERENCES = "retro_plus_download_queue"
    private const val KEY_ITEMS = "items"
    private val mutableItems = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = mutableItems.asStateFlow()
    private var initialized = false
    private lateinit var appContext: Context

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        val json = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, "[]")
        mutableItems.value = decode(json.orEmpty())
        initialized = true
    }

    @Synchronized
    fun enqueue(url: String, isAudio: Boolean, quality: Int): DownloadItem {
        ensureInitialized()
        mutableItems.value.firstOrNull {
            it.url == url && it.isAudio == isAudio && it.quality == quality &&
                it.status in setOf(
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED
                )
        }?.let { return it }
        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = url,
            isAudio = isAudio,
            quality = quality
        )
        replace(mutableItems.value + item)
        return item
    }

    /** A row run by another downloader, such as Telegram. */
    @Synchronized
    fun add(item: DownloadItem) {
        ensureInitialized()
        replace(mutableItems.value + item)
    }

    @Synchronized
    fun get(id: String): DownloadItem? = mutableItems.value.firstOrNull { it.id == id }

    @Synchronized
    fun nextQueued(): DownloadItem? = mutableItems.value.firstOrNull {
        it.status == DownloadStatus.QUEUED
    }

    @Synchronized
    fun update(id: String, transform: (DownloadItem) -> DownloadItem) {
        ensureInitialized()
        replace(mutableItems.value.map { if (it.id == id) transform(it) else it })
    }

    /** History only: published files stay on the device. */
    @Synchronized
    fun remove(id: String) {
        ensureInitialized()
        replace(mutableItems.value.filterNot {
            it.id == id && it.status != DownloadStatus.DOWNLOADING
        })
    }

    @Synchronized
    fun clearFinished() {
        ensureInitialized()
        replace(mutableItems.value.filterNot {
            it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.CANCELLED
        })
    }

    @Synchronized
    fun all(): List<DownloadItem> = mutableItems.value

    private fun replace(items: List<DownloadItem>) {
        mutableItems.value = items
        appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, encode(items))
            .apply()
    }

    private fun ensureInitialized() {
        check(initialized) { "DownloadQueueStore has not been initialized" }
    }

    private fun encode(items: List<DownloadItem>): String = JSONArray().apply {
        items.forEach { item ->
            put(
                JSONObject()
                    .put("id", item.id)
                    .put("url", item.url)
                    .put("audio", item.isAudio)
                    .put("quality", item.quality)
                    .put("status", item.status.name)
                    .put("progress", item.progress)
                    .put("statusText", item.statusText)
                    .put("title", item.title)
                    .put("fileUri", item.fileUri)
            )
        }
    }.toString()

    private fun decode(json: String): List<DownloadItem> {
        return try {
            val array = JSONArray(json)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                val storedStatus = runCatching {
                    DownloadStatus.valueOf(item.optString("status"))
                }.getOrDefault(DownloadStatus.QUEUED)
                val recoveredStatus = if (storedStatus == DownloadStatus.DOWNLOADING) {
                    // yt-dlp must not pick up an interrupted Telegram row
                    if (item.getString("id").startsWith("tg-")) DownloadStatus.FAILED
                    else DownloadStatus.QUEUED
                } else {
                    storedStatus
                }
                DownloadItem(
                    id = item.getString("id"),
                    url = item.getString("url"),
                    isAudio = item.optBoolean("audio"),
                    quality = item.optInt("quality"),
                    status = recoveredStatus,
                    progress = item.optInt("progress"),
                    statusText = item.optString("statusText"),
                    title = item.optString("title"),
                    fileUri = item.optString("fileUri")
                )
            }
        } catch (error: Exception) {
            // A damaged queue must not crash the app on every start
            Log.e("DownloadQueueStore", "Unable to restore download queue", error)
            emptyList()
        }
    }
}
