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
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityVideoPlayerBinding
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import com.google.android.material.dialog.MaterialAlertDialogBuilder

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class VideoPlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoPlayerBinding
    private var player: ExoPlayer? = null
    private var resumePosition = C.TIME_UNSET
    private var hasSeekedToResumePosition = false
    private var isFullscreen = false
    private var isInPictureInPictureMode = false
    private var resumeVideoOnReturn = false
    private var pausedMusicOnEntry = false
    private var videoUri: Uri? = null
    private var isLocked = false
    private var hint: android.widget.Toast? = null
    private val playlist: List<Uri> by lazy { loadPlaylist() }
    private val sleepTask = Runnable { player?.pause() }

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

        binding.videoTitle.text = title
        binding.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.fullscreenButton.setOnClickListener { toggleFullscreen() }
        binding.pipButton.setOnClickListener { enterPictureInPicture() }
        binding.speedButton.setOnClickListener { showOptionsMenu() }
        setupGestures()

        if (uri == null) {
            finish()
            return
        }

        pausedMusicOnEntry = MusicPlayerRemote.isPlaying
        if (pausedMusicOnEntry) {
            MusicPlayerRemote.pauseSong()
        }

        resumePosition = getResumePosition(uri)
        player = ExoPlayer.Builder(this).build().also { exoPlayer ->
            binding.playerView.player = exoPlayer
            binding.playerView.keepScreenOn = true
            binding.playerView.controllerShowTimeoutMs = 3000
            binding.playerView.showController()
            exoPlayer.setMediaItem(MediaItem.fromUri(uri))
            exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            exoPlayer.playWhenReady = true
            exoPlayer.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY &&
                        !hasSeekedToResumePosition &&
                        resumePosition > 0
                    ) {
                        exoPlayer.seekTo(resumePosition)
                        hasSeekedToResumePosition = true
                    }
                }
            })
            exoPlayer.prepare()
            exoPlayer.play()
        }

        val aspectWidth = if (width > 0) width else 16
        val aspectHeight = if (height > 0) height else 9
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setPictureInPictureParams(
                PictureInPictureParams.Builder()
                    .setAspectRatio(createPipAspectRatio(aspectWidth, aspectHeight))
                    .build()
            )
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isLocked) setLocked(false) else finish()
                }
            }
        )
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
                        if (binding.playerView.isControllerFullyVisible) {
                            binding.playerView.hideController()
                        } else {
                            binding.playerView.showController()
                        }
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
                    if (isLocked || !isPortrait() ||
                        kotlin.math.abs(dy) < kotlin.math.abs(dx) ||
                        kotlin.math.abs(dy) < binding.playerView.height / 8
                    ) {
                        return false
                    }
                    playAdjacent(if (dy < 0) 1 else -1)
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

    private fun loadPlaylist(): List<Uri> = runCatching {
        val collection = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val videos = mutableListOf<Uri>()
        contentResolver.query(
            collection,
            arrayOf(android.provider.MediaStore.Video.Media._ID),
            null,
            null,
            android.provider.MediaStore.Video.Media.DATE_ADDED + " DESC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                videos.add(android.content.ContentUris.withAppendedId(collection, cursor.getLong(0)))
            }
        }
        videos
    }.getOrDefault(emptyList())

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
        resumePosition = getResumePosition(next)
        hasSeekedToResumePosition = false
        binding.videoTitle.text = getVideoTitle(next)
        exoPlayer.setMediaItem(MediaItem.fromUri(next))
        exoPlayer.prepare()
        exoPlayer.play()
        binding.playerView.translationY = step * binding.playerView.height.toFloat()
        binding.playerView.animate().translationY(0f).setDuration(250L).start()
    }

    private fun showHint(text: String) {
        hint?.cancel()
        hint = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT)
        hint?.show()
    }

    private fun showOptionsMenu() {
        val items = arrayOf("السرعة", "حجم الفيديو", "تدوير الشاشة", "مؤقت النوم", "قفل اللمس")
        MaterialAlertDialogBuilder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showSpeedDialog()
                    1 -> showResizeDialog()
                    2 -> rotateScreen()
                    3 -> showSleepDialog()
                    else -> setLocked(true)
                }
            }
            .show()
    }

    private fun showResizeDialog() {
        val labels = arrayOf("الأصلي", "تكبير وقص", "ملء بالمط")
        val modes = intArrayOf(
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT,
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
        )
        val selected = modes.indexOf(binding.playerView.resizeMode).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                binding.playerView.resizeMode = modes[which]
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
        binding.overlayControls.visibility = if (locked) View.GONE else View.VISIBLE
        binding.playerView.useController = !locked
        if (locked) {
            binding.playerView.hideController()
            android.widget.Toast.makeText(
                this,
                "الشاشة مقفولة، اضغط رجوع للفتح",
                android.widget.Toast.LENGTH_LONG
            ).show()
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
            val width = intent.getIntExtra(EXTRA_VIDEO_WIDTH, 16).coerceAtLeast(1)
            val height = intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9).coerceAtLeast(1)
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
        this.isInPictureInPictureMode = isInPictureInPictureMode
        binding.overlayControls.visibility =
            if (isInPictureInPictureMode || isLocked) View.GONE else View.VISIBLE
        binding.playerView.useController = !isInPictureInPictureMode && !isLocked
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
            ratio.toFloat() < 0.418f -> Rational(418, 1000)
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

    override fun onPause() {
        saveResumePosition()
        if (!isInPictureInPictureMode) {
            resumeVideoOnReturn = player?.isPlaying == true
            if (resumeVideoOnReturn) {
                player?.pause()
            }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (resumeVideoOnReturn) {
            player?.playWhenReady = true
            player?.play()
            resumeVideoOnReturn = false
        }
    }

    override fun onStop() {
        saveResumePosition()
        if (!isInPictureInPictureMode) {
            player?.pause()
        }
        super.onStop()
    }

    override fun onDestroy() {
        saveResumePosition()
        binding.root.removeCallbacks(sleepTask)
        binding.playerView.player = null
        player?.release()
        player = null
        if (pausedMusicOnEntry) {
            MusicPlayerRemote.resumePlaying()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO_URI = "extra_video_uri"
        const val EXTRA_VIDEO_TITLE = "extra_video_title"
        const val EXTRA_VIDEO_WIDTH = "extra_video_width"
        const val EXTRA_VIDEO_HEIGHT = "extra_video_height"
        private const val PREFS = "retro_plus_video_player"
    }
}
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
        binding.overlayControls.visibility = if (locked) View.GONE else View.VISIBLE
        binding.playerView.useController = !locked
        if (locked) {
            binding.playerView.hideController()
            android.widget.Toast.makeText(
                this,
                "الشاشة مقفولة، اضغط رجوع للفتح",
                android.widget.Toast.LENGTH_LONG
            ).show()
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
            val width = intent.getIntExtra(EXTRA_VIDEO_WIDTH, 16).coerceAtLeast(1)
            val height = intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9).coerceAtLeast(1)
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
        this.isInPictureInPictureMode = isInPictureInPictureMode
        binding.overlayControls.visibility =
            if (isInPictureInPictureMode || isLocked) View.GONE else View.VISIBLE
        binding.playerView.useController = !isInPictureInPictureMode && !isLocked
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
            ratio.toFloat() < 0.418f -> Rational(418, 1000)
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

    override fun onPause() {
        saveResumePosition()
        if (!isInPictureInPictureMode) {
            resumeVideoOnReturn = player?.isPlaying == true
            if (resumeVideoOnReturn) {
                player?.pause()
            }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (resumeVideoOnReturn) {
            player?.playWhenReady = true
            player?.play()
            resumeVideoOnReturn = false
        }
    }

    override fun onStop() {
        saveResumePosition()
        if (!isInPictureInPictureMode) {
            player?.pause()
        }
        super.onStop()
    }

    override fun onDestroy() {
        saveResumePosition()
        binding.root.removeCallbacks(sleepTask)
        binding.playerView.player = null
        player?.release()
        player = null
        if (pausedMusicOnEntry) {
            MusicPlayerRemote.resumePlaying()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO_URI = "extra_video_uri"
        const val EXTRA_VIDEO_TITLE = "extra_video_title"
        const val EXTRA_VIDEO_WIDTH = "extra_video_width"
        const val EXTRA_VIDEO_HEIGHT = "extra_video_height"
        private const val PREFS = "retro_plus_video_player"
    }
}
