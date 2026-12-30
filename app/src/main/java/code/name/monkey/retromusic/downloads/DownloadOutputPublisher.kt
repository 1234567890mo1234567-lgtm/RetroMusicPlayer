/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.downloads

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.annotation.TargetApi
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import code.name.monkey.retromusic.R
import java.io.File
import java.io.IOException
import java.util.Locale

object DownloadOutputPublisher {
    private const val APP_DIRECTORY = "retro-plus-downloads"
    private const val PUBLIC_DIRECTORY = "Retro Plus"

    fun workingDirectory(context: Context, id: String): File {
        val root = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, Environment.DIRECTORY_DOWNLOADS)
        return File(root, "$APP_DIRECTORY/$id").also {
            if (!it.exists() && !it.mkdirs()) {
                throw IOException(context.getString(R.string.download_location_unavailable))
            }
        }
    }

    fun publish(
        context: Context,
        workingDirectory: File,
        onPublished: (android.net.Uri) -> Unit = {},
    ): Int {
        if (!workingDirectory.exists()) return 0
        val files = workingDirectory.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".part") }
            .toList()
        if (files.isEmpty()) return 0

        files.forEach { file ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                onPublished(publishWithMediaStore(context, file))
            } else {
                publishToLegacyDownloads(context, file)
            }
        }
        workingDirectory.deleteRecursively()
        return files.size
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private fun publishWithMediaStore(context: Context, file: File): android.net.Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(file))
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_DIRECTORY"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException(context.getString(R.string.download_publish_failed, file.name))
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException(context.getString(R.string.download_publish_failed, file.name))
            file.inputStream().use { input ->
                output.use { stream -> input.copyTo(stream) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun publishToLegacyDownloads(context: Context, file: File) {
        val outputDirectory = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            PUBLIC_DIRECTORY
        )
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IOException(context.getString(R.string.download_location_unavailable))
        }
        val output = File(outputDirectory, file.name)
        file.inputStream().use { input ->
            output.outputStream().use { input.copyTo(it) }
        }
        MediaScannerConnection.scanFile(context, arrayOf(output.absolutePath), null, null)
    }

    private fun mimeType(file: File): String {
        val extension = file.extension.lowercase(Locale.ROOT)
        return when (extension) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a", "m4b" -> "audio/mp4"
            "aac" -> "audio/aac"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "vtt" -> "text/vtt"
            "srt" -> "application/x-subrip"
            else -> "application/octet-stream"
        }
    }
}
