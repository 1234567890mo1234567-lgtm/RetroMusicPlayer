/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.activities

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.base.AbsMusicServiceActivity
import code.name.monkey.retromusic.databinding.ActivityRunBinding
import code.name.monkey.retromusic.db.toSongs
import code.name.monkey.retromusic.extensions.showToast
import code.name.monkey.retromusic.glide.BlurTransformation
import code.name.monkey.retromusic.glide.RetroGlideExtension
import code.name.monkey.retromusic.glide.RetroGlideExtension.simpleSongCoverOptions
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.repository.Repository
import com.bumptech.glide.Glide
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

/** A running timer with interval cues and music controls. */
class RunActivity : AbsMusicServiceActivity() {

    /** Zero [totalMinutes] means no time limit. Zero [runMinutes] means no intervals. */
    private data class Mode(
        val totalMinutes: Int = 0,
        val runMinutes: Int = 0,
        val walkMinutes: Int = 0
    )

    private val modes = listOf(
        Mode(),
        Mode(totalMinutes = 20),
        Mode(totalMinutes = 30),
        Mode(totalMinutes = 45),
        Mode(runMinutes = 1, walkMinutes = 1),
        Mode(runMinutes = 3, walkMinutes = 2)
    )

    private lateinit var binding: ActivityRunBinding
    private val repository: Repository by inject()
    private val handler = Handler(Looper.getMainLooper())
    private var modeIndex = 0
    private var elapsedBefore = 0L
    private var startedAt = 0L
    private var running = false
    private var walking = false

    private val tick = object : Runnable {
        override fun run() {
            update()
            if (running) handler.postDelayed(this, 200L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRunBinding.inflate(layoutInflater)
        setContentView(binding.root)

        savedInstanceState?.let {
            modeIndex = it.getInt(KEY_MODE)
            elapsedBefore = it.getLong(KEY_ELAPSED)
        }

        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        setupModes()
        binding.startButton.setOnClickListener { if (running) pause() else start() }
        binding.resetButton.setOnClickListener { reset() }
        binding.previousButton.setOnClickListener { MusicPlayerRemote.playPreviousSong() }
        binding.nextButton.setOnClickListener { MusicPlayerRemote.playNextSong() }
        binding.playButton.setOnClickListener {
            if (MusicPlayerRemote.isPlaying) {
                MusicPlayerRemote.pauseSong()
            } else {
                MusicPlayerRemote.resumePlaying()
            }
        }
        binding.musicButton.setOnClickListener { chooseMusic() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (elapsed() == 0L) {
                    finish()
                    return
                }
                MaterialAlertDialogBuilder(this@RunActivity)
                    .setMessage(R.string.run_exit)
                    .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        })
        update()
        updateMusic()
    }

    private fun setupModes() {
        modes.forEachIndexed { index, mode ->
            val chip = Chip(this).apply {
                id = index + 1
                isCheckable = true
                text = when {
                    mode.runMinutes > 0 ->
                        getString(R.string.run_interval, mode.runMinutes, mode.walkMinutes)

                    mode.totalMinutes > 0 -> getString(R.string.run_minutes, mode.totalMinutes)
                    else -> getString(R.string.run_free)
                }
            }
            binding.modes.addView(chip)
        }
        binding.modes.check(modeIndex + 1)
        binding.modes.setOnCheckedStateChangeListener { _, ids ->
            val selected = (ids.firstOrNull() ?: return@setOnCheckedStateChangeListener) - 1
            if (selected != modeIndex) {
                modeIndex = selected
                reset()
            }
        }
    }

    private fun elapsed(): Long =
        elapsedBefore + if (running) SystemClock.elapsedRealtime() - startedAt else 0L

    private fun start() {
        val total = modes[modeIndex].totalMinutes * MINUTE
        if (total > 0 && elapsedBefore >= total) elapsedBefore = 0L
        startedAt = SystemClock.elapsedRealtime()
        running = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        MusicPlayerRemote.resumePlaying()
        handler.post(tick)
    }

    private fun pause() {
        stopClock()
        MusicPlayerRemote.pauseSong()
        update()
    }

    private fun stopClock() {
        elapsedBefore = elapsed()
        running = false
        handler.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun reset() {
        stopClock()
        elapsedBefore = 0L
        walking = false
        update()
    }

    private fun update() {
        val mode = modes[modeIndex]
        var time = elapsed()
        var phase = ""
        val total = mode.totalMinutes * MINUTE
        if (total > 0) {
            if (running && time >= total) {
                stopClock()
                elapsedBefore = total
                cue()
            }
            time = (total - elapsed()).coerceAtLeast(0L)
            if (time == 0L) phase = getString(R.string.run_done)
        } else if (mode.runMinutes > 0) {
            val cycle = (mode.runMinutes + mode.walkMinutes) * MINUTE
            val position = time % cycle
            val walkNow = position >= mode.runMinutes * MINUTE
            if (running && walkNow != walking) cue()
            walking = walkNow
            phase = getString(if (walkNow) R.string.run_phase_walk else R.string.run_phase_run)
            // Count down the current phase
            time = if (walkNow) cycle - position else mode.runMinutes * MINUTE - position
        }
        // Countdowns round up so that 00:00 only shows when time is really over
        val countsDown = total > 0 || mode.runMinutes > 0
        val seconds = (time + if (countsDown) 999L else 0L) / 1000L
        binding.timer.text = String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
        binding.phase.text = phase
        binding.startButton.setText(if (running) R.string.run_pause else R.string.run_start)
    }

    private fun cue() {
        binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700)
            handler.postDelayed({ tone.release() }, 1000L)
        }
    }

    private fun chooseMusic() {
        lifecycleScope.launch {
            val playlists = withContext(Dispatchers.IO) { repository.fetchPlaylistWithSongs() }
            if (isFinishing) return@launch
            val names = listOf(getString(R.string.run_all_songs)) +
                playlists.map { it.playlistEntity.playlistName }
            MaterialAlertDialogBuilder(this@RunActivity)
                .setTitle(R.string.run_music)
                .setItems(names.toTypedArray()) { _, which ->
                    lifecycleScope.launch {
                        val songs: List<Song> = withContext(Dispatchers.IO) {
                            if (which == 0) {
                                repository.allSongs()
                            } else {
                                playlists[which - 1].songs.toSongs()
                            }
                        }
                        if (songs.isEmpty()) {
                            showToast(R.string.run_no_songs)
                        } else {
                            MusicPlayerRemote.openAndShuffleQueue(songs, true)
                        }
                    }
                }
                .show()
        }
    }

    private fun updateMusic() {
        val song = MusicPlayerRemote.currentSong
        binding.songTitle.text = song.title
        binding.playButton.setImageResource(
            if (MusicPlayerRemote.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow
        )
        if (song.id != Song.emptySong.id) {
            Glide.with(this)
                .load(RetroGlideExtension.getSongModel(song))
                .simpleSongCoverOptions(song)
                .transform(BlurTransformation.Builder(this).blurRadius(25f).build())
                .into(binding.glassBackground)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        updateMusic()
    }

    override fun onPlayingMetaChanged() {
        super.onPlayingMetaChanged()
        updateMusic()
    }

    override fun onPlayStateChanged() {
        super.onPlayStateChanged()
        updateMusic()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_MODE, modeIndex)
        outState.putLong(KEY_ELAPSED, elapsed())
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private const val MINUTE = 60_000L
        private const val KEY_MODE = "run_mode"
        private const val KEY_ELAPSED = "run_elapsed"
    }
}
