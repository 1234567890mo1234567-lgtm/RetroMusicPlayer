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

import android.content.Context
import android.content.SharedPreferences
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
    context: Context,
) : ViewModel() {

    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val _videos = MutableLiveData<List<Video>>(emptyList())
    val videos: LiveData<List<Video>> = _videos

    private val _sortOrder = MutableLiveData(VideoSortOrder.DATE_DESC)
    val sortOrder: LiveData<VideoSortOrder> = _sortOrder

    private val _favoriteVideoIds = MutableLiveData(readFavoriteIds())
    val favoriteVideoIds: LiveData<Set<Long>> = _favoriteVideoIds

    fun loadVideos() {
        val currentSort = _sortOrder.value ?: VideoSortOrder.DATE_DESC
        viewModelScope.launch(Dispatchers.IO) {
            val videos = videoRepository.videos(currentSort.sqlOrder)
                .filterNot { it.id in readHiddenVideoIds() }
            val orderedVideos = if (preferences.getBoolean(KEY_CUSTOM_ORDER, false)) {
                val order = readVideoOrder().withIndex().associate { it.value to it.index }
                videos.sortedBy { order[it.id] ?: Int.MAX_VALUE }
            } else {
                videos
            }
            _favoriteVideoIds.postValue(readFavoriteIds())
            _videos.postValue(orderedVideos)
        }
    }

    fun setSortOrder(order: VideoSortOrder) {
        if (_sortOrder.value == order &&
            !preferences.getBoolean(KEY_CUSTOM_ORDER, false)
        ) return
        _sortOrder.value = order
        preferences.edit().putBoolean(KEY_CUSTOM_ORDER, false).apply()
        loadVideos()
    }

    fun toggleFavorite(videoId: Long) {
        val favoriteIds = readFavoriteIds().toMutableSet()
        if (!favoriteIds.add(videoId)) favoriteIds.remove(videoId)
        preferences.edit()
            .putStringSet(KEY_FAVORITES, favoriteIds.map { it.toString() }.toSet())
            .apply()
        _favoriteVideoIds.value = favoriteIds
    }

    fun removeFromActiveList(videoId: Long) {
        val hiddenIds = readHiddenVideoIds().toMutableSet().apply { add(videoId) }
        preferences.edit()
            .putStringSet(KEY_HIDDEN, hiddenIds.map { it.toString() }.toSet())
            .apply()
        _videos.value = _videos.value.orEmpty().filterNot { it.id == videoId }
    }

    fun restoreToActiveList(videoId: Long) {
        val hiddenIds = readHiddenVideoIds().toMutableSet().apply { remove(videoId) }
        preferences.edit()
            .putStringSet(KEY_HIDDEN, hiddenIds.map { it.toString() }.toSet())
            .apply()
        loadVideos()
    }

    fun saveVideoOrder(videoIds: List<Long>) {
        preferences.edit()
            .putString(KEY_VIDEO_ORDER, videoIds.joinToString(","))
            .putBoolean(KEY_CUSTOM_ORDER, true)
            .apply()
    }

    private fun readFavoriteIds(): Set<Long> =
        preferences.getStringSet(KEY_FAVORITES, emptySet())
            .orEmpty()
            .mapNotNull(String::toLongOrNull)
            .toSet()

    private fun readVideoOrder(): List<Long> =
        preferences.getString(KEY_VIDEO_ORDER, "")
            .orEmpty()
            .split(',')
            .mapNotNull(String::toLongOrNull)

    private fun readHiddenVideoIds(): Set<Long> =
        preferences.getStringSet(KEY_HIDDEN, emptySet())
            .orEmpty()
            .mapNotNull(String::toLongOrNull)
            .toSet()

    companion object {
        const val PREFERENCES = "video_library_preferences"
        const val KEY_FAVORITES = "favorite_video_ids"
        const val KEY_HIDDEN = "hidden_video_ids"
        const val KEY_VIDEO_ORDER = "video_order"
        const val KEY_CUSTOM_ORDER = "custom_order_enabled"
    }
}
