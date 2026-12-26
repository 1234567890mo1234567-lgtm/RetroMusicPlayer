/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 */
package code.name.monkey.retromusic.fragments.videos

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import code.name.monkey.retromusic.model.Video
import code.name.monkey.retromusic.repository.VideoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class VideoSortOrder(val sqlOrder: String) {
    DATE_DESC(VideoRepository.DEFAULT_SORT_ORDER),
    TITLE_ASC(VideoRepository.SORT_TITLE_ASC),
    DURATION_DESC(VideoRepository.SORT_DURATION_DESC),
    SIZE_DESC(VideoRepository.SORT_SIZE_DESC),
}

class VideosViewModel(
    private val videoRepository: VideoRepository,
) : ViewModel() {

    private val _videos = MutableLiveData<List<Video>>(emptyList())
    val videos: LiveData<List<Video>> = _videos

    private val _sortOrder = MutableLiveData(VideoSortOrder.DATE_DESC)
    val sortOrder: LiveData<VideoSortOrder> = _sortOrder

    fun loadVideos() {
        val currentSort = _sortOrder.value ?: VideoSortOrder.DATE_DESC
        viewModelScope.launch(Dispatchers.IO) {
            _videos.postValue(videoRepository.videos(currentSort.sqlOrder))
        }
    }

    fun setSortOrder(order: VideoSortOrder) {
        if (_sortOrder.value == order) return
        _sortOrder.value = order
        loadVideos()
    }
}
