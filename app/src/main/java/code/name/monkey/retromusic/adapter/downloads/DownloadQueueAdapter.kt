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
            binding.title.text = item.url
            binding.progress.progress = item.progress
            binding.progress.visibility =
                if (item.status == DownloadStatus.DOWNLOADING) android.view.View.VISIBLE
                else android.view.View.GONE
            binding.status.text = when (item.status) {
                DownloadStatus.QUEUED -> context.getString(R.string.download_status_queued)
                DownloadStatus.DOWNLOADING -> item.statusText.ifBlank {
                    context.getString(R.string.download_status_downloading, item.progress)
                }
                DownloadStatus.PAUSED -> context.getString(R.string.download_status_paused)
                DownloadStatus.COMPLETED -> context.getString(R.string.download_status_completed)
                DownloadStatus.FAILED -> context.getString(
                    R.string.download_status_failed_label,
                    item.statusText
                )
                DownloadStatus.CANCELLED -> context.getString(R.string.download_status_cancelled_label)
            }

            val isTerminal = item.status == DownloadStatus.COMPLETED ||
                item.status == DownloadStatus.CANCELLED
            binding.cancelButton.visibility =
                if (isTerminal) android.view.View.GONE else android.view.View.VISIBLE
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
            binding.cancelButton.setOnClickListener { onCancel(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DownloadItem>() {
            override fun areItemsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: DownloadItem, newItem: DownloadItem) =
                oldItem == newItem
        }
    }
}
