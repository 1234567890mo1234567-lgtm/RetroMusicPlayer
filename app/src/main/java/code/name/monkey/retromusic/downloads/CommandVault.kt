package code.name.monkey.retromusic.downloads

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Toast
import android.widget.EditText
import android.widget.LinearLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject

/** Terminal commands the user chose to keep, with a category and an optional pin. */
object CommandVault {
    private data class Saved(
        val name: String,
        val category: String,
        val command: String,
        val pinned: Boolean = false
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("command_vault", Context.MODE_PRIVATE)

    private val PLACEHOLDER = Regex("""\{([\p{L}\p{N}_ ]+)\}""")

    private fun load(context: Context): List<Saved> =
        runCatching { parse(prefs(context).getString("items", "[]").orEmpty()) }
            .getOrDefault(emptyList())

    private fun parse(json: String): List<Saved> {
        val array = JSONArray(json)
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            Saved(o.getString("n"), o.getString("c"), o.getString("v"), o.getBoolean("p"))
        }
    }

    private fun store(context: Context, items: List<Saved>) {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject().put("n", it.name).put("c", it.category)
                    .put("v", it.command).put("p", it.pinned)
            )
        }
        prefs(context).edit().putString("items", array.toString()).apply()
    }

    fun show(context: Context, current: String, onPick: (String) -> Unit) {
        val items = load(context)
            .sortedWith(compareByDescending<Saved> { it.pinned }.thenBy { it.category })
        val labels = items.map {
            val pin = if (it.pinned) "📌 " else ""
            val group = if (it.category.isEmpty()) "" else "[${it.category}] "
            "$pin$group${it.name}\n${it.command}"
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("الأوامر المحفوظة")
            .setPositiveButton("إضافة") { _, _ -> add(context, current, onPick) }
            .setNeutralButton("تصدير") { _, _ -> export(context) }
            .setNegativeButton("استيراد") { _, _ -> import(context, onPick) }
        if (items.isEmpty()) {
            dialog.setMessage("مفيش أوامر محفوظة لسه")
        } else {
            dialog.setItems(labels.toTypedArray()) { _, i -> actions(context, items[i], onPick) }
        }
        dialog.show()
    }

    private fun actions(context: Context, item: Saved, onPick: (String) -> Unit) {
        val pin = if (item.pinned) "إلغاء التثبيت" else "تثبيت"
        MaterialAlertDialogBuilder(context)
            .setTitle(item.name)
            .setItems(arrayOf("استخدام", pin, "مسح")) { _, choice ->
                if (choice == 0) {
                    fill(context, item.command, onPick)
                } else {
                    val all = load(context).toMutableList()
                    val index = all.indexOf(item)
                    if (index >= 0) {
                        if (choice == 1) all[index] = item.copy(pinned = !item.pinned)
                        else all.removeAt(index)
                        store(context, all)
                    }
                    show(context, "", onPick)
                }
            }
            .show()
    }

    /** Words in braces, such as {url}, are asked for before the command is used. */
    private fun fill(context: Context, command: String, onPick: (String) -> Unit) {
        val names = PLACEHOLDER.findAll(command).map { it.groupValues[1] }.distinct().toList()
        if (names.isEmpty()) return onPick(command)
        val fields = names.map { EditText(context).apply { hint = it } }
        MaterialAlertDialogBuilder(context)
            .setTitle("أكمل الأمر")
            .setView(column(context, fields))
            .setPositiveButton("استخدام") { _, _ ->
                onPick(
                    PLACEHOLDER.replace(command) {
                        fields[names.indexOf(it.groupValues[1])].text.toString().trim()
                    }
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** A saved command may hold a password or a cookie, so sharing asks first. */
    private fun export(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle("تصدير الأوامر")
            .setMessage("اتأكد إن مفيش باسورد أو كوكيز جوه أي أمر قبل ما تشاركه.")
            .setPositiveButton("مشاركة") { _, _ ->
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, prefs(context).getString("items", "[]"))
                context.startActivity(Intent.createChooser(send, null))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun import(context: Context, onPick: (String) -> Unit) {
        val input = EditText(context).apply {
            hint = "الصق النص اللي صدّرته"
            maxLines = 6
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("استيراد الأوامر")
            .setView(column(context, listOf(input)))
            .setPositiveButton("استيراد") { _, _ ->
                val added = runCatching { parse(input.text.toString().trim()) }.getOrNull()
                if (added == null) {
                    Toast.makeText(context, "النص ده مش ملف أوامر", Toast.LENGTH_LONG).show()
                } else {
                    val old = load(context)
                    val known = old.map { it.command }.toSet()
                    store(context, old + added.filter { it.command !in known }.distinctBy { it.command })
                    show(context, "", onPick)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun column(context: Context, views: List<View>) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = (24 * resources.displayMetrics.density).toInt()
        setPadding(side, 0, side, 0)
        views.forEach { addView(it) }
    }

    private fun add(context: Context, current: String, onPick: (String) -> Unit) {
        fun field(label: String, value: String = "") = EditText(context).apply {
            hint = label
            setText(value)
        }
        val name = field("الاسم")
        val category = field("التصنيف (اختياري)")
        val command = field("الأمر", current)
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val side = (24 * resources.displayMetrics.density).toInt()
            setPadding(side, 0, side, 0)
            addView(name)
            addView(category)
            addView(command)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("حفظ أمر")
            .setView(form)
            .setPositiveButton("حفظ") { _, _ ->
                val value = command.text.toString().trim()
                if (value.isNotEmpty()) {
                    val title = name.text.toString().trim().ifEmpty { value }
                    store(context, load(context) + Saved(title, category.text.toString().trim(), value))
                }
                show(context, "", onPick)
            }
            .show()
    }
}
