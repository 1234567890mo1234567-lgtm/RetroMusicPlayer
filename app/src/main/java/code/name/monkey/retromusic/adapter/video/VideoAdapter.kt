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

import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import android.content.Context
import androidx.core.content.ContextCompat
import android.text.format.Formatter
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ItemVideoBinding
import code.name.monkey.retromusic.model.Video
import com.bumptech.glide.Glide
import java.util.Locale

class VideoAdapter(
    private val onVideoClick: (Video) -> Unit,
    private val onShareClick: (Video) -> Unit,
    private val onDetailsClick: (Video) -> Unit,
    private val onRemoveClick: (Video) -> Unit,
    private val onFavoriteClick: (Video) -> Unit,
    private val onDownloadClick: (Video) -> Unit,
    private val onAudioOnlyClick: (Video) -> Unit,
    private val onMoveClick: (RecyclerView.ViewHolder) -> Unit,
    private val onOrderChanged: (List<Long>) -> Unit,
    private val onToggleSelect: (Video) -> Unit,
    /** Width of one card in a sideways row; 0 fills the grid column. */
    private val cardWidth: Int = 0,
) : RecyclerView.Adapter<VideoAdapter.VideoViewHolder>() {

    private var videos = mutableListOf<Video>()
    private var favoriteVideoIds = emptySet<Long>()
    private var moveMode = false
    val isMoveMode: Boolean get() = moveMode

    var selectedIds = emptySet<Long>()
        set(value) {
            if (field == value) return
            field = value
            if (videos.isNotEmpty()) notifyItemRangeChanged(0, videos.size)
        }

    var layoutMode = VideoLayoutMode.SPACIOUS
        set(value) {
            if (field == value) return
            field = value
            notifyDataSetChanged()
        }

    override fun getItemViewType(position: Int): Int = layoutMode.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val binding = if (viewType == VideoLayoutMode.LIST.ordinal) {
            // Same ids as the card, so the same binding class fits
            ItemVideoBinding.bind(inflater.inflate(R.layout.item_video_list, parent, false))
        } else {
            ItemVideoBinding.inflate(inflater, parent, false)
        }
        if (cardWidth > 0) binding.root.layoutParams.width = cardWidth
        return VideoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        holder.bind(videos[position])
    }

    override fun getItemCount(): Int = videos.size

    fun submitVideos(newVideos: List<Video>) {
        val oldVideos = videos.toList()
        val updatedVideos = newVideos.toList()
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldVideos.size
            override fun getNewListSize(): Int = updatedVideos.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldVideos[oldItemPosition].id == updatedVideos[newItemPosition].id

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldVideos[oldItemPosition] == updatedVideos[newItemPosition]
        }, false)
        videos = updatedVideos.toMutableList()
        diff.dispatchUpdatesTo(this)
    }

    fun setFavoriteVideoIds(ids: Set<Long>) {
        if (favoriteVideoIds == ids) return
        favoriteVideoIds = ids
        if (videos.isNotEmpty()) notifyItemRangeChanged(0, videos.size)
    }

    fun setMoveMode(enabled: Boolean) {
        if (moveMode == enabled) return
        moveMode = enabled
        if (videos.isNotEmpty()) notifyItemRangeChanged(0, videos.size)
    }

    fun moveItem(fromPosition: Int, toPosition: Int) {
        if (fromPosition !in videos.indices || toPosition !in videos.indices ||
            fromPosition == toPosition
        ) return
        val moved = videos.removeAt(fromPosition)
        videos.add(toPosition, moved)
        notifyItemMoved(fromPosition, toPosition)
        onOrderChanged(videos.map(Video::id))
    }

    inner class VideoViewHolder(
        private val binding: ItemVideoBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.attachLiquidGlassPress(0.97f)
        }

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
            binding.favoriteIndicator.isVisible = video.id in favoriteVideoIds
            binding.dragHandle.isVisible = moveMode
            binding.menu.isVisible = !moveMode && selectedIds.isEmpty()
            val selected = video.id in selectedIds
            binding.selectedMark.isVisible = selected
            binding.root.strokeWidth =
                ((if (selected) 2 else 1) * context.resources.displayMetrics.density).toInt()
            binding.root.setStrokeColor(
                ContextCompat.getColor(
                    context, if (selected) R.color.ios_accent_cyan else R.color.video_card_stroke
                )
            )
            if (layoutMode != VideoLayoutMode.LIST) {
                (binding.thumbnail.layoutParams as? ConstraintLayout.LayoutParams)?.let { params ->
                    // Fixed shape keeps every card in a row the same height
                    params.dimensionRatio =
                        if (layoutMode == VideoLayoutMode.SPACIOUS) "16:9" else "1"
                    binding.thumbnail.layoutParams = params
                }
            }

            Glide.with(binding.thumbnail)
                .load(video.contentUri)
                .fitCenter()
                .placeholder(R.drawable.ic_video_library)
                .error(R.drawable.ic_video_library)
                .into(binding.thumbnail)

            binding.root.setOnClickListener {
                if (selectedIds.isEmpty()) onVideoClick(video) else onToggleSelect(video)
            }
            binding.menu.setOnClickListener { showContextMenu(video) }
            binding.dragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN && moveMode) {
                    onMoveClick(this)
                    true
                } else {
                    false
                }
            }
            binding.root.setOnLongClickListener { view ->
                if (moveMode) return@setOnLongClickListener false
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onToggleSelect(video)
                true
            }
        }

        private fun showContextMenu(video: Video) {
            val favorite = video.id in favoriteVideoIds
            VideoActionsSheet(binding.root.context, video).show(
                listOf(
                    VideoActionsSheet.Action(R.id.contextMove, R.drawable.ic_drag_handle,
                        R.string.video_move_reorder) {
                        setMoveMode(true)
                        onMoveClick(this)
                    },
                    VideoActionsSheet.Action(R.id.contextRemove, R.drawable.ic_delete,
                        R.string.video_remove_from_list, destructive = true) {
                        onRemoveClick(video)
                    },
                    VideoActionsSheet.Action(
                        R.id.contextFavorite,
                        if (favorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                        if (favorite) R.string.action_remove_from_favorites
                        else R.string.action_add_to_favorites
                    ) { onFavoriteClick(video) },
                    VideoActionsSheet.Action(R.id.contextDownload, R.drawable.ic_download,
                        R.string.video_download_offline) { onDownloadClick(video) },
                    VideoActionsSheet.Action(R.id.contextShare, R.drawable.ic_share,
                        R.string.share_video) { onShareClick(video) },
                    VideoActionsSheet.Action(R.id.contextAudioOnly, R.drawable.ic_audiotrack,
                        R.string.video_audio_only) { onAudioOnlyClick(video) },
                    VideoActionsSheet.Action(R.id.contextDetails, R.drawable.ic_settings,
                        R.string.video_details) { onDetailsClick(video) }
                )
            )
        }
    }

    companion object {
        // "60K views · 780 reactions | " that social sites put in front of video titles
        private val SOCIAL_STATS_PREFIX =
            Regex("^[\\d.,]+[KMB]? views\\s*·\\s*[\\d.,]+[KMB]? reactions\\s*[|｜]\\s*")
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
