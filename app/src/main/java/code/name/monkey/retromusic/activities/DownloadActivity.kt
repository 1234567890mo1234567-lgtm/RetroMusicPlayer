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
import android.view.View
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityDownloadBinding
import code.name.monkey.retromusic.downloads.DownloadQueueService

class DownloadActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadBinding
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
        binding.downloadsButton.setOnClickListener {
            startActivity(android.content.Intent(this, DownloadQueueActivity::class.java))
        }
        binding.searchButton.setOnClickListener {
            startActivity(android.content.Intent(this, DownloadSearchActivity::class.java))
        }
        binding.terminalButton.setOnClickListener {
            startActivity(android.content.Intent(this, YtDlpTerminalActivity::class.java))
        }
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

        val intent = android.content.Intent(this, DownloadQueueService::class.java).apply {
            action = DownloadQueueService.ACTION_ENQUEUE
            putExtra(DownloadQueueService.EXTRA_URL, url)
            putExtra(DownloadQueueService.EXTRA_AUDIO, binding.audioRadio.isChecked)
            putExtra(DownloadQueueService.EXTRA_QUALITY, selectedQuality)
        }
        androidx.core.content.ContextCompat.startForegroundService(this, intent)
        binding.downloadStatus.setText(R.string.download_added_to_queue)
        binding.progress.isVisible = false
    }

    private fun isHttpUrl(value: String): Boolean {
        val uri = Uri.parse(value)
        return uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
    }

    private fun extractUrl(value: String): String? =
        URL_PATTERN.find(value)?.value?.trimEnd('.', ',', ')', ']', '}', '!', '?')

    companion object {
        const val EXTRA_SHARED_URL = "extra_shared_url"
        private val URL_PATTERN = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    }
}
