/*
 * Copyright (c) 2020 Hemanth Savarla.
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
 *
 */
package code.name.monkey.retromusic.activities

import kotlin.math.abs
import com.google.android.material.sidesheet.SideSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.bottomsheet.BottomSheetBehavior
import androidx.core.content.ContextCompat
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.LinearLayout
import android.webkit.WebView
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.MenuItem
import android.view.Gravity
import android.graphics.drawable.Drawable
import android.graphics.Rect
import android.view.animation.DecelerateInterpolator
import android.view.View
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.lifecycle.lifecycleScope
import androidx.navigation.contains
import androidx.navigation.ui.setupWithNavController
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadActivity
import code.name.monkey.retromusic.activities.base.AbsCastActivity
import code.name.monkey.retromusic.extensions.*
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.helper.SearchQueryHelper.getSongs
import code.name.monkey.retromusic.interfaces.IScrollHelper
import code.name.monkey.retromusic.model.CategoryInfo
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.repository.PlaylistSongsLoader
import code.name.monkey.retromusic.service.MusicService
import code.name.monkey.retromusic.util.AppRater
import code.name.monkey.retromusic.util.PreferenceUtil
import code.name.monkey.retromusic.util.logE
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get

class MainActivity : AbsCastActivity() {
    companion object {
        const val TAG = "MainActivity"
        const val EXPAND_PANEL = "expand_panel"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTaskDescriptionColorAuto()
        hideStatusBar()
        updateTabs()
        AppRater.appLaunched(this)

        setupNavigationController()
        handleSharedLink(intent)

        WhatsNewFragment.showChangeLog(this)
    }

    private fun setupNavigationController() {
        val navController = findNavController(R.id.fragment_container)
        val navInflater = navController.navInflater
        val navGraph = navInflater.inflate(R.navigation.main_graph)

        val categoryInfo: CategoryInfo = PreferenceUtil.libraryCategory.first { it.visible }
        if (categoryInfo.visible) {
            if (!navGraph.contains(PreferenceUtil.lastTab)) PreferenceUtil.lastTab =
                categoryInfo.category.id
            navGraph.setStartDestination(
                if (PreferenceUtil.rememberLastTab) {
                    PreferenceUtil.lastTab.let {
                        if (it == 0) {
                            categoryInfo.category.id
                        } else {
                            it
                        }
                    }
                } else categoryInfo.category.id
            )
        }
        navController.graph = navGraph
        navigationView.setupWithNavController(navController)
        // Scroll Fragment to top
        navigationView.setOnItemReselectedListener {
            currentFragment(R.id.fragment_container).apply {
                if (this is IScrollHelper) {
                    scrollToTop()
                }
            }
        }
        navController.addOnDestinationChangedListener { _, destination, _ ->
            if (destination.id == navGraph.startDestinationId) {
                currentFragment(R.id.fragment_container)?.enterTransition = null
            }
            when (destination.id) {
                R.id.action_home, R.id.action_song, R.id.action_album, R.id.action_artist, R.id.action_folder, R.id.action_playlist, R.id.action_genre, R.id.action_video, R.id.action_terminal, R.id.action_web, R.id.action_search -> {
                    // Save the last tab
                    if (PreferenceUtil.rememberLastTab) {
                        saveTab(destination.id)
                    }
                    animateTabChange(destination.id)
                    // Show Bottom Navigation Bar
                    setBottomNavVisibility(visible = true, animate = true)
                }
                R.id.playing_queue_fragment -> {
                    setBottomNavVisibility(visible = false, hideBottomSheet = true)
                }
                else -> setBottomNavVisibility(
                    visible = false,
                    animate = true
                ) // Hide Bottom Navigation Bar
            }
        }
    }

    private var lastTabIndex = -1
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeAllowed = false
    private var swiping = false

