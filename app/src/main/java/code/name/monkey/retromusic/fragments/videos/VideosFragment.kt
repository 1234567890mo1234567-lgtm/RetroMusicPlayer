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
package code.name.monkey.retromusic.fragments.videos

import code.name.monkey.retromusic.extensions.loadGlassBackground
import code.name.monkey.retromusic.extensions.listBottomPadding
import code.name.monkey.retromusic.adapter.video.VideoLayoutMode
import androidx.core.view.updatePadding
import android.content.Context
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import code.name.monkey.retromusic.activities.DownloadActivity
import code.name.monkey.retromusic.activities.DownloadQueueActivity
import code.name.monkey.retromusic.activities.DownloadSearchActivity
import code.name.monkey.retromusic.activities.YtDlpTerminalActivity
import code.name.monkey.retromusic.activities.VideoPlayerActivity
import code.name.monkey.appthemehelper.common.ATHToolbarActivity
import code.name.monkey.appthemehelper.util.ToolbarContentTintHelper
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.adapter.video.VideoAdapter
import code.name.monkey.retromusic.databinding.FragmentVideosBinding
import code.name.monkey.retromusic.extensions.dip
import code.name.monkey.retromusic.extensions.materialDialog
import code.name.monkey.retromusic.extensions.showToast
import code.name.monkey.retromusic.fragments.base.AbsMainActivityFragment
import code.name.monkey.retromusic.interfaces.IScrollHelper
import code.name.monkey.retromusic.model.Video
import com.google.android.material.snackbar.Snackbar
import org.koin.androidx.viewmodel.ext.android.viewModel

class VideosFragment : AbsMainActivityFragment(R.layout.fragment_videos), IScrollHelper {

    private var _binding: FragmentVideosBinding? = null
    private val binding get() = _binding!!

    private val videosViewModel: VideosViewModel by viewModel()
    private lateinit var videoAdapter: VideoAdapter
    private lateinit var videoItemTouchHelper: ItemTouchHelper

