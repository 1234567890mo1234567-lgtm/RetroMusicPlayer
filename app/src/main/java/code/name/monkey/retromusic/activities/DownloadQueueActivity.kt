package code.name.monkey.retromusic.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding
import code.name.monkey.retromusic.downloads.DownloadsScreen

class DownloadQueueActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityDownloadQueueBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
        DownloadsScreen(this, binding, this).bind()
    }
}
