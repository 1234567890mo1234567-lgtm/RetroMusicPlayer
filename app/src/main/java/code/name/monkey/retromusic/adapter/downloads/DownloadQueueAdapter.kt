/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.adapter.downloads

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.core.view.isVisible
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ItemDownloadBinding
import code.name.monkey.retromusic.downloads.DownloadItem
import code.name.monkey.retromusic.downloads.DownloadQueueStore
import code.name.monkey.retromusic.downloads.DownloadStatus

class DownloadQueueAdapter(
    private val onPause: (DownloadItem) -> Unit,
    private val onResume: (DownloadItem) -> Unit,
    private val onRetry: (DownloadItem) -> Unit,
    private val onCancel: (DownloadItem) -> Unit,
) : ListAdapter<DownloadItem, DownloadQueueAdapter.DownloadViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DownloadViewHolder =
        DownloadViewHolder(
            ItemDownloadBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

    override fun onBindViewHolder(holder: DownloadViewHolder, position: Int) =
        holder.bind(getItem(position))

    inner class DownloadViewHolder(
        private val binding: ItemDownloadBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: DownloadItem) {
            val context = binding.root.context
            val host = android.net.Uri.parse(item.url).host.orEmpty().removePrefix("www.")
            val source = if (isTelegram(item.url)) "Telegram" else host
            binding.title.text = item.title.ifBlank { item.url }
            binding.source.text = (if (item.isAudio) "🎵  " else "🎬  ") + source
            val color = android.graphics.Color.parseColor(
                when (item.status) {
                    DownloadStatus.COMPLETED -> "#22E38A"
                    DownloadStatus.PAUSED -> "#FF9A1F"
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> "#FF6B7A"
                    else -> "#4C7DFF"
                }
            )
            binding.badge.setTextColor(color)
            binding.progress.setIndicatorColor(color)
            binding.badge.text = "${context.getString(filterLabel(item.status))}  ${item.progress}%"
            binding.copyButton.setOnClickListener {
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("url", item.url))
            }
            binding.root.setOnClickListener { showDetails(item) }
            binding.progress.progress = item.progress
            binding.status.text = when (item.status) {
                DownloadStatus.QUEUED -> context.getString(R.string.download_status_queued)
                DownloadStatus.DOWNLOADING -> details(item.statusText).ifBlank {
                    context.getString(R.string.download_status_downloading, item.progress)
                }
                DownloadStatus.PAUSED -> item.statusText.ifBlank {
                    context.getString(R.string.download_status_paused)
                }
                DownloadStatus.COMPLETED -> context.getString(R.string.download_status_completed)
                DownloadStatus.FAILED -> context.getString(
                    R.string.download_status_failed_label,
                    item.statusText
                )
                DownloadStatus.CANCELLED -> context.getString(R.string.download_status_cancelled_label)
            }

            when (item.status) {
                DownloadStatus.DOWNLOADING -> {
                    binding.actionButton.setText(R.string.download_pause)
                    binding.actionButton.isVisible = true
                    binding.actionButton.setOnClickListener { onPause(item) }
                }
                DownloadStatus.QUEUED -> {
                    binding.actionButton.setText(R.string.download_pause)
                    binding.actionButton.isVisible = true
                    binding.actionButton.setOnClickListener { onPause(item) }
                }
                DownloadStatus.PAUSED -> {
                    binding.actionButton.setText(R.string.download_resume)
                    binding.actionButton.isVisible = true
                    binding.actionButton.setOnClickListener { onResume(item) }
                }
                DownloadStatus.FAILED -> {
                    binding.actionButton.setText(R.string.download_retry)
                    binding.actionButton.isVisible = true
                    binding.actionButton.setOnClickListener { onRetry(item) }
                }
                DownloadStatus.COMPLETED, DownloadStatus.CANCELLED -> {
                    binding.actionButton.isVisible = false
                    binding.actionButton.setOnClickListener(null)
                }
            }
            val finished = item.status == DownloadStatus.COMPLETED ||
                item.status == DownloadStatus.CANCELLED
            binding.cancelButton.setText(
                if (finished) R.string.download_remove_history else R.string.download_cancel
            )
            binding.cancelButton.setOnClickListener {
                if (finished) DownloadQueueStore.remove(item.id) else onCancel(item)
            }
        }
    }

    private fun RecyclerView.ViewHolder.showDetails(item: DownloadItem) {
        val context = itemView.context
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle(R.string.download_details)
            .setMessage("${item.url}\n\n${item.status}  ${item.progress}%\n${item.statusText}")
            .setPositiveButton(R.string.download_copy_link) { _, _ ->
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("url", item.url))
            }
        if (item.status != DownloadStatus.DOWNLOADING && item.status != DownloadStatus.QUEUED) {
            dialog.setNegativeButton(R.string.download_remove_history) { _, _ ->
                DownloadQueueStore.remove(item.id)
            }
        }
        if (item.fileUri.isNotBlank()) {
            dialog.setNeutralButton(R.string.download_open_file) { _, _ ->
                val uri = android.net.Uri.parse(item.fileUri)
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW)
                            .setDataAndType(uri, context.contentResolver.getType(uri))
                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                }
            }
        }
        dialog.show()
    }

    private fun filterLabel(status: DownloadStatus) = when (status) {
        DownloadStatus.QUEUED -> R.string.download_status_queued
        DownloadStatus.DOWNLOADING -> R.string.download_filter_active
        DownloadStatus.PAUSED -> R.string.download_filter_paused
        DownloadStatus.COMPLETED -> R.string.download_filter_completed
        DownloadStatus.FAILED -> R.string.download_filter_failed
        DownloadStatus.CANCELLED -> R.string.download_status_cancelled_label
    }

    /** Size, speed and time left, only as reported by yt-dlp. */
    private fun details(line: String): String {
        val match = PROGRESS.find(line) ?: return line
        val (size, speed, eta) = match.destructured
        return "$size   •   $speed   •   ETA $eta"
    }

    companion object {
        private val PROGRESS = Regex("""of\s+~?\s*(\S+)\s+at\s+(.+?)\s+ETA\s+(\S+)""")
        fun isTelegram(url: String): Boolean =
            android.net.Uri.parse(url).host?.lowercase() in setOf("t.me", "telegram.me")

        private val DIFF = object : DiffUtil.ItemCallback<DownloadItem>() {
            override fun areItemsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem == newItem
        }
    }
}
