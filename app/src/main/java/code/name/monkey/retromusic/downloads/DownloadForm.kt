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
package code.name.monkey.retromusic.downloads

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.core.content.ContextCompat
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadSearchActivity
import code.name.monkey.retromusic.activities.YtDlpTerminalActivity
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding

/** The "paste a link" controls at the top of the Downloads screen. */
class DownloadForm(
    private val context: Context,
    private val binding: ActivityDownloadQueueBinding,
    private val askForStorage: () -> Unit,
) {
    fun bind(sharedText: String? = null) {
        URL_PATTERN.find(sharedText.orEmpty())?.value
            ?.trimEnd('.', ',', ')', ']', '}', '!', '?')
            ?.let(binding.urlInput::setText)
        showQualities(audio = false)
        binding.mediaTypeGroup.setOnCheckedChangeListener { _, checkedId ->
            showQualities(audio = checkedId == R.id.audioRadio)
        }
        binding.downloadButton.setOnClickListener { start() }
        binding.searchButton.setOnClickListener {
            context.startActivity(Intent(context, DownloadSearchActivity::class.java))
        }
        binding.terminalButton.setOnClickListener {
            context.startActivity(Intent(context, YtDlpTerminalActivity::class.java))
        }
        binding.downloadStatus.setText(R.string.download_status_ready)
    }

    private fun showQualities(audio: Boolean) {
        // The spinner's own context carries the dark theme, so its text stays readable
        binding.qualitySpinner.adapter = ArrayAdapter.createFromResource(
            binding.qualitySpinner.context,
            if (audio) R.array.download_audio_qualities else R.array.download_video_qualities,
            android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    fun onStoragePermission(granted: Boolean) {
        if (granted) start()
        else binding.downloadStatus.setText(R.string.download_storage_permission_required)
    }

    private fun start() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            askForStorage()
            return
        }
        val url = binding.urlInput.text?.toString()?.trim().orEmpty()
        if (TelegramLink.parse(url) != null) {
            context.startActivity(
                Intent(context, code.name.monkey.retromusic.activities.TelegramLoginActivity::class.java)
                    .putExtra("link", url)
            )
            return
        }
        val uri = Uri.parse(url)
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            binding.urlLayout.error = context.getString(R.string.download_url_invalid)
            return
        }
        binding.urlLayout.error = null
        val intent = Intent(context, DownloadQueueService::class.java).apply {
            action = DownloadQueueService.ACTION_ENQUEUE
            putExtra(DownloadQueueService.EXTRA_URL, url)
            putExtra(DownloadQueueService.EXTRA_AUDIO, binding.audioRadio.isChecked)
            putExtra(
                DownloadQueueService.EXTRA_QUALITY,
                binding.qualitySpinner.selectedItemPosition.coerceAtLeast(0)
            )
        }
        ContextCompat.startForegroundService(context, intent)
        binding.downloadStatus.setText(R.string.download_added_to_queue)
    }

    private companion object {
        val URL_PATTERN = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    }
}
