/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.adapter.downloads

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadSearchActivity.DownloadSearchResult
import code.name.monkey.retromusic.databinding.ItemDownloadSearchBinding

class DownloadSearchAdapter(
    private val onClick: (DownloadSearchResult) -> Unit
) : ListAdapter<DownloadSearchResult, DownloadSearchAdapter.ResultViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ResultViewHolder =
        ResultViewHolder(
            ItemDownloadSearchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

    override fun onBindViewHolder(holder: ResultViewHolder, position: Int) =
        holder.bind(getItem(position))

    inner class ResultViewHolder(
        private val binding: ItemDownloadSearchBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(result: DownloadSearchResult) {
            binding.title.text = result.title
            binding.url.text = result.url
            binding.duration.text = if (result.duration > 0) {
                val minutes = result.duration / 60
                val seconds = result.duration % 60
                binding.root.context.getString(R.string.download_search_duration, minutes, seconds)
            } else {
                ""
            }
            binding.root.setOnClickListener { onClick(result) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DownloadSearchResult>() {
            override fun areItemsTheSame(
                oldItem: DownloadSearchResult,
                newItem: DownloadSearchResult
            ) = oldItem.url == newItem.url

            override fun areContentsTheSame(
                oldItem: DownloadSearchResult,
                newItem: DownloadSearchResult
            ) = oldItem == newItem
        }
    }
}
