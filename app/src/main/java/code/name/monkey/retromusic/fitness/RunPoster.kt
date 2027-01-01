package code.name.monkey.retromusic.fitness

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import java.io.File

/** A story-sized picture of one run, made from its saved numbers and photo. */
object RunPoster {
    private const val WIDTH = 1080
    private const val HEIGHT = 1920
    private const val MARGIN = 80f

    /**
     * Draws the poster into [target]. [lines] are the smaller facts under the distance; a missing
     * [photo] leaves a plain background.
     */
    fun write(
        target: File,
        photo: File,
        title: String,
        distance: String,
        unit: String,
        lines: List<String>,
    ) {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        background(canvas, photo)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
        }
        fun text(value: String, y: Float, size: Float, bold: Boolean = false) {
            paint.textSize = size
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            val room = WIDTH - MARGIN * 2
            val width = paint.measureText(value)
            if (width > room) paint.textSize = size * room / width
            canvas.drawText(value, WIDTH / 2f, y, paint)
        }
        text(title, 180f, 56f, bold = true)
        text(distance, 1420f, 260f, bold = true)
        text(unit, 1500f, 52f)
        lines.forEachIndexed { index, line -> text(line, 1610f + index * 80f, 50f) }
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.recycle()
    }

    private fun background(canvas: Canvas, photo: File) {
        canvas.drawColor(Color.rgb(16, 18, 32))
        decode(photo)?.let { image ->
            // Fill the poster and crop what hangs over the edges
            val scale = maxOf(WIDTH.toFloat() / image.width, HEIGHT.toFloat() / image.height)
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate((WIDTH - image.width * scale) / 2f, (HEIGHT - image.height * scale) / 2f)
            }
            canvas.drawBitmap(image, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
            image.recycle()
        }
        // Darken the top and bottom so the white text stays readable on any photo
        val shade = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, HEIGHT.toFloat(),
                intArrayOf(0xB0000000.toInt(), 0x10000000, 0x30000000, 0xE6000000.toInt()),
                floatArrayOf(0f, 0.25f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), shade)
    }

    private fun decode(photo: File): Bitmap? {
        if (!photo.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photo.path, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (bounds.outHeight / (inSampleSize * 2) >= HEIGHT &&
                bounds.outWidth / (inSampleSize * 2) >= WIDTH
            ) {
                inSampleSize *= 2
            }
        }
        val image = BitmapFactory.decodeFile(photo.path, options) ?: return null
        // Camera photos are often stored sideways, with the turn noted beside them
        val turn = when (
            ExifInterface(photo.path)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return image
        }
        val matrix = Matrix().apply { postRotate(turn) }
        return Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true)
    }
}
