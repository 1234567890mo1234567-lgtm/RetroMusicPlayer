/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 */
package code.name.monkey.retromusic.activities

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.content.res.Configuration
import android.util.Rational
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.SeekBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityVideoPlayerBinding
import code.name.monkey.retromusic.fragments.videos.VideosViewModel
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.helper.VideoBookmarks
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class VideoPlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoPlayerBinding
    private var player: ExoPlayer? = null
    private var isFullscreen = false
    private var resumeVideoOnReturn = false
    private var pausedMusicOnEntry = false
    private var videoUri: Uri? = null
    private var audioOnly = false
    private var isLocked = false
    private var controlsVisible = true
    private var hint: android.widget.Toast? = null
    private var playlist: List<Uri> = emptyList()
    private val sleepTask = Runnable { player?.pause() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideControlsTask = Runnable { setControlsVisible(false) }
    private val progressUpdateTask = object : Runnable {
        override fun run() {
            updatePlaybackProgress()
            mainHandler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val uri = getParcelableExtra(EXTRA_VIDEO_URI) ?: intent.data
        videoUri = uri
        val title = intent.getStringExtra(EXTRA_VIDEO_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: uri?.let(::getVideoTitle)
            ?: getString(R.string.videos)
        val width = intent.getIntExtra(EXTRA_VIDEO_WIDTH, 0)
        val height = intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 0)
        audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)

        binding.videoTitle.text = title
        setupTopBar()
        binding.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.fullscreenButton.setOnClickListener { toggleFullscreen() }
        binding.pipButton.setOnClickListener { enterPictureInPicture() }
        binding.speedButton.setOnClickListener { showOptionsMenu() }
        binding.audioOnlyButton.setOnClickListener { toggleAudioOnly() }
        binding.centerPlayPauseButton.setOnClickListener { togglePlayback() }
        binding.seekBackwardButton.setOnClickListener { seekBy(-SEEK_BACKWARD_MS) }
        binding.seekForwardButton.setOnClickListener { seekBy(SEEK_FORWARD_MS) }
        binding.favoriteButton.setOnClickListener { toggleFavorite() }
        binding.shareButton.setOnClickListener { shareVideo() }
        binding.settingsButton.setOnClickListener { showOptionsMenu() }
        binding.captionsButton.setOnClickListener { toggleCaptions() }
        binding.videoSeekBar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val duration = player?.duration ?: return
                        if (duration > 0L) {
                            binding.positionLabel.text = formatTime(duration * progress / 1000L)
                        }
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    mainHandler.removeCallbacks(hideControlsTask)
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    val duration = player?.duration ?: return
                    if (duration > 0L) {
                        player?.seekTo(duration * seekBar.progress / 1000L)
                    }
                    scheduleControlsHide()
                }
            }
        )
        setupGestures()
        binding.playerView.resizeMode = canvasMode()

        if (uri == null) {
            finish()
            return
        }

        pausedMusicOnEntry =
            savedInstanceState?.getBoolean(KEY_PAUSED_MUSIC_ON_ENTRY)
                ?: MusicPlayerRemote.isPlaying
        if (pausedMusicOnEntry) {
            MusicPlayerRemote.pauseSong()
        }

        player = ExoPlayer.Builder(this).build().also { exoPlayer ->
            binding.playerView.player = exoPlayer
            binding.playerView.keepScreenOn = true
            binding.playerView.controllerShowTimeoutMs = 3000
            prepareVideo(exoPlayer, uri)
            exoPlayer.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlayPauseButton()
                    if (isPlaying) scheduleControlsHide()
                }

                override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                    binding.speedButton.text = "${playbackParameters.speed}×"
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    updateVideoMetadata()
                }
            })
        }

        updatePictureInPictureAspectRatio(width, height)
        binding.bottomVideoTitle.text = title
        binding.audioOnlyButton.isSelected = audioOnly
        updateFavoriteButton()
        updateVideoMetadata()
        updateSwipeCue()
        updateOrientationChrome(resources.configuration.orientation)
        loadPlaylistAsync()
        scheduleControlsHide()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isLocked) setLocked(false) else finish()
                }
            }
        )
    }

    private fun prepareVideo(exoPlayer: ExoPlayer, uri: Uri) {
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
            .build()
        exoPlayer.setMediaItem(
            MediaItem.fromUri(uri),
            getResumePosition(uri).coerceAtLeast(0L)
        )
        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        exoPlayer.prepare()
        exoPlayer.play()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val uri = getParcelableExtra(EXTRA_VIDEO_URI) ?: intent.data ?: return
        saveResumePosition()
        videoUri = uri
        audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
        binding.audioOnlyButton.isSelected = audioOnly
        binding.videoTitle.text = intent.getStringExtra(EXTRA_VIDEO_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: uri.let(::getVideoTitle)
        updateVideoMetadata()
        updatePictureInPictureAspectRatio(
            intent.getIntExtra(EXTRA_VIDEO_WIDTH, 0),
            intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 0)
        )
        resumeVideoOnReturn = false
        player?.let { prepareVideo(it, uri) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PAUSED_MUSIC_ON_ENTRY, pausedMusicOnEntry)
        super.onSaveInstanceState(outState)
    }

    private fun updatePictureInPictureAspectRatio(width: Int, height: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setPictureInPictureParams(
                PictureInPictureParams.Builder()
                    .setAspectRatio(
                        createPipAspectRatio(
                            width.takeIf { it > 0 } ?: 16,
                            height.takeIf { it > 0 } ?: 9
                        )
                    )
                    .build()
            )
        }
    }

    private fun setupTopBar() {
        val padding = (12 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.overlayControls) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right, padding)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomScrim) { view, insets ->
            val bottom = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            ).bottom
            view.setPadding(
                view.paddingLeft,
                view.paddingTop,
                view.paddingRight,
                (18 * resources.displayMetrics.density).toInt() + bottom
            )
            insets
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val stream = android.media.AudioManager.STREAM_MUSIC
        var startVolume = 0
        var startBrightness = 0.5f
        var speedBeforeBoost = 0f

        val detector = android.view.GestureDetector(
            this,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: android.view.MotionEvent): Boolean {
                    startVolume = audio.getStreamVolume(stream)
                    val current = window.attributes.screenBrightness
                    startBrightness = if (current < 0f) 0.5f else current
                    return true
                }

                override fun onLongPress(e: android.view.MotionEvent) {
                    val exoPlayer = player ?: return
                    if (!isLocked && exoPlayer.isPlaying) {
                        speedBeforeBoost = exoPlayer.playbackParameters.speed
                        exoPlayer.setPlaybackSpeed(2f)
                        showHint("سرعة 2×")
                    }
                }

                override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                    if (!isLocked) {
                        setControlsVisible(!controlsVisible)
                    }
                    return true
                }

                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                    val exoPlayer = player
                    if (!isLocked && exoPlayer != null) {
                        val forward = e.x > binding.playerView.width / 2
                        val step = if (forward) 10_000L else -10_000L
                        exoPlayer.seekTo((exoPlayer.currentPosition + step).coerceAtLeast(0L))
                        showHint(if (forward) "+10 ثواني" else "-10 ثواني")
                    }
                    return true
                }

                override fun onFling(
                    e1: android.view.MotionEvent?,
                    e2: android.view.MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val start = e1 ?: return false
                    val dx = e2.x - start.x
                    val dy = e2.y - start.y
                    if (isLocked) return false
                    val horizontal = kotlin.math.abs(dx) > kotlin.math.abs(dy)
                    val step = when (swipeMode()) {
                        // In landscape a vertical swipe sets volume and brightness instead
                        SWIPE_VERTICAL -> if (
                            isPortrait() && !horizontal &&
                            kotlin.math.abs(dy) >= binding.playerView.height / 8
                        ) {
                            if (dy < 0) 1 else -1
                        } else 0
                        SWIPE_HORIZONTAL -> if (
                            horizontal && kotlin.math.abs(dx) >= binding.playerView.width / 4
                        ) {
                            if (dx < 0) 1 else -1
                        } else 0
                        else -> 0
                    }
                    if (step == 0) return false
                    playAdjacent(step)
                    return true
                }

                override fun onScroll(
                    e1: android.view.MotionEvent?,
                    e2: android.view.MotionEvent,
                    distanceX: Float,
                    distanceY: Float
                ): Boolean {
                    val start = e1 ?: return false
                    val height = binding.playerView.height
                    val dx = e2.x - start.x
                    val dy = start.y - e2.y
                    if (isLocked || isPortrait() || height <= 0 ||
                        kotlin.math.abs(dy) < kotlin.math.abs(dx)
                    ) {
                        return false
                    }
                    val change = dy / height
                    if (start.x > binding.playerView.width / 2) {
                        val max = audio.getStreamMaxVolume(stream)
                        val volume = (startVolume + (change * max).toInt()).coerceIn(0, max)
                        audio.setStreamVolume(stream, volume, 0)
                        showHint("الصوت ${volume * 100 / max.coerceAtLeast(1)}%")
                    } else {
                        val level = (startBrightness + change).coerceIn(0.01f, 1f)
                        val params = window.attributes
                        params.screenBrightness = level
                        window.attributes = params
                        showHint("الإضاءة ${(level * 100).toInt()}%")
                    }
                    return true
                }
            }
        )
        binding.playerView.setOnTouchListener { _, event ->
            val released = event.actionMasked == android.view.MotionEvent.ACTION_UP ||
                event.actionMasked == android.view.MotionEvent.ACTION_CANCEL
            if (released && speedBeforeBoost > 0f) {
                player?.setPlaybackSpeed(speedBeforeBoost)
                speedBeforeBoost = 0f
            }
            detector.onTouchEvent(event)
        }
    }

    private fun isPortrait(): Boolean =
        resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_PORTRAIT

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateOrientationChrome(newConfig.orientation)
        binding.playerView.requestLayout()
        binding.bottomScrim.requestLayout()
    }

    private fun updateOrientationChrome(orientation: Int) {
        isFullscreen = orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isFullscreen) enterImmersiveMode() else exitImmersiveMode()
        binding.fullscreenButton.setImageResource(
            if (isFullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen
        )
        updateSwipeCue()
    }

    private fun setControlsVisible(visible: Boolean) {
        if (isLocked || isInPictureInPictureMode) return
        controlsVisible = visible
        val views = listOf(
            binding.overlayControls,
            binding.centerControls,
            binding.bottomScrim,
            binding.swipeCue
        )
        views.forEach { view ->
            if (visible) {
                view.animate().cancel()
                view.isVisible = true
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(CONTROLS_ANIMATION_MS).start()
            } else {
                view.animate().cancel()
                view.animate().alpha(0f).setDuration(CONTROLS_ANIMATION_MS)
                    .withEndAction { view.isVisible = false }
                    .start()
            }
        }
        if (visible) scheduleControlsHide() else mainHandler.removeCallbacks(hideControlsTask)
    }

    private fun scheduleControlsHide() {
        mainHandler.removeCallbacks(hideControlsTask)
        if (controlsVisible) {
            mainHandler.postDelayed(hideControlsTask, CONTROLS_HIDE_DELAY_MS)
        }
    }

    private fun updateSwipeCue() {
        binding.swipeCue.isVisible = isPortrait() && controlsVisible && !isLocked &&
            swipeMode() == SWIPE_VERTICAL
    }

    private fun togglePlayback() {
        val exoPlayer = player ?: return
        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
        updatePlayPauseButton()
        scheduleControlsHide()
    }

    private fun updatePlayPauseButton() {
        binding.centerPlayPauseButton.setImageResource(
            if (player?.isPlaying == true) R.drawable.ic_pause_white_48dp
            else R.drawable.ic_play_arrow_white_48dp
        )
    }

    private fun seekBy(offsetMs: Long) {
        val exoPlayer = player ?: return
        val duration = exoPlayer.duration
        val target = (exoPlayer.currentPosition + offsetMs).coerceAtLeast(0L)
        exoPlayer.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
        updatePlaybackProgress()
        scheduleControlsHide()
    }

    private fun updatePlaybackProgress() {
        val exoPlayer = player ?: return
        val duration = exoPlayer.duration
        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
        binding.positionLabel.text = formatTime(position)
        binding.durationLabel.text =
            if (duration > 0L) formatTime(duration) else "--:--"
        binding.videoSeekBar.progress =
            if (duration > 0L) (position * 1000L / duration).toInt().coerceIn(0, 1000) else 0
        updatePlayPauseButton()
    }

    private fun formatTime(timeMs: Long): String {
        val totalSeconds = (timeMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = totalSeconds % 3600L / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(java.util.Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    private fun updateVideoMetadata() {
        val uri = videoUri ?: return
        val title = binding.videoTitle.text
        binding.bottomVideoTitle.text = title
        val index = playlist.indexOfFirst { it.lastPathSegment == uri.lastPathSegment }
        binding.counterLabel.text = getString(
            R.string.video_position_counter,
            if (index >= 0) index + 1 else 1,
            playlist.size.coerceAtLeast(1)
        )
        updateFavoriteButton()
    }

    private fun toggleAudioOnly() {
        val uri = videoUri ?: return
        saveResumePosition()
        audioOnly = !audioOnly
        binding.audioOnlyButton.isSelected = audioOnly
        player?.let { prepareVideo(it, uri) }
        scheduleControlsHide()
    }

    private fun toggleFavorite() {
        val id = videoUri?.lastPathSegment?.toLongOrNull() ?: return
        val preferences = getSharedPreferences(
            VideosViewModel.PREFERENCES,
            Context.MODE_PRIVATE
        )
        val favoriteIds = preferences.getStringSet(
            VideosViewModel.KEY_FAVORITES,
            emptySet()
        ).orEmpty().toMutableSet()
        if (!favoriteIds.add(id.toString())) favoriteIds.remove(id.toString())
        preferences.edit().putStringSet(VideosViewModel.KEY_FAVORITES, favoriteIds).apply()
        updateFavoriteButton()
        showHint(
            getString(
                if (id.toString() in favoriteIds) R.string.action_add_to_favorites
                else R.string.action_remove_from_favorites
            )
        )
    }

    private fun updateFavoriteButton() {
        val id = videoUri?.lastPathSegment?.toLongOrNull()
        val favoriteIds = getSharedPreferences(
            VideosViewModel.PREFERENCES,
            Context.MODE_PRIVATE
        ).getStringSet(VideosViewModel.KEY_FAVORITES, emptySet()).orEmpty()
        val isFavorite = id?.toString() in favoriteIds
        binding.favoriteButton.setImageResource(
            if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
        binding.favoriteButton.contentDescription = getString(
            if (isFavorite) R.string.action_remove_from_favorites
            else R.string.action_add_to_favorites
        )
    }

    private fun shareVideo() {
        val uri = videoUri ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_video)))
    }

    private fun toggleCaptions() {
        val exoPlayer = player ?: return
        val isDisabled = exoPlayer.trackSelectionParameters
            .disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !isDisabled)
            .build()
        showHint(
            if (isDisabled) getString(R.string.video_captions_enabled)
            else getString(R.string.video_captions_disabled)
        )
    }

    private fun loadPlaylist(): List<Uri> = runCatching {
        val collection = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val videos = mutableListOf<Uri>()
        val hiddenVideoIds = getSharedPreferences(
            VideosViewModel.PREFERENCES,
            Context.MODE_PRIVATE
        ).getStringSet(VideosViewModel.KEY_HIDDEN, emptySet())
            .orEmpty()
        val preferences = getSharedPreferences(VideosViewModel.PREFERENCES, Context.MODE_PRIVATE)
        val customOrder = preferences.getBoolean(VideosViewModel.KEY_CUSTOM_ORDER, false)
        val savedOrder = preferences.getString(VideosViewModel.KEY_VIDEO_ORDER, "")
            .orEmpty()
            .split(',')
            .mapNotNull(String::toLongOrNull)
            .withIndex()
            .associate { it.value to it.index }
        contentResolver.query(
            collection,
            arrayOf(android.provider.MediaStore.Video.Media._ID),
            null,
            null,
            android.provider.MediaStore.Video.Media.DATE_ADDED + " DESC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                if (id.toString() !in hiddenVideoIds) {
                    videos.add(android.content.ContentUris.withAppendedId(collection, id))
                }
            }
        }
        if (customOrder) {
            videos.sortBy {
                it.lastPathSegment?.toLongOrNull()?.let(savedOrder::get) ?: Int.MAX_VALUE
            }
        }
        videos
    }.getOrDefault(emptyList())

    private fun loadPlaylistAsync() {
        lifecycleScope.launch {
            val videos = withContext(Dispatchers.IO) { loadPlaylist() }
            playlist = videos
            updateVideoMetadata()
        }
    }

    private fun playAdjacent(step: Int) {
        val exoPlayer = player ?: return
        val currentId = videoUri?.lastPathSegment
        val index = playlist.indexOfFirst { it.lastPathSegment == currentId }
        val next = if (index >= 0) playlist.getOrNull(index + step) else null
        if (next == null) {
            showHint("مفيش فيديو تاني")
            return
        }
        saveResumePosition()
        videoUri = next
        binding.videoTitle.text = getVideoTitle(next)
        prepareVideo(exoPlayer, next)
        binding.playerView.translationY = step * binding.playerView.height.toFloat()
        binding.playerView.animate().translationY(0f).setDuration(250L).start()
        scheduleControlsHide()
    }

    private fun showHint(text: String) {
        hint?.cancel()
        hint = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT)
        hint?.show()
    }

    private fun showOptionsMenu() {
        val items = arrayOf(
            "السرعة", "حجم الفيديو", "تدوير الشاشة", "مؤقت النوم", "قفل اللمس",
            getString(R.string.video_bookmarks), getString(R.string.video_swipe_direction)
        )
        MaterialAlertDialogBuilder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showSpeedDialog()
                    1 -> showResizeDialog()
                    2 -> rotateScreen()
                    3 -> showSleepDialog()
                    4 -> setLocked(true)
                    5 -> showBookmarks()
                    else -> showSwipeDialog()
                }
            }
            .show()
    }

    private fun showBookmarks() {
        val uri = player?.currentMediaItem?.localConfiguration?.uri ?: videoUri ?: return
        val position = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        VideoBookmarks.show(this, uri, position) { player?.seekTo(it) }
    }

    private fun playerPrefs() = PreferenceManager.getDefaultSharedPreferences(this)

    private fun swipeMode() =
        SWIPE_VALUES.indexOf(playerPrefs().getString(KEY_SWIPE_AXIS, null)).coerceAtLeast(0)

    private fun canvasMode() =
        CANVAS_MODES[CANVAS_VALUES.indexOf(playerPrefs().getString(KEY_CANVAS_MODE, null))
            .coerceAtLeast(0)]

    private fun showSwipeDialog() {
        val labels = resources.getStringArray(R.array.video_swipe_titles)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.video_swipe_direction)
            .setSingleChoiceItems(labels, swipeMode()) { dialog, which ->
                playerPrefs().edit().putString(KEY_SWIPE_AXIS, SWIPE_VALUES[which]).apply()
                updateSwipeCue()
                dialog.dismiss()
            }
            .show()
    }

    private fun showResizeDialog() {
        val labels = resources.getStringArray(R.array.video_canvas_titles)
        val selected = CANVAS_MODES.indexOf(binding.playerView.resizeMode).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                binding.playerView.resizeMode = CANVAS_MODES[which]
                playerPrefs().edit().putString(KEY_CANVAS_MODE, CANVAS_VALUES[which]).apply()
                dialog.dismiss()
            }
            .show()
    }

    private fun rotateScreen() {
        val landscape = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun showSleepDialog() {
        val labels = arrayOf("إيقاف المؤقت", "15 دقيقة", "30 دقيقة", "60 دقيقة")
        val minutes = longArrayOf(0L, 15L, 30L, 60L)
        MaterialAlertDialogBuilder(this)
            .setItems(labels) { _, which ->
                binding.root.removeCallbacks(sleepTask)
                if (minutes[which] > 0L) {
                    binding.root.postDelayed(sleepTask, minutes[which] * 60_000L)
                }
            }
            .show()
    }

    private fun setLocked(locked: Boolean) {
        isLocked = locked
        val controls = listOf(
            binding.overlayControls,
            binding.centerControls,
            binding.bottomScrim,
            binding.swipeCue
        )
        controls.forEach { it.visibility = if (locked) View.GONE else View.VISIBLE }
        binding.playerView.useController = false
        if (locked) {
            mainHandler.removeCallbacks(hideControlsTask)
            android.widget.Toast.makeText(
                this,
                "الشاشة مقفولة، اضغط رجوع للفتح",
                android.widget.Toast.LENGTH_LONG
            ).show()
        } else {
            controlsVisible = true
            updateSwipeCue()
            scheduleControlsHide()
        }
    }

    private fun showSpeedDialog() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = speeds.map { "$it×" }.toTypedArray()
        val current = player?.playbackParameters?.speed ?: 1f
        val selected = speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.video_playback_speed)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val speed = speeds[which]
                player?.setPlaybackSpeed(speed)
                binding.speedButton.text = labels[which]
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            enterImmersiveMode()
            binding.fullscreenButton.setImageResource(R.drawable.ic_fullscreen_exit)
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            exitImmersiveMode()
            binding.fullscreenButton.setImageResource(R.drawable.ic_fullscreen)
        }
    }

    private fun enterImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.apply {
                hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun exitImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    private fun enterPictureInPicture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            val width = intent.getIntExtra(EXTRA_VIDEO_WIDTH, 0).takeIf { it > 0 } ?: 16
            val height = intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 0).takeIf { it > 0 } ?: 9
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(createPipAspectRatio(width, height))
                    .build()
            )
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        binding.playerView.useController = isInPictureInPictureMode
        if (isInPictureInPictureMode || isLocked) {
            listOf(
                binding.overlayControls,
                binding.centerControls,
                binding.bottomScrim,
                binding.swipeCue
            ).forEach { it.visibility = View.GONE }
        } else {
            controlsVisible = true
            setControlsVisible(true)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            player?.isPlaying == true &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            enterPictureInPicture()
        }
    }

    private fun getResumePosition(uri: Uri): Long =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(resumeKey(uri), C.TIME_UNSET)

    private fun saveResumePosition() {
        val exoPlayer = player ?: return
        val uri = videoUri ?: return
        val position = exoPlayer.currentPosition
        val duration = exoPlayer.duration
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (position > 1000L && (duration == C.TIME_UNSET || duration - position > 1000L)) {
            prefs.edit().putLong(resumeKey(uri), position).apply()
        } else {
            prefs.edit().remove(resumeKey(uri)).apply()
        }
    }

    private fun resumeKey(uri: Uri): String = "video_position:${uri}"

    private fun getVideoTitle(uri: Uri): String {
        val displayName = if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
                }
            }.getOrNull()
        } else {
            uri.lastPathSegment
        }
        return displayName
            ?.substringAfterLast('/')
            ?.substringBeforeLast('.', missingDelimiterValue = displayName)
            ?.takeIf { it.isNotBlank() }
            ?: getString(R.string.videos)
    }

    private fun createPipAspectRatio(width: Int, height: Int): Rational {
        val ratio = Rational(width.coerceAtLeast(1), height.coerceAtLeast(1))
        return when {
            ratio.toFloat() > 2.39f -> Rational(239, 100)
            ratio.toFloat() < 100f / 239f -> Rational(100, 239)
            else -> ratio
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableExtra(name: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(name, Uri::class.java)
        } else {
            intent.getParcelableExtra(name) as? Uri
        }
    }

    // Pause in onStop, not onPause: the activity is paused but still visible in picture-in-picture
    override fun onStart() {
        super.onStart()
        mainHandler.removeCallbacks(progressUpdateTask)
        mainHandler.post(progressUpdateTask)
        if (resumeVideoOnReturn) {
            player?.play()
            resumeVideoOnReturn = false
        }
        scheduleControlsHide()
    }

    override fun onStop() {
        mainHandler.removeCallbacks(progressUpdateTask)
        mainHandler.removeCallbacks(hideControlsTask)
        saveResumePosition()
        resumeVideoOnReturn = player?.playWhenReady == true
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(progressUpdateTask)
        mainHandler.removeCallbacks(hideControlsTask)
        saveResumePosition()
        binding.root.removeCallbacks(sleepTask)
        binding.playerView.player = null
        player?.release()
        player = null
        if (pausedMusicOnEntry && !isChangingConfigurations) {
            MusicPlayerRemote.resumePlaying()
        }
        super.onDestroy()
    }

    companion object {
        private const val KEY_SWIPE_AXIS = "pref_tiktok_swipe_axis"
        private const val KEY_CANVAS_MODE = "pref_player_canvas_mode"
        private const val SWIPE_VERTICAL = 0
        private const val SWIPE_HORIZONTAL = 1
        private val SWIPE_VALUES = listOf("vertical", "horizontal", "off")
        private val CANVAS_VALUES = listOf("fit", "zoom", "fill")
        private val CANVAS_MODES = intArrayOf(
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT,
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
        )
        const val EXTRA_VIDEO_URI = "extra_video_uri"
        const val EXTRA_VIDEO_TITLE = "extra_video_title"
        const val EXTRA_VIDEO_WIDTH = "extra_video_width"
        const val EXTRA_VIDEO_HEIGHT = "extra_video_height"
        const val EXTRA_AUDIO_ONLY = "extra_audio_only"
        private const val PREFS = "retro_plus_video_player"
        private const val KEY_PAUSED_MUSIC_ON_ENTRY = "paused_music_on_entry"
        private const val PROGRESS_UPDATE_INTERVAL_MS = 500L
        private const val CONTROLS_HIDE_DELAY_MS = 3_000L
        private const val CONTROLS_ANIMATION_MS = 180L
        private const val SEEK_BACKWARD_MS = 5_000L
        private const val SEEK_FORWARD_MS = 15_000L
    }
}
