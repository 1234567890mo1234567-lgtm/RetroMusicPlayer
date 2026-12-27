/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.adapter.downloads.DownloadSearchAdapter
import code.name.monkey.retromusic.databinding.ActivityDownloadSearchBinding
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class DownloadSearchActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadSearchBinding
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadSearchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        val adapter = DownloadSearchAdapter { result ->
            startActivity(
                Intent(this, DownloadActivity::class.java)
                    .putExtra(DownloadActivity.EXTRA_SHARED_URL, result.url)
            )
        }
        binding.results.layoutManager = LinearLayoutManager(this)
        binding.results.adapter = adapter
        binding.searchButton.setOnClickListener {
            search(binding.queryInput.text?.toString().orEmpty(), adapter)
        }
        binding.queryInput.setOnEditorActionListener { _, _, _ ->
            search(binding.queryInput.text?.toString().orEmpty(), adapter)
            true
        }
        binding.empty.setText(R.string.download_search_empty)
    }

    private fun search(query: String, adapter: DownloadSearchAdapter) {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank() || searchJob?.isActive == true) return

        binding.queryLayout.error = null
        binding.progress.isVisible = true
        binding.searchButton.isEnabled = false
        binding.empty.isVisible = false
        adapter.submitList(emptyList())
        binding.status.setText(R.string.download_searching)

        searchJob = lifecycleScope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().init(applicationContext)
                    val request = YoutubeDLRequest("ytsearch10:$normalizedQuery")
                        .addOption("--dump-single-json")
                        .addOption("--flat-playlist")
                        .addOption("--skip-download")
                        .addOption("--no-warnings")
                    parseResults(YoutubeDL.getInstance().execute(request).out)
                }
                adapter.submitList(results)
                binding.empty.isVisible = results.isEmpty()
                if (results.isEmpty()) {
                    binding.status.setText(R.string.download_search_no_results)
                } else {
                    binding.status.text = ""
                }
            } catch (error: Exception) {
                binding.status.text = getString(
                    R.string.download_search_failed,
                    error.message ?: error.javaClass.simpleName
                )
                binding.empty.isVisible = true
            } finally {
                binding.progress.isVisible = false
                binding.searchButton.isEnabled = true
            }
        }
    }

    private fun parseResults(jsonText: String): List<DownloadSearchResult> {
        val response = JSONObject(jsonText)
        val entries = response.optJSONArray("entries") ?: return emptyList()
        return buildList {
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                val pageUrl = entry.optString("webpage_url").takeIf { it.isHttpUrl() }
                val directUrl = entry.optString("url").takeIf { it.isHttpUrl() }
                val extractor = entry.optString("ie_key", entry.optString("extractor_key"))
                val videoId = entry.optString("id")
                val url = pageUrl ?: directUrl ?: if (
                    extractor.contains("youtube", ignoreCase = true) &&
                    videoId.isNotBlank()
                ) {
                    "https://www.youtube.com/watch?v=$videoId"
                } else {
                    null
                } ?: continue
                add(
                    DownloadSearchResult(
                        title = entry.optString("title").ifBlank { url },
                        url = url,
                        duration = entry.optDouble("duration", 0.0).toLong(),
                        thumbnail = entry.optString("thumbnail").takeIf { it.isHttpUrl() }
                    )
                )
            }
        }
    }

    private fun String.isHttpUrl(): Boolean {
        val uri = Uri.parse(this)
        return uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
    }

    data class DownloadSearchResult(
        val title: String,
        val url: String,
        val duration: Long,
        val thumbnail: String?
    )
}
