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
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isInvisible
import androidx.core.widget.NestedScrollView
import androidx.transition.TransitionManager
import com.google.android.material.tabs.TabLayout
import com.google.android.material.transition.MaterialFadeThrough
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
    private lateinit var recentAdapter: VideoAdapter
    private lateinit var favoritesAdapter: VideoAdapter
    private var backCallback: OnBackPressedCallback? = null
    private var currentTab = TAB_ALL
    private var selectedIds = emptySet<Long>()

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
        savedInstanceState?.let { saved ->
            currentTab = saved.getInt(KEY_TAB, TAB_ALL)
            selectedIds = saved.getLongArray(KEY_SELECTED)?.toSet() ?: selectedIds
        }
        loadGlassBackground(binding.glassBackground)

        mainActivity.setSupportActionBar(binding.appBarLayout.toolbar)
        binding.appBarLayout.title = getString(R.string.videos)
        binding.appBarLayout.toolbar.setBackgroundColor(
            ContextCompat.getColor(requireContext(), R.color.video_screen_background)
        )
        binding.appBarLayout.toolbar.setNavigationOnClickListener {
            findNavController().navigate(R.id.action_search, null, navOptions)
        }

        videoAdapter = createAdapter()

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
            val bottom = listBottomPadding(it)
            binding.recyclerView.updatePadding(bottom = bottom)
            binding.homePage.updatePadding(bottom = bottom)
            binding.shuffleButton.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = bottom + (16 * resources.displayMetrics.density).toInt()
            }
        }

        binding.recyclerView.apply {
            layoutManager = GridLayoutManager(requireContext(), gridColumnCount())
            adapter = videoAdapter
        }
        videoItemTouchHelper.attachToRecyclerView(binding.recyclerView)

        binding.grantPermissionButton.setOnClickListener {
            videoPermissionLauncher.launch(requiredVideoPermission())
        }

        setupHome()
        setupTabs()
        setupSelectionBar()
        setupShuffle()

        videosViewModel.videos.observe(viewLifecycleOwner) { showPage(animate = false) }
        videosViewModel.favoriteVideoIds.observe(viewLifecycleOwner) {
            videoAdapter.setFavoriteVideoIds(it)
            recentAdapter.setFavoriteVideoIds(it)
            favoritesAdapter.setFavoriteVideoIds(it)
            showPage(animate = false)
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

    private fun createAdapter(cardWidth: Int = 0) = VideoAdapter(
        onVideoClick = { video -> onVideoSelected(video) },
        onShareClick = { video -> shareVideo(video) },
        onDetailsClick = { video -> showVideoDetails(video) },
        onRemoveClick = ::removeVideoFromList,
        onFavoriteClick = { video -> videosViewModel.toggleFavorite(video.id) },
        onDownloadClick = { showToast(getString(R.string.video_download_already_local)) },
        onAudioOnlyClick = { video -> onVideoSelected(video, audioOnly = true) },
        onMoveClick = { holder ->
            // Reordering only makes sense in the full grid
            if (holder.bindingAdapter === videoAdapter && currentTab == TAB_ALL) {
                showToast(getString(R.string.video_move_mode_enabled))
                showSelectionBar()
                videoItemTouchHelper.startDrag(holder)
            } else {
                (holder.bindingAdapter as? VideoAdapter)?.setMoveMode(false)
                binding.tabs.getTabAt(TAB_ALL)?.select()
                videoAdapter.setMoveMode(true)
                showSelectionBar()
            }
        },
        onOrderChanged = videosViewModel::saveVideoOrder,
        onToggleSelect = { video -> toggleSelected(video.id) },
        cardWidth = cardWidth
    )

    private val allVideos: List<Video> get() = videosViewModel.videos.value.orEmpty()

    private fun selectedVideos() = allVideos.filter { it.id in selectedIds }

    private fun setupHome() {
        val width = (180 * resources.displayMetrics.density).toInt()
        recentAdapter = createAdapter(width)
        favoritesAdapter = createAdapter(width)
        binding.recentList.adapter = recentAdapter
        binding.favoritesList.adapter = favoritesAdapter
    }

    private fun setupTabs() {
        listOf(R.string.video_tab_home, R.string.video_tab_all, R.string.video_tab_selected)
            .forEach { binding.tabs.addTab(binding.tabs.newTab().setText(it), false) }
        binding.tabs.getTabAt(currentTab)?.select()
        binding.tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                videoAdapter.setMoveMode(false)
                currentTab = tab.position
                showPage(animate = true)
                updateSelectionBar()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            // A second tap on the grid tab picks how the grid looks
            override fun onTabReselected(tab: TabLayout.Tab) {
                if (tab.position == TAB_ALL) chooseLayout()
            }
        })
    }

    private fun showPage(animate: Boolean) {
        val current = _binding ?: return
        if (animate) {
            TransitionManager.beginDelayedTransition(current.pages, MaterialFadeThrough())
        }
        val videos = allVideos
        val home = currentTab == TAB_HOME
        current.homePage.isVisible = home
        current.recyclerView.isVisible = !home
        recentAdapter.submitVideos(videos.sortedByDescending { it.dateAdded }.take(10))
        val favorites = videosViewModel.favoriteVideoIds.value.orEmpty()
        val favoriteVideos = videos.filter { it.id in favorites }
        favoritesAdapter.submitVideos(favoriteVideos)
        current.favoritesTitle.isVisible = favoriteVideos.isNotEmpty()
        videoAdapter.submitVideos(if (currentTab == TAB_SELECTED) selectedVideos() else videos)
        updateEmptyAndPermissionState(videos)
        current.shuffleButton.show()
    }

    private fun toggleSelected(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
        onSelectionChanged()
    }

    private fun onSelectionChanged() {
        videoAdapter.selectedIds = selectedIds
        recentAdapter.selectedIds = selectedIds
        favoritesAdapter.selectedIds = selectedIds
        binding.tabs.getTabAt(TAB_SELECTED)?.text = if (selectedIds.isEmpty()) {
            getString(R.string.video_tab_selected)
        } else {
            getString(R.string.video_tab_selected_count, selectedIds.size)
        }
        if (currentTab == TAB_SELECTED) showPage(animate = false)
        updateSelectionBar()
    }

    private fun setupSelectionBar() {
        binding.selectionBar.inflateMenu(R.menu.menu_video_selection)
        binding.selectionBar.setNavigationOnClickListener { leaveSelection() }
        binding.selectionBar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.selection_share -> shareVideos(selectedVideos())
                R.id.selection_favorite -> {
                    val favorites = videosViewModel.favoriteVideoIds.value.orEmpty()
                    selectedIds.filterNot { it in favorites }
                        .forEach(videosViewModel::toggleFavorite)
                    leaveSelection()
                }
                R.id.selection_remove -> removeSelected()
                R.id.selection_all -> {
                    selectedIds = allVideos.map { it.id }.toSet()
                    onSelectionChanged()
                }
            }
            true
        }
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = leaveSelection()
        }.also { requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
        onSelectionChanged()
    }

    private fun leaveSelection() {
        videoAdapter.setMoveMode(false)
        selectedIds = emptySet()
        onSelectionChanged()
    }

    private fun updateSelectionBar() {
        if (selectedIds.isEmpty() && !videoAdapter.isMoveMode) hideSelectionBar()
        else showSelectionBar()
    }

    private fun showSelectionBar() {
        val bar = binding.selectionBar
        val moving = videoAdapter.isMoveMode
        bar.title = if (moving) {
            getString(R.string.video_move_reorder)
        } else {
            getString(R.string.video_selected_count, selectedIds.size)
        }
        bar.menu.setGroupVisible(0, !moving)
        bar.setNavigationIcon(if (moving) R.drawable.ic_done else R.drawable.ic_close)
        backCallback?.isEnabled = true
        if (bar.isVisible) return
        bar.isVisible = true
        bar.translationY = -resources.displayMetrics.density * 64
        bar.alpha = 0f
        bar.animate().translationY(0f).alpha(1f).setDuration(220L).withEndAction(null).start()
    }

    private fun hideSelectionBar() {
        val bar = _binding?.selectionBar ?: return
        backCallback?.isEnabled = false
        if (!bar.isVisible) return
        bar.animate().translationY(-bar.height.toFloat()).alpha(0f).setDuration(180L)
            .withEndAction { bar.isInvisible = true }.start()
    }

    private fun removeSelected() {
        val removed = selectedIds.toList()
        removed.forEach(videosViewModel::removeFromActiveList)
        leaveSelection()
        Snackbar.make(binding.recyclerView, R.string.video_remove_undo, Snackbar.LENGTH_LONG)
            .setAction(R.string.video_undo) {
                removed.forEach(videosViewModel::restoreToActiveList)
            }
            .show()
    }

    private fun shareVideos(videos: List<Video>) {
        if (videos.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "video/*"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM, ArrayList(videos.map { it.contentUri })
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, getString(R.string.share_video)))
    }

    /** One button that plays a random video, out of the way while the list scrolls. */
    private fun setupShuffle() {
        binding.shuffleButton.setOnClickListener {
            val pool = if (currentTab == TAB_SELECTED) selectedVideos() else allVideos
            pool.randomOrNull()?.let { onVideoSelected(it) }
        }
        binding.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val button = _binding?.shuffleButton ?: return
                if (dy > 0) button.hide() else if (dy < 0) button.show()
            }
        })
        binding.homePage.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, y, _, oldY ->
                val button = _binding?.shuffleButton ?: return@OnScrollChangeListener
                if (y > oldY) button.hide() else button.show()
            }
        )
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
        val nothingSelected = currentTab == TAB_SELECTED && selectedVideos().isEmpty()
        binding.emptyText.setText(
            if (nothingSelected) R.string.video_selected_empty else R.string.no_videos
        )
        binding.empty.isVisible = granted && (videos.isEmpty() || nothingSelected)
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
            binding.pages.updateLayoutParams<ViewGroup.MarginLayoutParams> {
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
                leaveSelection()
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, currentTab)
        outState.putLongArray(KEY_SELECTED, selectedIds.toLongArray())
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val KEY_VIDEO_LAYOUT = "video_layout"
        private const val KEY_TAB = "video_tab"
        private const val KEY_SELECTED = "video_selected"
        private const val TAB_HOME = 0
        private const val TAB_ALL = 1
        private const val TAB_SELECTED = 2
    }
}
