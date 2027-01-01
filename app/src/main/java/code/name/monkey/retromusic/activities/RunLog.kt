package code.name.monkey.retromusic.activities

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ItemRunRecordBinding
import code.name.monkey.retromusic.databinding.ViewRunLogBinding
import code.name.monkey.retromusic.fitness.RunPoster
import code.name.monkey.retromusic.fitness.RunRecord
import code.name.monkey.retromusic.fitness.RunStore
import code.name.monkey.retromusic.views.StepsChartView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * Daily step total, chart, streak and photo log under the running timer. Create it as a field of
 * the activity so the result launchers are registered in time.
 */
class RunLog(private val activity: AppCompatActivity) : SensorEventListener {

    private val store by lazy { RunStore(activity) }
    private var binding: ViewRunLogBinding? = null
    private var goal: () -> Int = { 5000 }
    private var current: () -> RunRecord = { RunRecord(System.currentTimeMillis(), 0, 0, 0.0) }
    private var chartDays = 7
    private var showAll = false

    /** Set while the camera or gallery is open; survives the activity being recreated. */
    private var pending: RunRecord? = null

    private val sensors by lazy { activity.getSystemService(SensorManager::class.java) }
    private val counter by lazy { sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }
    private val detector by lazy { sensors.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) }

    private val temporaryPhoto get() = File(store.photo(0).parentFile, "incoming.jpg")

    private val stepPermission = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            listen()
        } else if (!activity.shouldShowRequestPermissionRationale(
                Manifest.permission.ACTIVITY_RECOGNITION
            )
        ) {
            // Android will not ask again, so the switch is in the app settings
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.packageName, null)
                )
            )
        }
        refresh()
    }

    private val cameraPermission = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) openCamera() else toast(R.string.run_log_camera_denied) }

    private val camera = activity.registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { taken -> finishPhoto(taken) }

    private val gallery = activity.registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val copied = uri != null && runCatching {
            activity.contentResolver.openInputStream(uri)!!.use { input ->
                temporaryPhoto.outputStream().use(input::copyTo)
            }
        }.isSuccess
        finishPhoto(copied)
    }

    fun attach(
        view: ViewRunLogBinding,
        stepGoal: () -> Int,
        currentRun: () -> RunRecord,
        savedState: Bundle?,
    ) {
        binding = view
        goal = stepGoal
        current = currentRun
        savedState?.getLong(STATE_ID)?.takeIf { it > 0 }?.let { id ->
            pending = RunRecord(
                id,
                savedState.getLong(STATE_DURATION),
                savedState.getInt(STATE_STEPS),
                savedState.getDouble(STATE_KM),
                savedState.getString(STATE_NOTE).orEmpty()
            )
        }
        view.grantSteps.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                stepPermission.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            }
        }
        view.manualSteps.setOnClickListener { addManualSteps() }
        view.chartRange.setOnClickListener {
            chartDays = if (chartDays == 7) 30 else 7
            refresh()
        }
        view.snapshot.setOnClickListener { choosePhoto(current()) }
        view.showAll.setOnClickListener {
            showAll = true
            refresh()
        }
        refresh()
    }

    fun save(state: Bundle) {
        val record = pending ?: return
        state.putLong(STATE_ID, record.id)
        state.putLong(STATE_DURATION, record.durationMs)
        state.putInt(STATE_STEPS, record.steps)
        state.putDouble(STATE_KM, record.distanceKm)
        state.putString(STATE_NOTE, record.note)
    }

    fun add(record: RunRecord) {
        store.put(record)
        refresh()
    }

    fun resume() {
        listen()
        refresh()
    }

    fun pause() = sensors.unregisterListener(this)

    private fun allowed() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(activity, Manifest.permission.ACTIVITY_RECOGNITION) ==
        PackageManager.PERMISSION_GRANTED

    private fun listen() {
        sensors.unregisterListener(this)
        if (!allowed()) return
        val sensor = counter ?: detector ?: return
        if (counter != null) {
            ContextCompat.startForegroundService(
                activity, Intent(activity, code.name.monkey.retromusic.fitness.StepService::class.java)
            )
        }
        sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_STEP_COUNTER) {
            store.onCounterReading(event.values[0].toLong())
        } else {
            store.addSteps(1)
        }
        refreshSteps()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun refreshSteps() {
        val view = binding ?: return
        val today = store.stepsOn(store.day(0))
        val hasSensor = counter != null || detector != null
        view.sensorState.text = activity.getString(
            when {
                !hasSensor -> R.string.steps_no_sensor
                !allowed() -> R.string.steps_need_permission
                else -> R.string.steps_sensor_active
            },
            today
        )
        view.grantSteps.isVisible = hasSensor && !allowed()
        view.streak.text = activity.getString(R.string.run_log_streak, store.streak(goal()))
        view.chartRange.text = activity.getString(R.string.run_log_range, chartDays)
        val records = store.records()
        view.weekly.text = weekly(records)
        view.chart.show(
            (chartDays - 1 downTo 0).map { back ->
                val day = store.day(back)
                val date = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -back) }
                val label = if (chartDays == 7) {
                    date.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.getDefault())
                        .orEmpty()
                } else {
                    date.get(Calendar.DAY_OF_MONTH).toString()
                }
                StepsChartView.Day(label, store.stepsOn(day), records.count { store.dayOf(it.id) == day })
            },
            goal()
        )
    }

    /** The last seven days against the seven before them. */
    private fun weekly(records: List<RunRecord>): String {
        fun steps(days: IntRange) = days.sumOf { store.stepsOn(store.day(it)) }
        fun runs(days: IntRange): List<RunRecord> {
            val wanted = days.map { store.day(it) }.toSet()
            return records.filter { store.dayOf(it.id) in wanted }
        }
        val thisWeek = steps(0..6)
        val lastWeek = steps(7..13)
        val change = if (lastWeek > 0) {
            String.format(Locale.getDefault(), "%+d%%", (thisWeek - lastWeek) * 100L / lastWeek)
        } else {
            "—"
        }
        val current = runs(0..6)
        val previous = runs(7..13)
        return activity.getString(
            R.string.run_log_weekly,
            thisWeek, lastWeek, change,
            current.size, previous.size,
            current.sumOf { it.distanceKm }, previous.sumOf { it.distanceKm }
        )
    }

    private fun addManualSteps() {
        val input = EditText(activity).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.steps_manual_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                store.addSteps(input.text.toString().toIntOrNull()?.coerceAtMost(100_000) ?: 0)
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refresh() {
        val view = binding ?: return
        refreshSteps()
        val records = store.records()
        view.emptyLog.isVisible = records.isEmpty()
        view.showAll.isVisible = !showAll && records.size > PAGE
        view.records.removeAllViews()
        records.take(if (showAll) records.size else PAGE).forEach { record ->
            val row = ItemRunRecordBinding.inflate(LayoutInflater.from(activity), view.records, false)
            row.recordDate.text = date(record)
            row.recordStats.text = stats(record)
            row.recordNote.text = record.note
            row.recordNote.isVisible = record.note.isNotBlank()
            load(record, row.recordPhoto)
            row.root.setOnClickListener { open(record) }
            view.records.addView(row.root)
        }
    }

    private fun load(record: RunRecord, target: ImageView) {
        val photo = store.photo(record.id)
        Glide.with(activity)
            .load(photo)
            // A replaced photo keeps its file name
            .diskCacheStrategy(DiskCacheStrategy.NONE)
            .skipMemoryCache(true)
            .error(R.drawable.ic_directions_run_placeholder)
            .into(target)
    }

    private fun date(record: RunRecord): String = DateUtils.formatDateTime(
        activity,
        record.id,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
    )

    private fun stats(record: RunRecord): String = activity.getString(
        R.string.run_log_stats,
        DateUtils.formatElapsedTime(record.durationMs / 1000),
        record.steps,
        record.distanceKm
    )

    private fun open(record: RunRecord) {
        val padding = (20 * activity.resources.displayMetrics.density).toInt()
        val photo = ImageView(activity).apply {
            adjustViewBounds = true
            maxHeight = padding * 14
        }
        val details = TextView(activity).apply { text = "${date(record)}\n${stats(record)}" }
        val note = EditText(activity).apply {
            setText(record.note)
            setHint(R.string.run_log_note)
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, 0)
            if (store.photo(record.id).exists()) addView(photo)
            addView(details)
            addView(note)
        }
        if (store.photo(record.id).exists()) load(record, photo)
        fun updated() = record.copy(note = note.text.toString().trim())
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(android.widget.ScrollView(activity).apply { addView(content) })
            .setPositiveButton(android.R.string.ok) { _, _ -> add(updated()) }
            .setNeutralButton(R.string.run_share) { _, _ -> chooseShare(updated()) }
            .setNegativeButton(R.string.action_delete) { _, _ -> confirmDelete(record) }
            .create()
        val change = com.google.android.material.button.MaterialButton(activity).apply {
            setText(R.string.run_log_change_photo)
            setOnClickListener {
                dialog.dismiss()
                choosePhoto(updated())
            }
        }
        content.addView(change)
        dialog.show()
    }

    private fun confirmDelete(record: RunRecord) {
        MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.run_log_delete_confirm)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                store.delete(record.id)
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseShare(record: RunRecord) {
        val choices = arrayOf(
            activity.getString(R.string.run_poster),
            activity.getString(R.string.run_share_plain)
        )
        MaterialAlertDialogBuilder(activity)
            .setItems(choices) { _, which -> if (which == 0) sharePoster(record) else share(record) }
            .show()
    }

    private fun sharePoster(record: RunRecord) {
        add(record)
        val target = File(store.photo(record.id).parentFile, "poster.jpg")
        val time = DateUtils.formatElapsedTime(record.durationMs / 1000)
        val lines = mutableListOf(
            activity.getString(R.string.run_poster_time, time, record.steps)
        )
        if (record.distanceKm >= 0.1) {
            val pace = (record.durationMs / 1000 / record.distanceKm).toLong()
            lines += activity.getString(R.string.run_poster_pace, DateUtils.formatElapsedTime(pace))
        }
        if (record.note.isNotBlank()) lines += record.note.replace('\n', ' ').take(60)
        runCatching {
            RunPoster.write(
                target,
                store.photo(record.id),
                date(record),
                String.format(Locale.getDefault(), "%.2f", record.distanceKm),
                activity.getString(R.string.run_poster_km),
                lines
            )
            val send = Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, uriFor(target))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(Intent.createChooser(send, null))
        }.onFailure { toast(R.string.run_poster_failed) }
    }

    private fun share(record: RunRecord) {
        add(record)
        val text = listOf(date(record), stats(record), record.note)
            .filter(String::isNotBlank).joinToString("\n")
        val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, text)
        val photo = store.photo(record.id)
        if (photo.exists()) {
            send.type = "image/jpeg"
            send.putExtra(Intent.EXTRA_STREAM, uriFor(photo))
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            send.type = "text/plain"
        }
        activity.startActivity(Intent.createChooser(send, null))
    }

    private fun uriFor(file: File): Uri =
        FileProvider.getUriForFile(activity, activity.packageName, file)

    private fun choosePhoto(record: RunRecord) {
        pending = record
        val choices = arrayOf(
            activity.getString(R.string.run_log_camera),
            activity.getString(R.string.run_log_gallery),
            activity.getString(R.string.run_log_no_photo)
        )
        MaterialAlertDialogBuilder(activity)
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA)
                        == PackageManager.PERMISSION_GRANTED
                    ) openCamera() else cameraPermission.launch(Manifest.permission.CAMERA)

                    1 -> gallery.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )

                    else -> {
                        add(record)
                        pending = null
                    }
                }
            }
            .show()
    }

    private fun openCamera() {
        runCatching { camera.launch(uriFor(temporaryPhoto)) }
            .onFailure { toast(R.string.run_log_camera_denied) }
    }

    private fun finishPhoto(success: Boolean) {
        val record = pending
        val incoming = temporaryPhoto
        if (success && record != null && incoming.length() > 0) {
            incoming.copyTo(store.photo(record.id), overwrite = true)
            add(record)
        }
        incoming.delete()
        pending = null
    }

    private fun toast(message: Int) =
        android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_SHORT).show()

    private companion object {
        const val PAGE = 10
        const val STATE_ID = "log_id"
        const val STATE_DURATION = "log_duration"
        const val STATE_STEPS = "log_steps"
        const val STATE_KM = "log_km"
        const val STATE_NOTE = "log_note"
    }
}
