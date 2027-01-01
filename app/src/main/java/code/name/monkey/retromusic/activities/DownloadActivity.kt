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

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding
import code.name.monkey.retromusic.downloads.DownloadForm
import code.name.monkey.retromusic.downloads.DownloadsScreen

/** One screen for adding a download and following the queue. */
open class DownloadActivity : AppCompatActivity() {

    private lateinit var form: DownloadForm
    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            form.onStoragePermission(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityDownloadQueueBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
        DownloadsScreen(this, binding, this).bind()
        form = DownloadForm(this, binding) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        form.bind(
            intent.getStringExtra(EXTRA_SHARED_URL)
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        )
    }

    companion object {
        const val EXTRA_SHARED_URL = "extra_shared_url"
    }
}
