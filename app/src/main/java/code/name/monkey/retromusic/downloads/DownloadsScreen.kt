/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.downloads

import android.content.Context
import android.content.Intent
import androidx.lifecycle.LifecycleOwner
import android.view.View
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.adapter.downloads.DownloadQueueAdapter
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding
import code.name.monkey.retromusic.downloads.DownloadQueueService
import code.name.monkey.retromusic.downloads.DownloadQueueStore
import code.name.monkey.retromusic.downloads.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DownloadsScreen(
    private val context: Context,
    private val binding: ActivityDownloadQueueBinding,
    private val owner: LifecycleOwner,
) {
    fun bind() {
        DownloadQueueStore.initialize(context)
        val adapter = DownloadQueueAdapter(
            onPause = { sendAction(DownloadQueueService.ACTION_PAUSE, it.id) },
            onResume = { sendAction(DownloadQueueService.ACTION_RESUME, it.id) },
            onRetry = { sendAction(DownloadQueueService.ACTION_RETRY, it.id) },
            onCancel = { sendAction(DownloadQueueService.ACTION_CANCEL, it.id) }
        )
        binding.downloadList.layoutManager = LinearLayoutManager(context)
        binding.downloadList.adapter = adapter

        binding.openFolder.setOnClickListener {
            runCatching {
                context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))
            }
        }
        binding.clearFinished.setOnClickListener { DownloadQueueStore.clearFinished() }
        val filter = MutableStateFlow(R.id.filterAll)
        binding.filters.setOnCheckedChangeListener { _, id -> filter.value = id }

        val prefs = context.getSharedPreferences("retro_plus_download_options", Context.MODE_PRIVATE)
        binding.wifiOnly.isChecked = prefs.getBoolean("wifi_only", false)
        binding.wifiOnly.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("wifi_only", checked).apply()
        }
        val query = MutableStateFlow("")
        binding.search.doAfterTextChanged { query.value = it?.toString().orEmpty().trim() }

        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(DownloadQueueStore.items, filter, query, ::Triple)
                    .collect { (items, id, text) ->
                        fun count(vararg s: DownloadStatus) = items.count { it.status in s }
                        binding.summary.text = context.getString(
                            R.string.download_summary,
                            count(DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED),
                            count(DownloadStatus.COMPLETED),
                            count(DownloadStatus.FAILED)
                        )
                        val shown = items.filter {
                            when (id) {
                                R.id.filterActive -> it.status == DownloadStatus.DOWNLOADING ||
                                    it.status == DownloadStatus.QUEUED
                                R.id.filterPaused -> it.status == DownloadStatus.PAUSED
                                R.id.filterCompleted -> it.status == DownloadStatus.COMPLETED
                                R.id.filterFailed -> it.status == DownloadStatus.FAILED
                                R.id.filterTelegram -> DownloadQueueAdapter.isTelegram(it.url)
                                else -> true
                            }
                        }.filter {
                            it.title.contains(text, true) || it.url.contains(text, true)
                        }.asReversed()
                        adapter.submitList(shown)
                        binding.empty.visibility =
                            if (shown.isEmpty()) View.VISIBLE else View.GONE
                    }
            }
        }
        if (DownloadQueueStore.all().any { it.status == DownloadStatus.QUEUED }) {
            sendAction(DownloadQueueService.ACTION_PROCESS)
        }
    }

    private fun sendAction(action: String, id: String? = null) {
        val intent = Intent(context, DownloadQueueService::class.java).apply {
            this.action = action
            if (id != null) putExtra(DownloadQueueService.EXTRA_ID, id)
        }
        androidx.core.content.ContextCompat.startForegroundService(context, intent)
    }
}
