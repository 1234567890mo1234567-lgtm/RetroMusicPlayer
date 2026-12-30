package code.name.monkey.retromusic.activities

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import code.name.monkey.retromusic.R
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import java.util.Locale
import kotlin.math.max

/** Counts jumps by watching the hips through the front camera. Nothing is recorded. */
class JumpRopeActivity : AppCompatActivity() {

    private val detector = PoseDetection.getClient(
        PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build()
    )
    private lateinit var preview: PreviewView
    private lateinit var rope: RopeView
    private lateinit var counter: TextView
    private lateinit var info: TextView
    private var jumps = 0
    private var baseline = 0f
    private var airborne = false

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else info.setText(R.string.jump_need_camera)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        jumps = savedInstanceState?.getInt("jumps") ?: 0
        preview = PreviewView(this)
        rope = RopeView(this)
        counter = label(72f)
        info = label(18f)
        val root = FrameLayout(this)
        root.addView(preview)
        root.addView(rope)
        val top = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        val bottom = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        val margin = (48 * resources.displayMetrics.density).toInt()
        root.addView(counter, FrameLayout.LayoutParams(wrap, wrap, top).apply { topMargin = margin })
        root.addView(info, FrameLayout.LayoutParams(wrap, wrap, bottom).apply { bottomMargin = margin })
        setContentView(root)
        show()
        info.setText(R.string.jump_hint)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    private fun label(size: Float) = TextView(this).apply {
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setShadowLayer(12f, 0f, 0f, Color.BLACK)
    }

    private fun startCamera() {
        val controller = LifecycleCameraController(this)
        controller.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.setImageAnalysisAnalyzer(ContextCompat.getMainExecutor(this)) { analyze(it) }
        controller.bindToLifecycle(this)
        preview.controller = controller
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val image = proxy.image
        if (image == null) {
            proxy.close()
            return
        }
        val rotation = proxy.imageInfo.rotationDegrees
        val turned = rotation % 180 != 0
        val width = if (turned) proxy.height else proxy.width
        val height = if (turned) proxy.width else proxy.height
        detector.process(InputImage.fromMediaImage(image, rotation))
            .addOnSuccessListener { onPose(it, width, height) }
            .addOnCompleteListener { proxy.close() }
    }

    private fun onPose(pose: Pose, width: Int, height: Int) {
        fun point(type: Int) =
            pose.getPoseLandmark(type)?.takeIf { it.inFrameLikelihood > 0.6f }?.position
        val leftHip = point(PoseLandmark.LEFT_HIP)
        val rightHip = point(PoseLandmark.RIGHT_HIP)
        val shoulder = point(PoseLandmark.LEFT_SHOULDER)
        if (leftHip == null || rightHip == null || shoulder == null) {
            info.setText(R.string.jump_hint)
            rope.clear()
            baseline = 0f
            return
        }
        val hip = (leftHip.y + rightHip.y) / 2f
        val torso = max(hip - shoulder.y, 1f)
        if (baseline == 0f) baseline = hip
        val lift = (baseline - hip) / torso
        if (!airborne && lift > 0.12f) {
            airborne = true
            jumps++
            counter.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else if (airborne && lift < 0.04f) {
            airborne = false
        }
        // The standing height follows slowly, so stepping closer or away is fine
        if (!airborne) baseline += (hip - baseline) * 0.08f
        show()

        // The preview fills the screen and is mirrored for the front camera
        val scale = max(rope.width / width.toFloat(), rope.height / height.toFloat())
        fun map(p: PointF) = PointF(
            rope.width / 2f - (p.x - width / 2f) * scale,
            rope.height / 2f + (p.y - height / 2f) * scale
        )
        val left = point(PoseLandmark.LEFT_WRIST)
        val right = point(PoseLandmark.RIGHT_WRIST)
        val ankle = point(PoseLandmark.LEFT_ANKLE)
        if (left != null && right != null) {
            val under = ankle?.y ?: (hip + torso * 1.6f)
            val turn = if (airborne) under + torso * 0.3f else shoulder.y - torso * 1.6f
            val middle = PointF((left.x + right.x) / 2f, turn)
            rope.draw(map(left), map(middle), map(right))
        } else {
            rope.clear()
        }
    }

    private fun show() {
        counter.text = jumps.toString()
        // Rough estimate: about 0.1 kcal for each jump
        info.text = String.format(Locale.US, "%.1f kcal", jumps * 0.1)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("jumps", jumps)
    }

    override fun onDestroy() {
        detector.close()
        super.onDestroy()
    }

    private class RopeView(context: Context) : View(context) {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 8 * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#FF39FF6A")
        }

        fun draw(from: PointF, through: PointF, to: PointF) {
            path.reset()
            path.moveTo(from.x, from.y)
            path.cubicTo(from.x, through.y, to.x, through.y, to.x, to.y)
            invalidate()
        }

        fun clear() {
            path.reset()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(path, paint)
        }
    }
}
