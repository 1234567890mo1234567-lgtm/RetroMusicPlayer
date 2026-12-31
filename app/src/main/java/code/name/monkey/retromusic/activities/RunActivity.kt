/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.activities

import code.name.monkey.retromusic.fitness.RunRecord
import code.name.monkey.retromusic.extensions.setDrifting
import code.name.monkey.retromusic.extensions.popIn
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.SeekBar
import android.widget.NumberPicker
import android.os.Build
import android.hardware.SensorManager
import android.hardware.SensorEventListener
import android.hardware.SensorEvent
import android.hardware.Sensor
import android.content.pm.PackageManager
import android.Manifest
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
class RunActivity : AbsMusicServiceActivity(), SensorEventListener {

    /** Zero [totalMinutes] means no time limit. Zero [runMinutes] means no intervals. */
    private data class Mode(
        val totalMinutes: Int = 0,
        val runMinutes: Int = 0,
        val walkMinutes: Int = 0
    )

    private var modes = listOf(
        Mode(),
        Mode(totalMinutes = 20),
        Mode(totalMinutes = 30),
        Mode(totalMinutes = 45),
        Mode(runMinutes = 1, walkMinutes = 1),
        Mode(runMinutes = 3, walkMinutes = 2)
    )

    private val alarmChoices = listOf(0, 5, 10, 15)
    private val stepGoals = listOf(2000, 5000, 10000)
    private var alarmMinutes = 0
    private var alarmsFired = 0L
    private var customMinutes = 0
    private var stepGoal = 5000
    private var stepsBefore = 0
    private var steps = 0
    private var sensorBase = -1f
    private var lastCheer = -1L
    private val sensorManager by lazy { getSystemService(SENSOR_SERVICE) as SensorManager }
    private val stepSensor by lazy { sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }
    private val stepPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (running) listenForSteps()
            updateSteps()
        }

    private lateinit var binding: ActivityRunBinding
    private val runLog = RunLog(this)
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
            alarmMinutes = it.getInt(KEY_ALARM)
            customMinutes = it.getInt(KEY_CUSTOM)
            stepGoal = it.getInt(KEY_GOAL)
            stepsBefore = it.getInt(KEY_STEPS)
            steps = stepsBefore
            if (alarmMinutes > 0) alarmsFired = elapsedBefore / (alarmMinutes * MINUTE)
        }

        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        setupModes()
        setupAlarms()
        setupSeekBar()
        binding.stepsCard.setOnClickListener {
            stepGoal = stepGoals[(stepGoals.indexOf(stepGoal) + 1) % stepGoals.size]
            updateSteps()
        }
        binding.greeting.setText(R.string.run_hello)
        binding.greeting.popIn(150L)
        binding.ring.popIn()
        binding.glassBackground.setDrifting(true)
        binding.startButton.setOnClickListener { if (running) pause() else start() }
        binding.resetButton.setOnClickListener { showSummary() }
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
        binding.jumpButton.setOnClickListener {
            startActivity(android.content.Intent(this, JumpRopeActivity::class.java))
        }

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
        updateSteps()
        updateMusic()
        runLog.attach(binding.runLog, { stepGoal }, ::currentRun, savedInstanceState)
    }

    private fun currentRun() = RunRecord(
        System.currentTimeMillis(), elapsed(), steps, steps * 0.00078
    )

    override fun onResume() {
        super.onResume()
        runLog.resume()
    }

    override fun onPause() {
        runLog.pause()
        super.onPause()
    }

    private fun setupModes() {
        modes.forEachIndexed { index, mode ->
            val chip = Chip(binding.modes.context).apply {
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
        val custom = Chip(binding.modes.context).apply {
            id = CUSTOM_CHIP
            text = if (customMinutes > 0) {
                getString(R.string.run_minutes, customMinutes)
            } else {
                getString(R.string.run_custom)
            }
            setOnClickListener { pickCustomTime() }
        }
        custom.isCheckable = true
        binding.modes.addView(custom)
        if (customMinutes > 0) modes = modes + Mode(totalMinutes = customMinutes)
        binding.modes.check(if (modeIndex >= BASE_MODES) CUSTOM_CHIP else modeIndex + 1)
        binding.modes.setOnCheckedStateChangeListener { _, ids ->
            val chip = ids.firstOrNull() ?: return@setOnCheckedStateChangeListener
            if (chip == CUSTOM_CHIP) return@setOnCheckedStateChangeListener
            val selected = chip - 1
            if (selected != modeIndex) {
                modeIndex = selected
                reset()
            }
        }
    }

    private fun pickCustomTime() {
        val picker = NumberPicker(this).apply {
            minValue = 1
            maxValue = 180
            value = if (customMinutes > 0) customMinutes else 25
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.run_custom)
            .setView(picker)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                picker.clearFocus()
                customMinutes = picker.value
                modes = modes.take(BASE_MODES) + Mode(totalMinutes = customMinutes)
                modeIndex = BASE_MODES
                binding.modes.findViewById<Chip>(CUSTOM_CHIP).text =
                    getString(R.string.run_minutes, customMinutes)
                reset()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener {
                // Keep the highlighted chip in step with the mode in use
                binding.modes.check(if (modeIndex >= BASE_MODES) CUSTOM_CHIP else modeIndex + 1)
            }
            .show()
    }

    private fun setupAlarms() {
        alarmChoices.forEachIndexed { index, minutes ->
            binding.alarms.addView(Chip(binding.alarms.context).apply {
                id = ALARM_CHIP + index
                isCheckable = true
                text = if (minutes == 0) {
                    getString(R.string.run_alarm_off)
                } else {
                    getString(R.string.run_minutes, minutes)
                }
            })
        }
        binding.alarms.check(ALARM_CHIP + alarmChoices.indexOf(alarmMinutes).coerceAtLeast(0))
        binding.alarms.setOnCheckedStateChangeListener { _, ids ->
            val chip = ids.firstOrNull() ?: return@setOnCheckedStateChangeListener
            alarmMinutes = alarmChoices[chip - ALARM_CHIP]
            alarmsFired = if (alarmMinutes > 0) elapsed() / (alarmMinutes * MINUTE) else 0L
            update()
        }
    }

    private fun setupSeekBar() {
        binding.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) MusicPlayerRemote.seekTo(progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    private fun hasStepPermission() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
        PackageManager.PERMISSION_GRANTED

    private fun listenForSteps() {
        val sensor = stepSensor ?: return
        if (!hasStepPermission()) return
        sensorBase = -1f
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running) return
        // The sensor counts since boot, so only the difference matters
        val total = event.values[0]
        if (sensorBase < 0f) sensorBase = total
        steps = stepsBefore + (total - sensorBase).toInt()
        updateSteps()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateSteps() {
        val available = stepSensor != null && hasStepPermission()
        val percent = steps * 100 / stepGoal
        binding.steps.text = getString(R.string.run_steps, steps, stepGoal)
        binding.stepsProgress.setProgressCompat(percent.coerceAtMost(100), true)
        binding.stepsGoal.text = if (available) {
            getString(R.string.run_steps_percent, percent)
        } else {
            getString(R.string.run_steps_off)
        }
        binding.ring.stepProgress = steps / stepGoal.toFloat()

        // Estimates for an average adult: 0.78 m per step and 70 kg body weight
        val km = steps * 0.00078
        val time = elapsed()
        binding.distance.text = String.format(Locale.US, "%.2f", km)
        binding.calories.text = (km * 70).toInt().toString()
        binding.pace.text = if (km >= 0.05) {
            format((time / 1000 / km).toLong())
        } else {
            "--:--"
        }
        binding.cadence.text = if (time >= 10_000L) (steps * MINUTE / time).toString() else "--"
    }

    private fun format(seconds: Long): String = if (seconds >= 3600) {
        String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun updateSeek() {
        val duration = MusicPlayerRemote.songDurationMillis
        if (duration > 0 && !binding.seek.isPressed) {
            binding.seek.max = duration
            binding.seek.progress = MusicPlayerRemote.songProgressMillis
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
        if (!hasStepPermission()) {
            stepPermission.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        listenForSteps()
        binding.ring.setPulsing(true)
        lastCheer = -1L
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
        stepsBefore = steps
        sensorManager.unregisterListener(this)
        binding.ring.setPulsing(false)
        handler.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Shown when a run is reset; distance stays an estimate from the step count. */
    private fun showSummary() {
        if (elapsed() == 0L) {
            reset()
            return
        }
        if (running) pause()
        val summary = getString(
            R.string.run_summary_text,
            format(elapsed() / 1000), steps,
            binding.distance.text, binding.pace.text
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.run_summary)
            .setMessage(summary)
            .setPositiveButton(R.string.run_log_save_reset) { _, _ ->
                runLog.add(currentRun())
                reset()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.run_share) { _, _ ->
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, summary)
                startActivity(android.content.Intent.createChooser(send, null))
            }
            .show()
    }

    private fun reset() {
        stopClock()
        elapsedBefore = 0L
        walking = false
        alarmsFired = 0L
        steps = 0
        stepsBefore = 0
        binding.greeting.setText(R.string.run_hello)
        update()
        updateSteps()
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
        binding.timer.text = format(seconds)
        binding.phase.text = phase
        binding.startButton.setText(if (running) R.string.run_pause else R.string.run_start)
        binding.target.text = if (total > 0) {
            getString(R.string.run_target, format(total / 1000))
        } else {
            ""
        }
        // Without a target the ring goes round once a minute
        binding.ring.timeProgress = if (total > 0) {
            elapsed() / total.toFloat()
        } else {
            (elapsed() % MINUTE) / MINUTE.toFloat()
        }

        if (alarmMinutes > 0) {
            val every = alarmMinutes * MINUTE
            val count = elapsed() / every
            if (running && count > alarmsFired) {
                alarmsFired = count
                cue()
                binding.timer.popIn()
            }
            binding.nextAlarm.text =
                getString(R.string.run_next_alarm, format((every - elapsed() % every) / 1000))
        } else {
            binding.nextAlarm.text = ""
        }

        if (running) {
            // A new cheer every 30 seconds
            val cheer = elapsed() / 30_000L
            if (cheer != lastCheer) {
                lastCheer = cheer
                binding.greeting.setText(CHEERS[(cheer % CHEERS.size).toInt()])
                binding.greeting.popIn()
            }
            updateSteps()
            updateSeek()
        }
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
        binding.songArtist.text = song.artistName
        updateSeek()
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
        outState.putInt(KEY_ALARM, alarmMinutes)
        outState.putInt(KEY_CUSTOM, customMinutes)
        outState.putInt(KEY_GOAL, stepGoal)
        outState.putInt(KEY_STEPS, steps)
        runLog.save(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        sensorManager.unregisterListener(this)
        super.onDestroy()
    }

    companion object {
        private const val MINUTE = 60_000L
        private const val KEY_MODE = "run_mode"
        private const val KEY_ELAPSED = "run_elapsed"
        private const val KEY_ALARM = "run_alarm"
        private const val KEY_CUSTOM = "run_custom"
        private const val KEY_GOAL = "run_goal"
        private const val KEY_STEPS = "run_steps"
        private const val BASE_MODES = 6
        private const val CUSTOM_CHIP = 100
        private const val ALARM_CHIP = 200
        private val CHEERS = intArrayOf(R.string.run_cheer1, R.string.run_cheer2, R.string.run_cheer3)
    }
}
