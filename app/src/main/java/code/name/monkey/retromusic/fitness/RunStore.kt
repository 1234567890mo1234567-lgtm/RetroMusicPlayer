package code.name.monkey.retromusic.fitness

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class RunRecord(
    val id: Long,
    val durationMs: Long,
    val steps: Int,
    val distanceKm: Double,
    val note: String = "",
)

/** Runs and daily step totals, kept on this device only. */
class RunStore(context: Context) {
    private val preferences =
        context.getSharedPreferences("retro_plus_fitness", Context.MODE_PRIVATE)
    private val photoFolder = File(context.filesDir, "run_photos")

    /** The record id is its creation time, so it doubles as the run date. */
    fun photo(id: Long): File {
        photoFolder.mkdirs()
        return File(photoFolder, "$id.jpg")
    }

    fun records(): List<RunRecord> = runCatching {
        val array = JSONArray(preferences.getString(KEY_RECORDS, "[]"))
        List(array.length()) {
            val item = array.getJSONObject(it)
            RunRecord(
                item.getLong("id"),
                item.optLong("duration"),
                item.optInt("steps"),
                item.optDouble("km", 0.0),
                item.optString("note")
            )
        }.sortedByDescending(RunRecord::id)
    }.getOrDefault(emptyList())

    fun put(record: RunRecord) = write(records().filterNot { it.id == record.id } + record)

    fun delete(id: Long) {
        photo(id).delete()
        write(records().filterNot { it.id == id })
    }

    private fun write(records: List<RunRecord>) {
        val array = JSONArray()
        records.forEach {
            array.put(
                JSONObject().put("id", it.id).put("duration", it.durationMs)
                    .put("steps", it.steps).put("km", it.distanceKm).put("note", it.note)
            )
        }
        preferences.edit().putString(KEY_RECORDS, array.toString()).apply()
    }

    fun stepsOn(day: String): Int = preferences.getInt(KEY_DAY + day, 0)

    fun addSteps(count: Int) {
        if (count <= 0) return
        val day = day(0)
        preferences.edit().putInt(KEY_DAY + day, stepsOn(day) + count).apply()
    }

    /**
     * The step counter reports a total since boot. Only the growth since the last reading on the
     * same day is credited, so steps are never moved from one day to another.
     */
    fun onCounterReading(total: Long) {
        val today = day(0)
        val last = preferences.getLong(KEY_LAST_TOTAL, -1L)
        if (last >= 0 && preferences.getString(KEY_LAST_DAY, null) == today) {
            addSteps((if (total >= last) total - last else total).toInt())
        }
        preferences.edit().putLong(KEY_LAST_TOTAL, total).putString(KEY_LAST_DAY, today).apply()
    }

    /** Days in a row with a saved run or a reached goal. Today may still be open. */
    fun streak(goal: Int): Int {
        val runDays = records().map { dayOf(it.id) }.toSet()
        fun active(day: String) = day in runDays || stepsOn(day) >= goal
        var back = if (active(day(0))) 0 else 1
        var count = 0
        while (count < 3650 && active(day(back))) {
            count++
            back++
        }
        return count
    }

    fun dayOf(time: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(time)

    fun day(daysBack: Int): String =
        dayOf(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysBack) }.timeInMillis)

    private companion object {
        const val KEY_RECORDS = "records"
        const val KEY_DAY = "steps_"
        const val KEY_LAST_TOTAL = "last_total"
        const val KEY_LAST_DAY = "last_day"
    }
}
