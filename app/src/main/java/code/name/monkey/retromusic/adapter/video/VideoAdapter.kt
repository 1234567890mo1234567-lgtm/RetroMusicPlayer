/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 */
package code.name.monkey.retromusic.adapter.video

import android.content.Context
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ItemVideoBinding
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import code.name.monkey.retromusic.model.Video
import com.bumptech.glide.Glide
import java.util.Locale

class VideoAdapter(
    private val onVideoClick: (Video) -> Unit,
    private val onShareClick: (Video) -> Unit,
    private val onDetailsClick: (Video) -> Unit,
) : ListAdapter<Video, VideoAdapter.VideoViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val binding = ItemVideoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VideoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VideoViewHolder(
        private val binding: ItemVideoBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(video: Video) {
            val context = binding.root.context
            binding.title.text = video.title.replace(SOCIAL_STATS_PREFIX, "").ifBlank { video.title }
            binding.subtitle.text = buildSubtitle(context, video)

            if (video.duration > 0L) {
                binding.duration.isVisible = true
                binding.duration.text = formatDuration(video.duration)
            } else {
                binding.duration.isVisible = false
            }

            Glide.with(binding.thumbnail)
                .load(video.contentUri)
                .centerCrop()
                .placeholder(R.drawable.ic_video_library)
                .error(R.drawable.ic_video_library)
                .into(binding.thumbnail)

            binding.root.setOnClickListener {
                onVideoClick(video)
            }
            binding.root.attachLiquidGlassPress(0.95f)
            binding.menu.setOnClickListener { anchor ->
                val popup = PopupMenu(context, anchor)
                popup.menu.add(0, MENU_PLAY, 0, R.string.play_video)
                popup.menu.add(0, MENU_SHARE, 1, R.string.share_video)
                popup.menu.add(0, MENU_DETAILS, 2, R.string.video_details)
                popup.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        MENU_PLAY -> {
                            onVideoClick(video)
                            true
                        }
                        MENU_SHARE -> {
                            onShareClick(video)
                            true
                        }
                        MENU_DETAILS -> {
                            onDetailsClick(video)
                            true
                        }
                        else -> false
                    }
                }
                popup.show()
            }
        }
    }

    companion object {
        // "60K views · 780 reactions | " that social sites put in front of video titles
        private val SOCIAL_STATS_PREFIX =
            Regex("^[\\d.,]+[KMB]? views\\s*·\\s*[\\d.,]+[KMB]? reactions\\s*[|｜]\\s*")
        private const val MENU_PLAY = 1
        private const val MENU_SHARE = 2
        private const val MENU_DETAILS = 3

        private val DiffCallback = object : DiffUtil.ItemCallback<Video>() {
            override fun areItemsTheSame(oldItem: Video, newItem: Video): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Video, newItem: Video): Boolean =
                oldItem == newItem
        }

        fun formatDuration(durationMs: Long): String {
            val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

        fun buildSubtitle(context: Context, video: Video): String {
            val parts = mutableListOf<String>()
            if (video.bucketName.isNotBlank()) parts.add(video.bucketName)
            if (video.width > 0 && video.height > 0) parts.add("${video.height}p")
            if (video.size > 0L) parts.add(Formatter.formatShortFileSize(context, video.size))
            return parts.joinToString(" • ")
        }
    }
}