    // A sideways swipe over a tab moves to the next one. Past the first tab it opens the side menu.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val dx = event.rawX - swipeStartX
        val dy = event.rawY - swipeStartY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = event.rawX
                swipeStartY = event.rawY
                swiping = false
                swipeAllowed = canSwipeFrom(event.rawX.toInt(), event.rawY.toInt())
            }

            MotionEvent.ACTION_POINTER_DOWN -> swipeAllowed = false

            MotionEvent.ACTION_MOVE -> {
                if (swiping) return true
                val slop = ViewConfiguration.get(this).scaledTouchSlop * 3
                if (swipeAllowed && abs(dy) > slop) {
                    swipeAllowed = abs(dx) > abs(dy) * 2
                }
                if (swipeAllowed && abs(dx) > slop && abs(dx) > abs(dy) * 2) {
                    swiping = true
                    // Cancel the press so that the item under the finger is not clicked
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (swiping) {
                    swiping = false
                    val distance = 72 * resources.displayMetrics.density
                    if (event.actionMasked == MotionEvent.ACTION_UP && abs(dx) > distance) {
                        onTabSwipe(dx)
                    }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun tabIndex(id: Int?): Int {
        val menu = navigationView.menu
        return (0 until menu.size()).indexOfFirst { menu.getItem(it).itemId == id }
    }

    private fun canSwipeFrom(x: Int, y: Int): Boolean {
        val destination = findNavController(R.id.fragment_container).currentDestination?.id
        if (tabIndex(destination) < 0) return false
        if (getBottomSheetBehavior().state != BottomSheetBehavior.STATE_COLLAPSED) return false
        // Leave the mini player and the bottom bar alone
        val bounds = Rect()
        for (id in listOf(R.id.slidingPanel, R.id.navigationView)) {
            val view = findViewById<View>(id) ?: continue
            if (view.isShown && view.getGlobalVisibleRect(bounds) && bounds.contains(x, y)) {
                return false
            }
        }
        return !hasSidewaysContent(findViewById(R.id.fragment_container), x, y)
    }

    private fun hasSidewaysContent(view: View, x: Int, y: Int): Boolean {
        val bounds = Rect()
        if (!view.isShown || !view.getGlobalVisibleRect(bounds) || !bounds.contains(x, y)) {
            return false
        }
        // Web pages, sliders and horizontal lists use sideways swipes themselves
        if (view is WebView || view is SeekBar || view.canScrollHorizontally(1) ||
            view.canScrollHorizontally(-1)
        ) {
            return true
        }
        return view is ViewGroup &&
            (0 until view.childCount).any { hasSidewaysContent(view.getChildAt(it), x, y) }
    }

    private fun onTabSwipe(dx: Float) {
        val rtl = window.decorView.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val step = if ((dx < 0) != rtl) 1 else -1
        val current = tabIndex(findNavController(R.id.fragment_container).currentDestination?.id)
        val next = current + step
        if (next < 0) {
            showSideMenu()
        } else if (next < navigationView.menu.size()) {
            navigationView.selectedItemId = navigationView.menu.getItem(next).itemId
        }
    }

    private fun showSideMenu() {
        val sheet = SideSheetDialog(this)
        sheet.setSheetEdge(Gravity.START)
        val padding = (12 * resources.displayMetrics.density).toInt()
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding * 4, padding, padding)
        }

        fun addEntry(title: CharSequence, icon: Drawable?, action: () -> Unit) {
            val button = MaterialButton(
                this, null, androidx.appcompat.R.attr.borderlessButtonStyle
            )
            button.text = title
            button.icon = icon
            button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            button.setOnClickListener {
                sheet.dismiss()
                action()
            }
            list.addView(
                button,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            button.popIn(list.childCount * 40L)
        }

        val menu = navigationView.menu
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            addEntry(item.title ?: continue, item.icon?.constantState?.newDrawable()?.mutate()) {
                navigationView.selectedItemId = item.itemId
            }
        }
        addEntry(getString(R.string.running_mode), null) {
            startActivity(Intent(this, RunActivity::class.java))
        }
        addEntry(
            getString(R.string.action_settings),
            ContextCompat.getDrawable(this, R.drawable.ic_settings)
        ) {
            findNavController(R.id.fragment_container).navigate(R.id.settings_fragment)
        }
        sheet.setContentView(ScrollView(this).apply { addView(list) })
        sheet.show()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_running_mode) {
            startActivity(Intent(this, RunActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun animateTabChange(id: Int) {
        val menu = navigationView.menu
        val index = (0 until menu.size()).indexOfFirst { menu.getItem(it).itemId == id }
        if (index < 0) return
        val previous = lastTabIndex
        lastTabIndex = index
        if (previous < 0 || previous == index) return
        navigationView.findViewById<View>(id)?.popIn()
        val container = findViewById<View>(R.id.fragment_container)
        var direction = if (index > previous) 1 else -1
        if (container.layoutDirection == View.LAYOUT_DIRECTION_RTL) direction = -direction
        container.animate().cancel()
        container.translationX = direction * container.width * 0.25f
        container.alpha = 0.2f
        container.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(300L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun saveTab(id: Int) {
        if (PreferenceUtil.libraryCategory.firstOrNull { it.category.id == id }?.visible == true) {
            PreferenceUtil.lastTab = id
        }
    }

    private fun handleSharedLink(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
        if (!sharedText.isNullOrBlank()) {
            startActivity(
                Intent(this, DownloadActivity::class.java)
                    .putExtra(DownloadActivity.EXTRA_SHARED_URL, sharedText)
            )
        }
        setIntent(Intent())
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            handleSharedLink(intent)
        }
        val expand = intent?.extra<Boolean>(EXPAND_PANEL)?.value ?: false
        if (expand && PreferenceUtil.isExpandPanel) {
            fromNotification = true
            slidingPanel.bringToFront()
            expandPanel()
            intent?.removeExtra(EXPAND_PANEL)
        }

    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        intent ?: return
        handlePlaybackIntent(intent)
    }

    @Suppress("deprecation")
    private fun handlePlaybackIntent(intent: Intent) {
        lifecycleScope.launch(IO) {
            val uri: Uri? = intent.data
            val mimeType: String? = intent.type
            var handled = false
            if (intent.action != null &&
                intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
            ) {
                val songs: List<Song> = getSongs(intent.extras!!)
                if (MusicPlayerRemote.shuffleMode == MusicService.SHUFFLE_MODE_SHUFFLE) {
                    MusicPlayerRemote.openAndShuffleQueue(songs, true)
                } else {
                    MusicPlayerRemote.openQueue(songs, 0, true)
                }
                handled = true
            }
            if (uri != null && uri.toString().isNotEmpty()) {
                MusicPlayerRemote.playFromUri(this@MainActivity, uri)
                handled = true
            } else if (MediaStore.Audio.Playlists.CONTENT_TYPE == mimeType) {
                val id = parseLongFromIntent(intent, "playlistId", "playlist")
                if (id >= 0L) {
                    val position: Int = intent.getIntExtra("position", 0)
                    val songs: List<Song> = PlaylistSongsLoader.getPlaylistSongList(get(), id)
                    MusicPlayerRemote.openQueue(songs, position, true)
                    handled = true
                }
            } else if (MediaStore.Audio.Albums.CONTENT_TYPE == mimeType) {
                val id = parseLongFromIntent(intent, "albumId", "album")
                if (id >= 0L) {
                    val position: Int = intent.getIntExtra("position", 0)
                    val songs = libraryViewModel.albumById(id).songs
                    MusicPlayerRemote.openQueue(
                        songs,
                        position,
                        true
                    )
                    handled = true
                }
            } else if (MediaStore.Audio.Artists.CONTENT_TYPE == mimeType) {
                val id = parseLongFromIntent(intent, "artistId", "artist")
                if (id >= 0L) {
                    val position: Int = intent.getIntExtra("position", 0)
                    val songs: List<Song> = libraryViewModel.artistById(id).songs
                    MusicPlayerRemote.openQueue(
                        songs,
                        position,
                        true
                    )
                    handled = true
                }
            }
            if (handled) {
                setIntent(Intent())
            }
        }
    }

    private fun parseLongFromIntent(
        intent: Intent,
        longKey: String,
        stringKey: String,
    ): Long {
        var id = intent.getLongExtra(longKey, -1)
        if (id < 0) {
            val idString = intent.getStringExtra(stringKey)
            if (idString != null) {
                try {
                    id = idString.toLong()
                } catch (e: NumberFormatException) {
                    logE(e)
                }
            }
        }
        return id
    }
}
