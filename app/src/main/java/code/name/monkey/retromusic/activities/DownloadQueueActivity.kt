/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.activities

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.adapter.downloads.DownloadQueueAdapter
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding
import code.name.monkey.retromusic.downloads.DownloadQueueService
import code.name.monkey.retromusic.downloads.DownloadQueueStore
import code.name.monkey.retromusic.downloads.DownloadStatus
import kotlinx.coroutines.launch

class DownloadQueueActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadQueueBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadQueueBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        DownloadQueueStore.initialize(this)
        val adapter = DownloadQueueAdapter(
            onPause = { sendAction(DownloadQueueService.ACTION_PAUSE, it.id) },
            onResume = { sendAction(DownloadQueueService.ACTION_RESUME, it.id) },
            onRetry = { sendAction(DownloadQueueService.ACTION_RETRY, it.id) },
            onCancel = { sendAction(DownloadQueueService.ACTION_CANCEL, it.id) }
        )
        binding.downloadList.layoutManager = LinearLayoutManager(this)
        binding.downloadList.adapter = adapter

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadQueueStore.items.collect { items ->
                    adapter.submitList(items)
                    binding.empty.visibility =
                        if (items.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
        if (DownloadQueueStore.all().any { it.status == DownloadStatus.QUEUED }) {
            sendAction(DownloadQueueService.ACTION_PROCESS)
        }
    }

    private fun sendAction(action: String, id: String? = null) {
        val intent = Intent(this, DownloadQueueService::class.java).apply {
            this.action = action
            if (id != null) putExtra(DownloadQueueService.EXTRA_ID, id)
        }
        androidx.core.content.ContextCompat.startForegroundService(this, intent)
    }
}
