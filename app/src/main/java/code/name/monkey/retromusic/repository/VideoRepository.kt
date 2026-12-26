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
package code.name.monkey.retromusic.repository

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore
import code.name.monkey.retromusic.model.Video

interface VideoRepository {
    fun videos(sortOrder: String = DEFAULT_SORT_ORDER): List<Video>
    fun searchVideos(query: String): List<Video>

    companion object {
        const val DEFAULT_SORT_ORDER = "${MediaStore.Video.Media.DATE_ADDED} DESC"
        const val SORT_TITLE_ASC = "${MediaStore.Video.Media.DISPLAY_NAME} ASC"
        const val SORT_DURATION_DESC = "${MediaStore.Video.Media.DURATION} DESC"
        const val SORT_SIZE_DESC = "${MediaStore.Video.Media.SIZE} DESC"
    }
}

class RealVideoRepository(
    private val contentResolver: ContentResolver,
) : VideoRepository {

    override fun videos(sortOrder: String): List<Video> {
        return queryVideos(selection = null, selectionArgs = null, sortOrder = sortOrder)
    }

    override fun searchVideos(query: String): List<Video> {
        if (query.isBlank()) return emptyList()
        val pattern = "%${query.trim()}%"
        return queryVideos(
            selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ? OR ${MediaStore.Video.Media.TITLE} LIKE ? OR ${MediaStore.Video.Media.BUCKET_DISPLAY_NAME} LIKE ?",
            selectionArgs = arrayOf(pattern, pattern, pattern),
            sortOrder = VideoRepository.SORT_TITLE_ASC
        )
    }

    private fun queryVideos(
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String,
    ): List<Video> {
        val result = mutableListOf<Video>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
        )

        try {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                val titleCol = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
                val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val dateCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val bucketCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)

                if (idCol == -1) return emptyList()

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = if (nameCol != -1) cursor.getString(nameCol) else null
                    val rawTitle = if (titleCol != -1) cursor.getString(titleCol) else null
                    val title = when {
                        !rawTitle.isNullOrBlank() -> rawTitle
                        !displayName.isNullOrBlank() -> displayName.substringBeforeLast('.')
                        else -> "Video $id"
                    }
                    val duration = if (durationCol != -1) cursor.getLong(durationCol) else 0L
                    val size = if (sizeCol != -1) cursor.getLong(sizeCol) else 0L
                    val dateAdded = if (dateCol != -1) cursor.getLong(dateCol) else 0L
                    val data = if (dataCol != -1) cursor.getString(dataCol).orEmpty() else ""
                    val bucket = if (bucketCol != -1) cursor.getString(bucketCol).orEmpty() else ""
                    val width = if (widthCol != -1) cursor.getInt(widthCol) else 0
                    val height = if (heightCol != -1) cursor.getInt(heightCol) else 0
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    result.add(
                        Video(
                            id = id,
                            title = title,
                            duration = duration,
                            size = size,
                            dateAdded = dateAdded,
                            data = data,
                            bucketName = bucket,
                            width = width,
                            height = height,
                            contentUri = contentUri,
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }
}
