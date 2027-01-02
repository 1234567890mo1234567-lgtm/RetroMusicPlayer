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

import com.google.android.material.dialog.MaterialAlertDialogBuilder
import code.name.monkey.retromusic.extensions.showToast
import code.name.monkey.retromusic.fragments.browser.BrowserFragment
import kotlin.math.abs
import android.content.res.Configuration
import android.graphics.Color
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.navigation.fragment.NavHostFragment
import code.name.monkey.retromusic.views.CollapsibleEdgeNav
import code.name.monkey.retromusic.views.TopAppBarLayout
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import androidx.core.content.ContextCompat
import android.widget.SeekBar
import android.webkit.WebView
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.Menu
import android.view.MenuItem
import android.graphics.Rect
import android.view.View
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavOptions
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
        // Not a destination, only an id for the drawer row
        private const val JUMP_ROPE_ENTRY = -2
        private const val TELEGRAM_ENTRY = -3
        private const val SHARE_ENTRY = -104
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTaskDescriptionColorAuto()
        hideStatusBar()
        updateTabs()
        setupEdgeNav()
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
        val host = supportFragmentManager.findFragmentById(R.id.fragment_container) as NavHostFragment
        host.childFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: FragmentManager,
                    f: Fragment,
                    v: View,
                    savedInstanceState: Bundle?
                ) = decorateScreen(v)
            },
            false
        )
        navController.graph = navGraph
        navigationView.setupWithNavController(navController)
        navigationView.setOnItemSelectedListener { item ->
            openTab(item.itemId)
            true
        }
        // Scroll Fragment to top
        navigationView.setOnItemReselectedListener {
            currentFragment(R.id.fragment_container).apply {
                if (this is IScrollHelper) {
                    scrollToTop()
                }
            }
        }
        navController.addOnDestinationChangedListener { _, destination, _ ->
            edgeNav.setEntries(quickEntries(), destination.id)
            if (destination.id == navGraph.startDestinationId) {
                currentFragment(R.id.fragment_container)?.enterTransition = null
            }
            when (destination.id) {
                R.id.action_home, R.id.action_song, R.id.action_album, R.id.action_artist, R.id.action_folder, R.id.action_playlist, R.id.action_genre, R.id.action_video, R.id.action_terminal, R.id.action_web, R.id.action_downloads, R.id.action_search -> {
                    // Save the last tab
                    if (PreferenceUtil.rememberLastTab) {
                        saveTab(destination.id)
                    }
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

    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeAllowed = false
    private var swiping = false
    private var fromEdge = false
    private var edgeSwiping = false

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
                val zone = CollapsibleEdgeNav.EDGE_SWIPE_ZONE * resources.displayMetrics.density
                fromEdge = !edgeNav.isOpen &&
                    getBottomSheetBehavior().state == BottomSheetBehavior.STATE_COLLAPSED &&
                    if (edgeNav.onRightEdge) {
                        event.rawX > window.decorView.width - zone
                    } else {
                        event.rawX < zone
                    }
                if (fromEdge) edgeNav.wake()
            }

            MotionEvent.ACTION_POINTER_DOWN -> swipeAllowed = false

            MotionEvent.ACTION_MOVE -> {
                if (swiping) return true
                val slop = ViewConfiguration.get(this).scaledTouchSlop * 3
                if (!edgeNav.isOpen && abs(dy) > slop && abs(dy) > abs(dx)) edgeNav.hideForScroll()
                val inwards = if (edgeNav.onRightEdge) -dx else dx
                val openDistance = CollapsibleEdgeNav.SWIPE_OPEN_DISTANCE *
                    resources.displayMetrics.density
                if (fromEdge && inwards > openDistance && inwards > abs(dy)) {
                    fromEdge = false
                    swipeAllowed = false
                    swiping = true
                    edgeSwiping = true
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    showSideMenu()
                    return true
                }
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
                    if (!edgeSwiping && event.actionMasked == MotionEvent.ACTION_UP &&
                        abs(dx) > distance
                    ) {
                        onTabSwipe(dx)
                    }
                    edgeSwiping = false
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
        // Leave the mini player and the open drawer alone
        if (edgeNav.isOpen) return false
        val bounds = Rect()
        for (id in listOf(R.id.slidingPanel)) {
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

    private fun tabEntries(): List<CollapsibleEdgeNav.Entry> {
        val menu = navigationView.menu
        return (0 until menu.size()).map {
            val item = menu.getItem(it)
            CollapsibleEdgeNav.Entry(item.itemId, item.title ?: "", item.icon)
        }
    }

    private fun navEntries(): List<CollapsibleEdgeNav.Entry> {
        val tabs = tabEntries()
        fun entry(id: Int, title: Int, icon: Int) = CollapsibleEdgeNav.Entry(
            id, getString(title), ContextCompat.getDrawable(this, icon)
        )
        // Listed even when their tab is switched off, so that they can always be found
        val extras = listOf(
            entry(R.id.action_downloads, R.string.downloads, R.drawable.ic_download),
            entry(R.id.action_terminal, R.string.ytdlp_terminal, R.drawable.ic_terminal),
            entry(R.id.settings_fragment, R.string.action_settings, R.drawable.ic_settings),
            entry(R.id.action_running_mode, R.string.running_mode, R.drawable.ic_run),
            entry(JUMP_ROPE_ENTRY, R.string.jump_rope, R.drawable.ic_jump_rope),
            entry(TELEGRAM_ENTRY, R.string.download_filter_telegram, R.drawable.ic_telegram_white)
        )
        return tabs + extras.filter { extra -> tabs.none { it.id == extra.id } }
    }

    private fun openDestination(id: Int) {
        val controller = findNavController(R.id.fragment_container)
        val current = controller.currentDestination?.id
        if (id == R.id.action_running_mode) {
            startActivity(Intent(this, RunActivity::class.java))
        } else if (id == SHARE_ENTRY) {
            shareCurrent()
        } else if (id == TELEGRAM_ENTRY) {
            startActivity(Intent(this, TelegramLoginActivity::class.java))
        } else if (id == JUMP_ROPE_ENTRY) {
            startActivity(Intent(this, JumpRopeActivity::class.java))
        } else if (id == R.id.action_downloads && tabIndex(id) < 0) {
            startActivity(Intent(this, DownloadQueueActivity::class.java))
        } else if (id == R.id.action_terminal && tabIndex(id) < 0) {
            startActivity(Intent(this, YtDlpTerminalActivity::class.java))
        } else if (id == current) {
            (currentFragment(R.id.fragment_container) as? IScrollHelper)?.scrollToTop()
        } else if (id == R.id.settings_fragment) {
            controller.navigate(id)
        } else {
            if (current == R.id.settings_fragment) controller.popBackStack()
            navigationView.selectedItemId = id
        }
    }

    /** The five core actions of the arc. Everything else is behind its "more" button. */
    private fun quickEntries(): List<CollapsibleEdgeNav.Entry> {
        fun entry(id: Int, title: Int, icon: Int) = CollapsibleEdgeNav.Entry(
            id, getString(title), ContextCompat.getDrawable(this, icon)
        )
        return listOf(
            entry(R.id.action_downloads, R.string.downloads, R.drawable.ic_download),
            entry(R.id.action_song, R.string.songs, R.drawable.ic_audiotrack),
            entry(R.id.action_terminal, R.string.ytdlp_terminal, R.drawable.ic_terminal),
            entry(R.id.settings_fragment, R.string.action_settings, R.drawable.ic_settings),
            entry(SHARE_ENTRY, R.string.action_share, R.drawable.ic_share)
        )
    }

    private fun showAllDestinations() {
        val entries = navEntries()
        MaterialAlertDialogBuilder(this)
            .setItems(entries.map { it.title }.toTypedArray()) { _, index ->
                openDestination(entries[index].id)
            }
            .show()
    }

    /** Shares the open web page, or else the song that is playing. */
    private fun shareCurrent() {
        val host = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val page = (host?.childFragmentManager?.primaryNavigationFragment as? BrowserFragment)
            ?.pageUrl()
        val text = page ?: MusicPlayerRemote.currentSong
            .takeIf { MusicPlayerRemote.playingQueue.isNotEmpty() }
            ?.let { "${it.title} — ${it.artistName}" }
        if (text == null) {
            showToast(R.string.nothing_to_share)
            return
        }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }

    fun showQuickMenu(right: Boolean, windowY: Int) {
        val current = findNavController(R.id.fragment_container).currentDestination?.id
        edgeNav.setEntries(quickEntries(), current)
        edgeNav.openAt(right, windowY)
    }

    private fun showSideMenu() {
        val current = findNavController(R.id.fragment_container).currentDestination?.id
        edgeNav.setEntries(quickEntries(), current)
        edgeNav.open()
    }

    private fun setupEdgeNav() {
        edgeNav.onSelect = ::openDestination
        edgeNav.onMore = ::showAllDestinations
        edgeNav.backdrop = {
            listOfNotNull(findViewById<View>(R.id.fragment_container), slidingPanel)
        }
        // The handle and swipes open the drawer too, so fill it as soon as it opens
        var backCallback: OnBackPressedCallback? = null
        edgeNav.onOpenChanged = { open ->
            backCallback?.remove()
            backCallback = null
            if (open) {
                backCallback = object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() = edgeNav.close()
                }.also { onBackPressedDispatcher.addCallback(this, it) }
            }
        }
    }

    // Keeps the top of every tab screen clean: no menu button, title or chip row
    private fun decorateScreen(view: View) {
        val destination = findNavController(R.id.fragment_container).currentDestination?.id ?: return
        val isTab = tabIndex(destination) >= 0
        if (!isTab && destination != R.id.settings_fragment) return
        val appBar = view.findViewById<AppBarLayout>(R.id.appBarLayout) ?: return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        if (night) {
            view.setBackgroundResource(R.drawable.bg_ambient)
            appBar.setBackgroundColor(Color.TRANSPARENT)
        }
        val toolbar = (appBar as? TopAppBarLayout)?.toolbar ?: view.findViewById<Toolbar>(R.id.toolbar)
        if (night) toolbar?.setBackgroundColor(Color.TRANSPARENT)
        if (isTab) {
            (appBar as? TopAppBarLayout)?.title = ""
            toolbar?.navigationIcon = null
            view.findViewById<View>(R.id.appNameText)?.visibility = View.GONE
        }
    }

    // On tab screens only search and cast stay in the top bar
    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val result = super.onPrepareOptionsMenu(menu)
        val destination = findNavController(R.id.fragment_container).currentDestination?.id
        if (tabIndex(destination) >= 0) {
            for (index in 0 until menu.size()) {
                val item = menu.getItem(index)
                if (item.itemId != R.id.action_search && item.itemId != R.id.action_cast) {
                    item.isVisible = false
                }
            }
        }
        return result
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_search) {
            findNavController(R.id.fragment_container).navigate(R.id.action_search)
            return true
        }
        if (item.itemId == R.id.action_running_mode) {
            startActivity(Intent(this, RunActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /** Switches tabs, sliding the old screen out and the new one in at the same time. */
    private fun openTab(id: Int) {
        val controller = findNavController(R.id.fragment_container)
        val current = controller.currentDestination?.id
        if (id == current) return
        val from = tabIndex(current)
        val rtl = window.decorView.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val forward = from < 0 || (tabIndex(id) > from) != rtl
        val options = NavOptions.Builder()
            .setLaunchSingleTop(true)
            .setRestoreState(true)
            .setPopUpTo(controller.graph.startDestinationId, inclusive = false, saveState = true)
            .setEnterAnim(if (forward) R.anim.tab_enter_right else R.anim.tab_enter_left)
            .setExitAnim(if (forward) R.anim.tab_exit_left else R.anim.tab_exit_right)
            .setPopEnterAnim(R.anim.tab_enter_left)
            .setPopExitAnim(R.anim.tab_exit_right)
            .build()
        controller.navigate(id, null, options)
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
