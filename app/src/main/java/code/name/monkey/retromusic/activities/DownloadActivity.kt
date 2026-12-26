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

import android.net.Uri
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityDownloadBinding
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadBinding
    private var downloadJob: Job? = null
    private var selectedQuality = 0
    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startDownload()
            } else {
                binding.downloadStatus.setText(R.string.download_storage_permission_required)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        val sharedText = intent.getStringExtra(EXTRA_SHARED_URL)
            ?: intent.getCharSequenceExtra(android.content.Intent.EXTRA_TEXT)?.toString()
        extractUrl(sharedText.orEmpty())?.let(binding.urlInput::setText)

        binding.qualitySpinner.adapter = qualityAdapter(isAudio = false)
        binding.qualitySpinner.setSelection(0)
        binding.mediaTypeGroup.setOnCheckedChangeListener { _, checkedId ->
            val audio = checkedId == R.id.audioRadio
            binding.qualityLabel.setText(
                if (audio) R.string.download_audio_quality else R.string.download_quality
            )
            binding.qualitySpinner.adapter = qualityAdapter(isAudio = audio)
            selectedQuality = 0
        }
        binding.qualitySpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    selectedQuality = position
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
        binding.downloadButton.setOnClickListener { startDownload() }
        binding.downloadStatus.setText(R.string.download_status_ready)
    }

    private fun qualityAdapter(isAudio: Boolean): ArrayAdapter<CharSequence> =
        ArrayAdapter.createFromResource(
            this,
            if (isAudio) R.array.download_audio_qualities else R.array.download_video_qualities,
            android.R.layout.simple_spinner_item
        ).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    private fun startDownload() {
        if (downloadJob?.isActive == true) return

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }

        val url = binding.urlInput.text?.toString()?.trim().orEmpty()
        if (!isHttpUrl(url)) {
            binding.urlLayout.error = getString(R.string.download_url_invalid)
            return
        }
        binding.urlLayout.error = null

        val outputDirectory = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DOWNLOAD_DIRECTORY
        )
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            binding.downloadStatus.text = getString(
                R.string.download_status_failed,
                getString(R.string.download_location_unavailable)
            )
            return
        }

        binding.downloadButton.isEnabled = false
        binding.progress.isVisible = true
        binding.progress.progress = 0
        binding.downloadStatus.setText(R.string.download_status_initializing)

        val isAudio = binding.audioRadio.isChecked
        val quality = selectedQuality
        downloadJob = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().init(applicationContext)
                    FFmpeg.getInstance().init(applicationContext)
                    val request = createRequest(url, isAudio, quality, outputDirectory)
                    YoutubeDL.getInstance().execute(request, PROCESS_ID) { progress, eta, line ->
                        runOnUiThread {
                            binding.progress.progress = progress.toInt().coerceIn(0, 100)
                            binding.downloadStatus.text = line.ifBlank {
                                getString(
                                    R.string.download_status_progress,
                                    progress.toInt().coerceIn(0, 100),
                                    formatEta(eta)
                                )
                            }
                        }
                    }
                }
                binding.progress.progress = 100
                binding.downloadStatus.setText(R.string.download_status_complete)
            } catch (error: Exception) {
                binding.downloadStatus.text = getString(
                    R.string.download_status_failed,
                    error.message ?: error.javaClass.simpleName
                )
            } finally {
                binding.downloadButton.isEnabled = true
            }
        }
    }

    private fun createRequest(
        url: String,
        isAudio: Boolean,
        quality: Int,
        outputDirectory: File
    ): YoutubeDLRequest {
        val request = YoutubeDLRequest(url)
            .addOption("--no-playlist")
            .addOption("--newline")
            .addOption("-o", File(outputDirectory, "%(title).180B.%(ext)s").absolutePath)
        if (isAudio) {
            request.addOption("-f", "bestaudio/best")
                .addOption("--extract-audio")
                .addOption("--audio-format", "mp3")
                .addOption(
                    "--audio-quality",
                    when (quality) {
                        1 -> "5"
                        2 -> "9"
                        else -> "0"
                    }
                )
        } else {
            request.addOption(
                "-f",
                when (quality) {
                    1 -> "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"
                    2 -> "bestvideo[height<=720]+bestaudio/best[height<=720]/best"
                    3 -> "bestvideo[height<=480]+bestaudio/best[height<=480]/best"
                    else -> "bestvideo*+bestaudio/best"
                }
            ).addOption("--merge-output-format", "mp4")
        }
        return request
    }

    private fun isHttpUrl(value: String): Boolean {
        val uri = Uri.parse(value)
        return uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
    }

    private fun extractUrl(value: String): String? =
        URL_PATTERN.find(value)?.value?.trimEnd('.', ',', ')', ']', '}', '!', '?')

    private fun formatEta(seconds: Long): String {
        val minutes = seconds.coerceAtLeast(0) / 60
        val remainingSeconds = seconds.coerceAtLeast(0) % 60
        return getString(R.string.download_eta, minutes, remainingSeconds)
    }

    override fun onDestroy() {
        if (isFinishing && downloadJob?.isActive == true) {
            YoutubeDL.getInstance().destroyProcessById(PROCESS_ID)
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SHARED_URL = "extra_shared_url"
        private const val DOWNLOAD_DIRECTORY = "Retro Plus"
        private const val PROCESS_ID = "retro-plus-link-download"
        private val URL_PATTERN = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    }
}
