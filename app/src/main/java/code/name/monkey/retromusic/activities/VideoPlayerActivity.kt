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
import android.content.ContentUris
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Rational
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityVideoPlayerBinding
import code.name.monkey.retromusic.databinding.ItemVideoPagerBinding
import code.name.monkey.retromusic.extensions.VerticalSpringPageTransformer
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import code.name.monkey.retromusic.extensions.fadeToggle
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import com.bumptech.glide.Glide
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class VideoPlayerActivity : AppCompatActivity() {

    private data class FeedVideo(
        val uri: Uri,
        val title: String,
        val width: Int,
        val height: Int,
    )

    private lateinit var binding: ActivityVideoPlayerBinding
    private var player: ExoPlayer? = null
    private var resumePosition = C.TIME_UNSET
    private var isFullscreen = false
    private var resumeVideoOnReturn = false
    private var pausedMusicOnEntry = false
    private var videoUri: Uri? = null
    private var currentWidth = 16
    private var currentHeight = 9
    private var isLocked = false
    private var hint: android.widget.Toast? = null
    private val feedVideos = mutableListOf<FeedVideo>()
    private var currentPagerPosition = 0
    private lateinit var pagerAdapter: VideoFeedAdapter
    private val sleepTask = Runnable { player?.pause() }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            if (position !in feedVideos.indices) return
            val target = feedVideos[position]
            val changedVideo = target.uri != videoUri
            currentPagerPosition = position
            if (changedVideo) {
                saveResumePosition()
                playVideo(target, updateTitle = true)
            }
            binding.videoPager.post { attachPlayerToPosition(position) }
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
        currentWidth = intent.getIntExtra(EXTRA_VIDEO_WIDTH, 16).coerceAtLeast(1)
        currentHeight = intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9).coerceAtLeast(1)

        binding.videoTitle.text = title
        setupTopBar()
        binding.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.fullscreenButton.setOnClickListener { toggleFullscreen() }
        binding.pipButton.setOnClickListener { enterPictureInPicture() }
        binding.speedButton.setOnClickListener { showOptionsMenu() }
        binding.backButton.attachLiquidGlassPress(0.92f)
        binding.speedButton.attachLiquidGlassPress(0.94f)
        binding.pipButton.attachLiquidGlassPress(0.92f)
        binding.fullscreenButton.attachLiquidGlassPress(0.92f)
        setupGestures()

        if (uri == null) {
            finish()
            return
        }

        pausedMusicOnEntry = MusicPlayerRemote.isPlaying
        if (pausedMusicOnEntry) {
            MusicPlayerRemote.pauseSong()
        }

        val initialItem = FeedVideo(uri, title, currentWidth, currentHeight)
        feedVideos.add(initialItem)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        resumePosition = getResumePosition(uri)
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .build()
            .also { exoPlayer ->
                binding.playerView.player = exoPlayer
                binding.playerView.keepScreenOn = true
                binding.playerView.controllerShowTimeoutMs = 3000
                binding.playerView.showController()
                exoPlayer.setMediaItem(MediaItem.fromUri(uri), resumePosition.coerceAtLeast(0L))
                exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                exoPlayer.playWhenReady = true
                exoPlayer.prepare()
                exoPlayer.play()
            }

        setupPager()
        loadPlaylistAsync(initialItem)
        updatePipParams(currentWidth, currentHeight)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isLocked) setLocked(false) else finish()
                }
            }
        )
    }

    private fun setupPager() {
        pagerAdapter = VideoFeedAdapter()
        binding.videoPager.apply {
            adapter = pagerAdapter
            orientation = ViewPager2.ORIENTATION_VERTICAL
            offscreenPageLimit = 1
            isUserInputEnabled = !isLocked && isPortrait()
            setPageTransformer(VerticalSpringPageTransformer())
            registerOnPageChangeCallback(pageChangeCallback)
            post { attachPlayerToPosition(currentPagerPosition) }
        }
    }

    private fun loadPlaylistAsync(initialItem: FeedVideo) {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { queryPlaylistVideos() }
            if (loaded.isEmpty()) return@launch
            val currentId = initialItem.uri.lastPathSegment
            val matchIndex = loaded.indexOfFirst {
                it.uri == initialItem.uri || (currentId != null && it.uri.lastPathSegment == currentId)
            }
            val finalList = if (matchIndex >= 0) {
                loaded
            } else {
                listOf(initialItem) + loaded
            }
            val targetIndex = if (matchIndex >= 0) matchIndex else 0
            feedVideos.clear()
            feedVideos.addAll(finalList)
            currentPagerPosition = targetIndex
            pagerAdapter.notifyDataSetChanged()
            binding.videoPager.setCurrentItem(targetIndex, false)
            binding.videoPager.post { attachPlayerToPosition(targetIndex) }
        }
    }

    private fun queryPlaylistVideos(): List<FeedVideo> = runCatching {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val videos = mutableListOf<FeedVideo>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
        )
        contentResolver.query(
            collection,
            projection,
            null,
            null,
            MediaStore.Video.Media.DATE_ADDED + " DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID)
            val titleCol = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
            val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
            val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
            if (idCol < 0) return@use
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(collection, id)
                val rawTitle = if (titleCol >= 0) cursor.getString(titleCol) else null
                val displayName = if (nameCol >= 0) cursor.getString(nameCol) else null
                val title = rawTitle?.takeIf { it.isNotBlank() }
                    ?: displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.videos)
                val w = if (widthCol >= 0) cursor.getInt(widthCol).coerceAtLeast(1) else 16
                val h = if (heightCol >= 0) cursor.getInt(heightCol).coerceAtLeast(1) else 9
                videos.add(FeedVideo(uri, title, w, h))
            }
        }
        videos
    }.getOrDefault(emptyList())

    private fun attachPlayerToPosition(position: Int) {
        val recycler = binding.videoPager.getChildAt(0) as? RecyclerView ?: return
        val holder = recycler.findViewHolderForAdapterPosition(position) as? VideoFeedAdapter.Holder
            ?: return
        val playerView = binding.playerView
        if (playerView.parent === holder.binding.playerContainer) return
        (playerView.parent as? ViewGroup)?.removeView(playerView)
        holder.binding.playerContainer.addView(
            playerView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    private fun playVideo(target: FeedVideo, updateTitle: Boolean) {
        val exoPlayer = player ?: return
        videoUri = target.uri
        currentWidth = target.width.coerceAtLeast(1)
        currentHeight = target.height.coerceAtLeast(1)
        resumePosition = getResumePosition(target.uri)
        if (updateTitle) {
            binding.videoTitle.text = target.title
        }
        updatePipParams(currentWidth, currentHeight)
        // Single ExoPlayer instance guarantees no audio overlap across vertical swipes
        exoPlayer.setMediaItem(MediaItem.fromUri(target.uri), resumePosition.coerceAtLeast(0L))
        exoPlayer.prepare()
        exoPlayer.play()
    }

    private inner class VideoFeedAdapter : RecyclerView.Adapter<VideoFeedAdapter.Holder>() {
        inner class Holder(val binding: ItemVideoPagerBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemVideoPagerBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount(): Int = feedVideos.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = feedVideos[position]
            holder.binding.pageTitle.text = item.title
            holder.binding.pageCounter.text =
                getString(R.string.video_counter, position + 1, feedVideos.size)
            holder.binding.pageCounter.isVisible = feedVideos.size > 1 && !isInPictureInPictureMode
            holder.binding.pageTitle.isVisible = !isInPictureInPictureMode
            Glide.with(holder.binding.pageThumbnail)
                .load(item.uri)
                .centerCrop()
                .into(holder.binding.pageThumbnail)
            if (position == currentPagerPosition) {
                holder.binding.root.post {
                    if (position == currentPagerPosition) attachPlayerToPosition(position)
                }
            }
        }
    }

    private fun setupTopBar() {
        val padding = (10 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.overlayControls) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                topMargin = padding + bars.top
                leftMargin = padding + bars.left
                rightMargin = padding + bars.right
                view.layoutParams = this
            }
            insets
        }
        binding.playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                if (!isLocked && !isInPictureInPictureMode) {
                    binding.overlayControls.fadeToggle(visibility == View.VISIBLE, 180L)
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
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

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
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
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
        binding.videoPager.isUserInputEnabled = !locked && isPortrait()
        binding.overlayControls.fadeToggle(!locked, 180L)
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
        binding.videoPager.isUserInputEnabled = !isLocked && !isFullscreen && isPortrait()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.videoPager.isUserInputEnabled = !isLocked && isPortrait()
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

    private fun updatePipParams(width: Int, height: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            setPictureInPictureParams(
                PictureInPictureParams.Builder()
                    .setAspectRatio(createPipAspectRatio(width, height))
                    .build()
            )
        }
    }

    private fun enterPictureInPicture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(createPipAspectRatio(currentWidth, currentHeight))
                    .build()
            )
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        binding.overlayControls.visibility =
            if (isInPictureInPictureMode || isLocked) View.GONE else View.VISIBLE
        binding.playerView.useController = !isInPictureInPictureMode && !isLocked
        pagerAdapter.notifyItemChanged(currentPagerPosition)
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

    private fun resumeKey(uri: Uri): String = "video_position:$uri"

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
        if (resumeVideoOnReturn) {
            player?.play()
            resumeVideoOnReturn = false
        }
    }

    override fun onStop() {
        saveResumePosition()
        resumeVideoOnReturn = player?.playWhenReady == true
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        saveResumePosition()
        binding.videoPager.unregisterOnPageChangeCallback(pageChangeCallback)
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
