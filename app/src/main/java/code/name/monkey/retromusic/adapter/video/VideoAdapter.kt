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
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.format.Formatter
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.app.Dialog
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
) : RecyclerView.Adapter<VideoAdapter.VideoViewHolder>() {

    private var videos = mutableListOf<Video>()
    private var favoriteVideoIds = emptySet<Long>()
    private var moveMode = false
    val isMoveMode: Boolean get() = moveMode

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
            binding.menu.isVisible = !moveMode
            if (layoutMode != VideoLayoutMode.LIST) {
                (binding.thumbnail.layoutParams as? ConstraintLayout.LayoutParams)?.let { params ->
                    // Clamped so that one tall clip cannot stretch its whole row
                    val ratio = if (video.width > 0 && video.height > 0) {
                        (video.width / video.height.toFloat()).coerceIn(0.75f, 1.78f)
                    } else {
                        1.78f
                    }
                    params.dimensionRatio =
                        if (layoutMode == VideoLayoutMode.SPACIOUS) ratio.toString() else "1"
                    binding.thumbnail.layoutParams = params
                }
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
            binding.menu.setOnClickListener { anchor -> showContextMenu(anchor, video) }
            binding.dragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN && moveMode) {
                    onMoveClick(this)
                    true
                } else {
                    false
                }
            }
            binding.root.setOnLongClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                view.animate().cancel()
                view.scaleX = 0.97f
                view.scaleY = 0.97f
                view.animate()
                    .scaleX(1.015f)
                    .scaleY(1.015f)
                    .translationZ(16 * view.resources.displayMetrics.density)
                    .setDuration(150L)
                    .start()
                showContextMenu(view, video)
                true
            }
        }

        private fun showContextMenu(anchor: View, video: Video) {
            val context = anchor.context
            val dialog = Dialog(context)
            val content = LayoutInflater.from(context)
                .inflate(R.layout.dialog_video_context_menu, null, false)
            val card = content.findViewById<View>(R.id.contextMenuCard)
            content.findViewById<android.widget.TextView>(R.id.contextMenuTitle).text =
                video.title
            dialog.setContentView(content)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setGravity(Gravity.BOTTOM)
                setWindowAnimations(R.style.VideoContextDialogAnimation)
            }
            dialog.setCanceledOnTouchOutside(true)
            dialog.setOnShowListener {
                val window = dialog.window ?: return@setOnShowListener
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                window.setDimAmount(0.62f)
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.setBackgroundBlurRadius(
                        (28 * context.resources.displayMetrics.density).toInt()
                    )
                }
                window.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                window.setGravity(Gravity.BOTTOM)
                card.alpha = 0f
                card.translationY = 24 * context.resources.displayMetrics.density
                card.animate().alpha(1f).translationY(0f).setDuration(190L).start()
            }
            dialog.setOnDismissListener {
                anchor.animate().cancel()
                anchor.animate().scaleX(1f).scaleY(1f).translationZ(0f)
                    .setDuration(150L).start()
            }
            dialog.show()

            configureAction(content, R.id.contextMove, R.drawable.ic_drag_handle,
                R.string.video_move_reorder) {
                setMoveMode(true)
                dialog.dismiss()
                onMoveClick(this)
            }
            configureAction(content, R.id.contextRemove, R.drawable.ic_delete,
                R.string.video_remove_from_list, R.color.video_destructive) {
                dialog.dismiss()
                onRemoveClick(video)
            }
            configureAction(
                content,
                R.id.contextFavorite,
                if (video.id in favoriteVideoIds) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                if (video.id in favoriteVideoIds) R.string.action_remove_from_favorites
                else R.string.action_add_to_favorites
            ) {
                dialog.dismiss()
                onFavoriteClick(video)
            }
            configureAction(content, R.id.contextDownload, R.drawable.ic_download,
                R.string.video_download_offline) {
                dialog.dismiss()
                onDownloadClick(video)
            }
            configureAction(content, R.id.contextShare, R.drawable.ic_share,
                R.string.share_video) {
                dialog.dismiss()
                onShareClick(video)
            }
            configureAction(content, R.id.contextAudioOnly, R.drawable.ic_audiotrack,
                R.string.video_audio_only) {
                dialog.dismiss()
                onAudioOnlyClick(video)
            }
            configureAction(content, R.id.contextDetails, R.drawable.ic_settings,
                R.string.video_details) {
                dialog.dismiss()
                onDetailsClick(video)
            }
        }

        private fun configureAction(
            content: View,
            rowId: Int,
            icon: Int,
            title: Int,
            tint: Int = R.color.video_icon_tint,
            action: () -> Unit,
        ) {
            val row = content.findViewById<View>(rowId)
            row.findViewById<android.widget.ImageView>(R.id.actionIcon).setImageResource(icon)
            row.findViewById<android.widget.ImageView>(R.id.actionIcon)
                .setColorFilter(androidx.core.content.ContextCompat.getColor(row.context, tint))
            row.findViewById<android.widget.TextView>(R.id.actionTitle).setText(title)
            if (tint == R.color.video_destructive) {
                row.findViewById<android.widget.TextView>(R.id.actionTitle)
                    .setTextColor(androidx.core.content.ContextCompat.getColor(row.context, tint))
            }
            row.setOnClickListener { action() }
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