    private val videoPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                binding.permissionContainer.isVisible = false
                videosViewModel.loadVideos()
            } else {
                updateEmptyAndPermissionState(emptyList())
            }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentVideosBinding.bind(view)
        loadGlassBackground(binding.glassBackground)

        mainActivity.setSupportActionBar(binding.appBarLayout.toolbar)
        binding.appBarLayout.title = getString(R.string.videos)
        binding.appBarLayout.toolbar.setBackgroundColor(
            ContextCompat.getColor(requireContext(), R.color.video_screen_background)
        )
        binding.appBarLayout.toolbar.setNavigationOnClickListener {
            findNavController().navigate(R.id.action_search, null, navOptions)
        }

        videoAdapter = VideoAdapter(
            onVideoClick = { video -> onVideoSelected(video) },
            onShareClick = { video -> shareVideo(video) },
            onDetailsClick = { video -> showVideoDetails(video) },
            onRemoveClick = ::removeVideoFromList,
            onFavoriteClick = { video -> videosViewModel.toggleFavorite(video.id) },
            onDownloadClick = { showToast(getString(R.string.video_download_already_local)) },
            onAudioOnlyClick = { video -> onVideoSelected(video, audioOnly = true) },
            onMoveClick = { holder ->
                showToast(getString(R.string.video_move_mode_enabled))
                videoItemTouchHelper.startDrag(holder)
            },
            onOrderChanged = videosViewModel::saveVideoOrder
        )

        videoItemTouchHelper = ItemTouchHelper(
            object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN or
                    ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
                0
            ) {
                override fun isLongPressDragEnabled(): Boolean = false

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    val fromPosition = viewHolder.bindingAdapterPosition
                    val toPosition = target.bindingAdapterPosition
                    if (fromPosition == RecyclerView.NO_POSITION ||
                        toPosition == RecyclerView.NO_POSITION
                    ) return false
                    videoAdapter.moveItem(fromPosition, toPosition)
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
            }
        )

        videoAdapter.layoutMode = savedLayoutMode()
        libraryViewModel.getFabMargin().observe(viewLifecycleOwner) {
            binding.recyclerView.updatePadding(bottom = listBottomPadding(it))
        }

        binding.recyclerView.apply {
            layoutManager = GridLayoutManager(requireContext(), gridColumnCount())
            adapter = videoAdapter
        }
        videoItemTouchHelper.attachToRecyclerView(binding.recyclerView)

        binding.grantPermissionButton.setOnClickListener {
            videoPermissionLauncher.launch(requiredVideoPermission())
        }

        videosViewModel.videos.observe(viewLifecycleOwner) { videos ->
            videoAdapter.submitVideos(videos)
            updateEmptyAndPermissionState(videos)
        }
        videosViewModel.favoriteVideoIds.observe(viewLifecycleOwner) {
            videoAdapter.setFavoriteVideoIds(it)
        }

        checkForMargins()
        refreshIfPermitted()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _binding?.let { loadGlassBackground(it.glassBackground) }
    }

    override fun onPlayingMetaChanged() {
        super.onPlayingMetaChanged()
        _binding?.let { loadGlassBackground(it.glassBackground) }
    }

    override fun onResume() {
        super.onResume()
        checkForMargins()
        refreshIfPermitted()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        (binding.recyclerView.layoutManager as? GridLayoutManager)?.spanCount =
            gridColumnCount()
    }

    private fun gridColumnCount(): Int =
        videoAdapter.layoutMode.columns(resources.configuration.screenWidthDp)

    private val layoutPreferences
        get() = requireContext().getSharedPreferences("retro_plus_layouts", Context.MODE_PRIVATE)

    private fun savedLayoutMode(): VideoLayoutMode =
        VideoLayoutMode.values().firstOrNull {
            it.name == layoutPreferences.getString(KEY_VIDEO_LAYOUT, null)
        } ?: VideoLayoutMode.SPACIOUS

    private fun chooseLayout() {
        val modes = VideoLayoutMode.values()
        materialDialog(R.string.layout_choose)
            .setSingleChoiceItems(
                modes.map { getString(it.titleRes) }.toTypedArray(),
                videoAdapter.layoutMode.ordinal
            ) { dialog, which ->
                layoutPreferences.edit().putString(KEY_VIDEO_LAYOUT, modes[which].name).apply()
                videoAdapter.layoutMode = modes[which]
                (binding.recyclerView.layoutManager as? GridLayoutManager)?.spanCount =
                    gridColumnCount()
                dialog.dismiss()
            }
            .show()
    }

    private fun requiredVideoPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun hasVideoPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            requireContext(),
            requiredVideoPermission()
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun refreshIfPermitted() {
        if (hasVideoPermission()) {
            binding.permissionContainer.isVisible = false
            videosViewModel.loadVideos()
        } else {
            videoAdapter.submitVideos(emptyList())
            binding.empty.isVisible = false
            binding.permissionContainer.isVisible = true
        }
    }

    private fun updateEmptyAndPermissionState(videos: List<Video>) {
        val granted = hasVideoPermission()
        binding.permissionContainer.isVisible = !granted
        binding.empty.isVisible = granted && videos.isEmpty()
    }

    private fun onVideoSelected(video: Video, audioOnly: Boolean = false) {
        startActivity(
            Intent(requireContext(), VideoPlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(VideoPlayerActivity.EXTRA_VIDEO_URI, video.contentUri)
                putExtra(VideoPlayerActivity.EXTRA_VIDEO_TITLE, video.title)
                putExtra(VideoPlayerActivity.EXTRA_VIDEO_WIDTH, video.width)
                putExtra(VideoPlayerActivity.EXTRA_VIDEO_HEIGHT, video.height)
                putExtra(VideoPlayerActivity.EXTRA_AUDIO_ONLY, audioOnly)
            }
        )
    }

    private fun removeVideoFromList(video: Video) {
        videosViewModel.removeFromActiveList(video.id)
        Snackbar.make(binding.recyclerView, R.string.video_remove_undo, Snackbar.LENGTH_LONG)
            .setAction(R.string.video_undo) {
                videosViewModel.restoreToActiveList(video.id)
            }
            .show()
    }

    private fun shareVideo(video: Video) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, video.contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.share_video)))
    }

    private fun showVideoDetails(video: Video) {
        val details = buildString {
            append(getString(R.string.video_label_title)).append(": ").append(video.title).append('\n')
            if (video.bucketName.isNotBlank()) {
                append(getString(R.string.folders)).append(": ").append(video.bucketName).append('\n')
            }
            if (video.duration > 0L) {
                append(getString(R.string.label_track_length)).append(": ")
                    .append(VideoAdapter.formatDuration(video.duration)).append('\n')
            }
            if (video.width > 0 && video.height > 0) {
                append(video.width).append('x').append(video.height).append('\n')
            }
            if (video.size > 0L) {
                append(getString(R.string.label_file_size)).append(": ")
                    .append(Formatter.formatFileSize(requireContext(), video.size)).append('\n')
            }
            if (video.data.isNotBlank()) {
                append(video.data)
            }
        }
        materialDialog(R.string.video_details)
            .setMessage(details.trim())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun checkForMargins() {
        if (mainActivity.isBottomNavVisible) {
            binding.recyclerView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = dip(R.dimen.bottom_nav_height)
            }
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.menu_videos, menu)
        ToolbarContentTintHelper.handleOnCreateOptionsMenu(
            requireContext(),
            binding.appBarLayout.toolbar,
            menu,
            ATHToolbarActivity.getToolbarBackgroundColor(binding.appBarLayout.toolbar)
        )
    }

    override fun onPrepareMenu(menu: Menu) {
        super.onPrepareMenu(menu)
        menu.findItem(R.id.action_done_reordering)?.isVisible = videoAdapter.isMoveMode
        val sort = videosViewModel.sortOrder.value ?: VideoSortOrder.DATE_DESC
        when (sort) {
            VideoSortOrder.DATE_DESC -> menu.findItem(R.id.action_video_sort_date)?.isChecked = true
            VideoSortOrder.TITLE_ASC -> menu.findItem(R.id.action_video_sort_title)?.isChecked = true
            VideoSortOrder.DURATION_DESC -> menu.findItem(R.id.action_video_sort_duration)?.isChecked = true
            VideoSortOrder.SIZE_DESC -> menu.findItem(R.id.action_video_sort_size)?.isChecked = true
        }
        ToolbarContentTintHelper.handleOnPrepareOptionsMenu(
            requireActivity(),
            binding.appBarLayout.toolbar
        )
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_video_layout -> {
                chooseLayout()
                true
            }
            R.id.action_video_refresh -> {
                refreshIfPermitted()
                true
            }
            R.id.action_done_reordering -> {
                videoAdapter.setMoveMode(false)
                true
            }
            R.id.action_download_link -> {
                startActivity(Intent(requireContext(), DownloadActivity::class.java))
                true
            }
            R.id.action_downloads -> {
                startActivity(Intent(requireContext(), DownloadQueueActivity::class.java))
                true
            }
            R.id.action_search_downloads -> {
                startActivity(Intent(requireContext(), DownloadSearchActivity::class.java))
                true
            }
            R.id.action_ytdlp_terminal -> {
                startActivity(Intent(requireContext(), YtDlpTerminalActivity::class.java))
                true
            }
            R.id.action_video_sort_date -> {
                videosViewModel.setSortOrder(VideoSortOrder.DATE_DESC)
                true
            }
            R.id.action_video_sort_title -> {
                videosViewModel.setSortOrder(VideoSortOrder.TITLE_ASC)
                true
            }
            R.id.action_video_sort_duration -> {
                videosViewModel.setSortOrder(VideoSortOrder.DURATION_DESC)
                true
            }
            R.id.action_video_sort_size -> {
                videosViewModel.setSortOrder(VideoSortOrder.SIZE_DESC)
                true
            }
            R.id.action_settings -> {
                findNavController().navigate(R.id.settings_fragment, null, navOptions)
                true
            }
            else -> false
        }
    }

    override fun scrollToTop() {
        binding.recyclerView.scrollToPosition(0)
        binding.appBarLayout.setExpanded(true)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val KEY_VIDEO_LAYOUT = "video_layout"
    }
}
