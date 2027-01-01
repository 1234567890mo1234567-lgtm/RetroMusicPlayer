/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.adapter.downloads

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ItemDownloadBinding
import code.name.monkey.retromusic.downloads.DownloadItem
import code.name.monkey.retromusic.downloads.DownloadQueueStore
import code.name.monkey.retromusic.downloads.DownloadStatus
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import com.google.android.material.dialog.MaterialAlertDialogBuilder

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

    override fun onBindViewHolder(
        holder: DownloadViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.contains(PAYLOAD_PROGRESS)) {
            holder.bindProgressOnly(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class DownloadViewHolder(
        private val binding: ItemDownloadBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.copyButton.attachLiquidGlassPress(0.94f)
            binding.openButton.attachLiquidGlassPress(0.94f)
            binding.actionButton.attachLiquidGlassPress(0.94f)
            binding.cancelButton.attachLiquidGlassPress(0.94f)
        }

        fun bindProgressOnly(item: DownloadItem) {
            val context = binding.root.context
            binding.progress.setProgressCompat(item.progress, true)
            binding.badge.text = "${context.getString(filterLabel(item.status))}  ${item.progress}%"
            binding.status.text = formatStatusText(context, item)
        }

        fun bind(item: DownloadItem) {
            val context = binding.root.context
            val host = Uri.parse(item.url).host.orEmpty().removePrefix("www.")
            val source = if (isTelegram(item.url)) "Telegram" else host
            binding.title.text = item.title.ifBlank { item.url }
            binding.source.text = (if (item.isAudio) "🎵  " else "🎬  ") + source

            val color = Color.parseColor(
                when (item.status) {
                    DownloadStatus.COMPLETED -> "#32D787"
                    DownloadStatus.PAUSED -> "#FFB340"
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> "#FF5C6C"
                    else -> "#3DDCFF"
                }
            )
            binding.badge.setTextColor(color)
            binding.badge.backgroundTintList = ColorStateList.valueOf(
                Color.argb(42, Color.red(color), Color.green(color), Color.blue(color))
            )
            binding.progress.setIndicatorColor(color)
            binding.badge.text = "${context.getString(filterLabel(item.status))}  ${item.progress}%"
            binding.progress.setProgressCompat(item.progress, false)
            binding.status.text = formatStatusText(context, item)

            binding.copyButton.setOnClickListener {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("url", item.url))
            }
            binding.root.setOnClickListener { showDetails(item) }

            val canOpen = item.status == DownloadStatus.COMPLETED && item.fileUri.isNotBlank()
            binding.openButton.isVisible = canOpen
            binding.openButton.setOnClickListener(
                if (canOpen) {
                    { openDownloadedFile(context, item.fileUri) }
                } else null
            )

            when (item.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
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

    private fun formatStatusText(context: Context, item: DownloadItem): String = when (item.status) {
        DownloadStatus.QUEUED -> context.getString(R.string.download_status_queued)
        DownloadStatus.DOWNLOADING -> details(context, item).ifBlank {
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

    /** Android 10+ safe file opener using MediaStore content URI MIME lookup and error guards. */
    private fun openDownloadedFile(context: Context, rawUri: String) {
        val uri = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "file") {
            Toast.makeText(context, R.string.download_open_error, Toast.LENGTH_SHORT).show()
            return
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, R.string.download_open_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun RecyclerView.ViewHolder.showDetails(item: DownloadItem) {
        val context = itemView.context
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.download_details)
            .setMessage("${item.url}\n\n${item.status}  ${item.progress}%\n${item.statusText}")
            .setPositiveButton(R.string.download_copy_link) { _, _ ->
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("url", item.url))
            }
        if (item.status != DownloadStatus.DOWNLOADING && item.status != DownloadStatus.QUEUED) {
            dialog.setNegativeButton(R.string.download_remove_history) { _, _ ->
                DownloadQueueStore.remove(item.id)
            }
        }
        if (item.fileUri.isNotBlank()) {
            dialog.setNeutralButton(R.string.download_open_file) { _, _ ->
                openDownloadedFile(context, item.fileUri)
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

    /** Size, speed, remaining estimate, and ETA as reported by yt-dlp. */
    private fun details(context: Context, item: DownloadItem): String {
        val line = item.statusText
        val match = PROGRESS.find(line) ?: return line
        val (size, speed, eta) = match.destructured
        val parts = mutableListOf(size, speed, "ETA $eta")
        val remaining = estimateRemaining(size, item.progress)
        if (remaining != null) {
            parts += context.getString(R.string.download_remaining, remaining)
        }
        return parts.joinToString("  •  ")
    }

    private fun estimateRemaining(sizeToken: String, progress: Int): String? {
        if (progress <= 0 || progress >= 100) return null
        val match = SIZE_VALUE.find(sizeToken) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = match.groupValues[2]
        val left = value * ((100 - progress) / 100.0)
        return String.format("%.1f%s", left, unit)
    }

    companion object {
        private const val PAYLOAD_PROGRESS = "progress"
        private val PROGRESS = Regex("""of\s+~?\s*(\S+)\s+at\s+(.+?)\s+ETA\s+(\S+)""")
        private val SIZE_VALUE = Regex("""([\d.]+)([KMG]i?B)""", RegexOption.IGNORE_CASE)

        fun isTelegram(url: String): Boolean =
            Uri.parse(url).host?.lowercase() in setOf("t.me", "telegram.me")

        private val DIFF = object : DiffUtil.ItemCallback<DownloadItem>() {
            override fun areItemsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem == newItem

            override fun getChangePayload(oldItem: DownloadItem, newItem: DownloadItem): Any? {
                return if (oldItem.status == newItem.status &&
                    oldItem.title == newItem.title &&
                    oldItem.fileUri == newItem.fileUri &&
                    (oldItem.progress != newItem.progress || oldItem.statusText != newItem.statusText)
                ) {
                    PAYLOAD_PROGRESS
                } else {
                    null
                }
            }
        }
    }
}
