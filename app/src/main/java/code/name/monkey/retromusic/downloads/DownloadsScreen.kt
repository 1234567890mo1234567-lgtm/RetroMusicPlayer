/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.downloads

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.TelegramDownload
import code.name.monkey.retromusic.activities.TelegramLoginActivity
import code.name.monkey.retromusic.adapter.downloads.DownloadQueueAdapter
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DownloadsScreen(
    private val context: Context,
    private val binding: ActivityDownloadQueueBinding,
    private val owner: LifecycleOwner,
) {
    private fun openTelegram(link: String) {
        context.startActivity(
            Intent(context, TelegramLoginActivity::class.java).putExtra("link", link)
        )
    }

    fun bind() {
        DownloadQueueStore.initialize(context)
        val adapter = DownloadQueueAdapter(
            onPause = {
                if (it.id.startsWith("tg-")) TelegramDownload.cancel(it.id, DownloadStatus.PAUSED)
                else sendAction(DownloadQueueService.ACTION_PAUSE, it.id)
            },
            onResume = {
                if (it.id.startsWith("tg-")) openTelegram(it.url)
                else sendAction(DownloadQueueService.ACTION_RESUME, it.id)
            },
            onRetry = {
                if (it.id.startsWith("tg-")) openTelegram(it.url)
                else sendAction(DownloadQueueService.ACTION_RETRY, it.id)
            },
            onCancel = {
                if (it.id.startsWith("tg-")) TelegramDownload.cancel(it.id)
                else sendAction(DownloadQueueService.ACTION_CANCEL, it.id)
            }
        )
        binding.downloadList.layoutManager = LinearLayoutManager(context)
        binding.downloadList.adapter = adapter
        (binding.downloadList.itemAnimator as? DefaultItemAnimator)?.apply {
            // Avoid full-card flicker on GPU-friendly progress ticks while keeping smooth removals
            supportsChangeAnimations = false
            removeDuration = 220L
            addDuration = 240L
            moveDuration = 220L
        }

        binding.openFolder.attachLiquidGlassPress(0.94f)
        binding.clearFinished.attachLiquidGlassPress(0.94f)
        binding.openFolder.setOnClickListener {
            runCatching {
                context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))
            }
        }
        binding.clearFinished.setOnClickListener { DownloadQueueStore.clearFinished() }

        val filter = MutableStateFlow(R.id.filterAll)
        binding.filters.setOnCheckedChangeListener { _, id ->
            TransitionManager.beginDelayedTransition(
                binding.filters,
                AutoTransition().apply {
                    duration = 200L
                    interpolator = DecelerateInterpolator()
                }
            )
            filter.value = id
        }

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
                        val activeCount = count(DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED)
                        val pausedCount = count(DownloadStatus.PAUSED)
                        val doneCount = count(DownloadStatus.COMPLETED)
                        val failedCount = count(DownloadStatus.FAILED)
                        val telegramCount = items.count { DownloadQueueAdapter.isTelegram(it.url) }

                        binding.summary.text = context.getString(
                            R.string.download_summary_detailed,
                            activeCount,
                            pausedCount,
                            doneCount,
                            failedCount
                        )
                        binding.filterAll.text = context.getString(
                            R.string.download_count_chip,
                            context.getString(R.string.download_filter_all),
                            items.size
                        )
                        binding.filterActive.text = context.getString(
                            R.string.download_count_chip,
                            context.getString(R.string.download_filter_active),
                            activeCount
                        )
                        binding.filterPaused.text = context.getString(
                            R.string.download_count_chip,
                            context.getString(R.string.download_filter_paused),
                            pausedCount
                        )
                        binding.filterCompleted.text = context.getString(
                            R.string.download_count_chip,
                            context.getString(R.string.download_filter_completed),
                            doneCount
                        )
                        binding.filterFailed.text = context.getString(
                            R.string.download_count_chip,
                            context.getString(R.string.download_filter_failed),
                            failedCount
                        )
                        binding.filterTelegram.text = context.getString(
                            R.string.download_count_chip,
                            context.getString(R.string.download_filter_telegram),
                            telegramCount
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
        ContextCompat.startForegroundService(context, intent)
    }
}
