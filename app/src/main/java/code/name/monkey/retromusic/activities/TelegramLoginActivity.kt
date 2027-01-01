/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 */
package code.name.monkey.retromusic.activities

import android.content.Context
import kotlin.concurrent.thread
import android.widget.ProgressBar
import android.webkit.MimeTypeMap
import android.text.format.Formatter
import android.provider.MediaStore
import android.os.SystemClock
import android.os.Environment
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import code.name.monkey.retromusic.BuildConfig
import com.google.android.material.button.MaterialButton
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import code.name.monkey.retromusic.downloads.DownloadItem
import code.name.monkey.retromusic.downloads.DownloadQueueStore
import code.name.monkey.retromusic.downloads.DownloadStatus
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi

/** Holds the single TDLib client and the current sign-in step. */
object TelegramSession {
    private var client: Client? = null
    private val main = Handler(Looper.getMainLooper())

    var state: TdApi.AuthorizationState? = null
        private set
    var listener: ((error: String?) -> Unit)? = null

    fun start(context: Context) {
        if (client != null) return
        val appContext = context.applicationContext
        client = Client.create({ update ->
            if (update is TdApi.UpdateFile) {
                main.post { TelegramDownload.onFile(appContext, update.file) }
            }
            if (update is TdApi.UpdateAuthorizationState) {
                main.post { onState(appContext, update.authorizationState) }
            }
        }, null, null)
    }

    private fun onState(context: Context, newState: TdApi.AuthorizationState) {
        state = newState
        when (newState) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> send(parameters(context))
            is TdApi.AuthorizationStateClosed -> {
                client = null
                start(context)
            }
        }
        // Private channels are only known after the chat list is loaded
        if (newState is TdApi.AuthorizationStateReady) {
            send(TdApi.LoadChats().apply { limit = 200 })
        }
        listener?.invoke(null)
    }

    fun request(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit) {
        client?.send(request, { result -> main.post { onResult(result) } })
    }

    private fun parameters(context: Context) = TdApi.SetTdlibParameters().apply {
        // noBackupFilesDir keeps the signed-in session out of cloud backups
        val directory = File(context.noBackupFilesDir, "telegram")
        databaseDirectory = directory.absolutePath
        filesDirectory = File(directory, "files").absolutePath
        databaseEncryptionKey = TelegramKey.get(context, directory)
        useFileDatabase = true
        useChatInfoDatabase = true
        useMessageDatabase = true
        useSecretChats = false
        apiId = BuildConfig.TELEGRAM_API_ID.toIntOrNull() ?: 0
        apiHash = BuildConfig.TELEGRAM_API_HASH
        systemLanguageCode = "en"
        deviceModel = Build.MODEL
        systemVersion = Build.VERSION.RELEASE
        applicationVersion = BuildConfig.VERSION_NAME
    }

    fun send(request: TdApi.Function<*>) {
        client?.send(request, { result ->
            if (result is TdApi.Error) {
                main.post { listener?.invoke("${result.code}: ${result.message}") }
            }
        })
    }
}

/** A random database key, stored only as a blob that the Android Keystore can open. */
private object TelegramKey {
    private const val ALIAS = "retro_telegram_db"

    fun get(context: Context, database: File): ByteArray {
        val blob = File(context.noBackupFilesDir, "telegram.key")
        if (blob.exists()) {
            runCatching {
                val data = blob.readBytes()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, data, 0, 12))
                return cipher.doFinal(data, 12, data.size - 12)
            }
        }
        // An old unencrypted or unreadable session cannot be reused: sign in again
        database.deleteRecursively()
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        blob.writeBytes(cipher.iv + cipher.doFinal(key))
        return key
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, purposes)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }
}

/** Downloads the file of one message that this account is allowed to see and save. */
object TelegramDownload {
    var message = ""
        private set
    var percent = 0
        private set
    var listener: (() -> Unit)? = null
    private var fileId = 0
    private var name = ""
    private var mime = ""
    private var lastBytes = 0L
    private var lastTime = 0L

    private var itemId: String? = null
    private var saving = false

    private fun report(text: String) {
        message = text
        listener?.invoke()
        val id = itemId ?: return
        DownloadQueueStore.update(id) { it.copy(statusText = text, progress = percent, title = name) }
    }

    private fun finish(status: DownloadStatus, text: String, uri: String = "") {
        report(text)
        itemId?.let { id -> DownloadQueueStore.update(id) { it.copy(status = status, fileUri = uri) } }
        itemId = null
        fileId = 0
        saving = false
    }

    fun start(context: Context, link: String) {
        if (itemId != null) {
            message = "استنى التحميل الحالي يخلص أو الغيه"
            listener?.invoke()
            return
        }
        DownloadQueueStore.initialize(context)
        // Trying a link again replaces its earlier row
        DownloadQueueStore.all().filter { it.url == link && it.id.startsWith("tg-") }
            .forEach { DownloadQueueStore.remove(it.id) }
        val id = "tg-" + UUID.randomUUID()
        DownloadQueueStore.add(
            DownloadItem(id, link, false, 0, status = DownloadStatus.DOWNLOADING)
        )
        itemId = id
        name = ""
        percent = 0
        report("بدوّر على الرسالة…")
        TelegramSession.request(TdApi.GetMessageLinkInfo().apply { url = link }) { info ->
            if (itemId != id) return@request
            val found = (info as? TdApi.MessageLinkInfo)?.message
            if (found == null) {
                finish(DownloadStatus.FAILED, "مش قادر أوصل للرسالة. اتأكد من اللينك وإنك عضو في القناة")
                return@request
            }
            TelegramSession.request(TdApi.GetChat().apply { chatId = found.chatId }) { chat ->
                if (itemId != id) return@request
                if (chat !is TdApi.Chat) {
                    val error = chat as? TdApi.Error
                    finish(DownloadStatus.FAILED, "مقدرتش أقرا بيانات القناة: ${error?.code} ${error?.message}")
                } else if (chat.hasProtectedContent) {
                    finish(DownloadStatus.FAILED, "القناة دي مانعة حفظ المحتوى")
                } else {
                    download(found.content)
                }
            }
        }
    }

    private fun download(content: TdApi.MessageContent) {
        val file = when (content) {
            is TdApi.MessageDocument -> content.document.let {
                name = it.fileName; mime = it.mimeType; it.document
            }
            is TdApi.MessageVideo -> content.video.let {
                name = it.fileName; mime = it.mimeType; it.video
            }
            is TdApi.MessageAudio -> content.audio.let {
                name = it.fileName; mime = it.mimeType; it.audio
            }
            is TdApi.MessageAnimation -> content.animation.let {
                name = it.fileName; mime = it.mimeType; it.animation
            }
            is TdApi.MessagePhoto -> content.photo.sizes.lastOrNull()?.let {
                name = ""; mime = "image/jpeg"; it.photo
            }
            else -> null
        } ?: return finish(DownloadStatus.FAILED, "الرسالة دي مفيهاش ملف")
        if (name.isBlank()) {
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
            name = "telegram_${System.currentTimeMillis()}.$extension"
        }
        name = name.replace('/', '_')
        fileId = file.id
        lastBytes = 0L
        lastTime = 0L
        report("بيبدأ التحميل…")
        TelegramSession.request(TdApi.DownloadFile().apply {
            this.fileId = file.id
            priority = 16
            offset = 0L
            limit = 0L
            synchronous = false
        }) { result ->
            if (result is TdApi.Error && fileId == file.id) {
                finish(DownloadStatus.FAILED, "${result.code}: ${result.message}")
            }
        }
    }

    fun cancel(id: String? = itemId, status: DownloadStatus = DownloadStatus.CANCELLED) {
        if (id == null) return
        if (id != itemId) {
            DownloadQueueStore.update(id) { it.copy(status = status) }
            return
        }
        if (saving) return
        if (fileId != 0) {
            TelegramSession.send(TdApi.CancelDownloadFile().apply {
                this.fileId = this@TelegramDownload.fileId
            })
        }
        finish(status, if (status == DownloadStatus.PAUSED) "متوقف مؤقتًا" else "اتلغى")
    }

    fun onFile(context: Context, file: TdApi.File) {
        if (fileId == 0 || file.id != fileId) return
        val done = file.local.downloadedSize
        if (file.local.isDownloadingCompleted) {
            fileId = 0
            percent = 100
            saving = true
            report("بيتحفظ…")
            save(context, File(file.local.path), file.id)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastTime < 1000) return
        val total = if (file.size > 0) file.size else file.expectedSize
        val speed = if (lastTime == 0L) 0L else (done - lastBytes) * 1000 / (now - lastTime)
        lastTime = now
        lastBytes = done
        percent = if (total > 0) (done * 100 / total).toInt() else 0
        fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
        report("$name\n${size(done)} / ${size(total)}  •  ${size(speed)}/s  •  $percent%")
    }

    private fun save(context: Context, source: File, id: Int) {
        val fileName = name
        val type = mime
        thread {
            var published = ""
            val saved = runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, type)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/RetroPlus")
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
                    resolver.openOutputStream(uri)!!.use { out ->
                        source.inputStream().use { it.copyTo(out) }
                    }
                    published = uri.toString()
                    "Download/RetroPlus/$fileName"
                } else {
                    val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    source.copyTo(File(folder, fileName), overwrite = true).absolutePath
                }
            }
            Handler(Looper.getMainLooper()).post {
                saved.onSuccess {
                    TelegramSession.send(TdApi.DeleteFile().apply { fileId = id })
                    finish(DownloadStatus.COMPLETED, "خلص ✅\n$it", published)
                }.onFailure { finish(DownloadStatus.FAILED, "فشل الحفظ: ${it.message}") }
            }
        }
    }
}

class TelegramLoginActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var next: MaterialButton
    private lateinit var logout: MaterialButton
    private lateinit var link: EditText
    private lateinit var download: MaterialButton
    private lateinit var cancel: MaterialButton
    private lateinit var bar: ProgressBar
    private lateinit var progress: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (24 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 16f }
        input = EditText(this)
        next = MaterialButton(this).apply { text = "التالي" }
        logout = MaterialButton(this).apply { text = "تسجيل الخروج" }
        link = EditText(this).apply {
            hint = "https://t.me/…"
            setText(intent.getStringExtra("link").orEmpty())
        }
        download = MaterialButton(this).apply { text = "تحميل" }
        cancel = MaterialButton(this).apply { text = "إلغاء التحميل" }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress = TextView(this).apply { textSize = 14f }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(padding, padding, padding, padding)
            addView(status)
            addView(input)
            addView(next)
            addView(link)
            addView(download)
            addView(bar)
            addView(progress)
            addView(cancel)
            addView(logout)
        })
        download.setOnClickListener {
            val value = link.text.toString().trim()
            if (value.isNotEmpty()) TelegramDownload.start(this, value)
        }
        cancel.setOnClickListener { TelegramDownload.cancel() }
        next.setOnClickListener { submit() }
        logout.setOnClickListener { TelegramSession.send(TdApi.LogOut()) }
    }

    override fun onStart() {
        super.onStart()
        if (BuildConfig.TELEGRAM_API_HASH.isBlank()) {
            status.text = "مفتاح تيليجرام مش موجود في النسخة دي."
            input.visibility = View.GONE
            next.visibility = View.GONE
            logout.visibility = View.GONE
            listOf(link, download, cancel, bar, progress).forEach { it.visibility = View.GONE }
            return
        }
        TelegramSession.listener = { error -> render(error) }
        TelegramSession.start(this)
        TelegramDownload.listener = { showDownload() }
        showDownload()
        render(null)
    }

    override fun onStop() {
        TelegramSession.listener = null
        TelegramDownload.listener = null
        super.onStop()
    }

    private fun showDownload() {
        progress.text = TelegramDownload.message
        bar.progress = TelegramDownload.percent
    }

    private fun submit() {
        val value = input.text.toString().trim()
        if (value.isEmpty()) return
        next.isEnabled = false
        when (TelegramSession.state) {
            is TdApi.AuthorizationStateWaitPhoneNumber ->
                TelegramSession.send(TdApi.SetAuthenticationPhoneNumber().apply { phoneNumber = value })
            is TdApi.AuthorizationStateWaitCode ->
                TelegramSession.send(TdApi.CheckAuthenticationCode().apply { code = value })
            is TdApi.AuthorizationStateWaitPassword ->
                TelegramSession.send(TdApi.CheckAuthenticationPassword().apply { password = value })
        }
    }

    private fun render(error: String?) {
        val text = InputType.TYPE_CLASS_TEXT
        var message = "لحظة…"
        var type: Int? = null
        var signedIn = false
        when (TelegramSession.state) {
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                message = "اكتب رقمك بكود الدولة، مثال: ‎+20…"
                type = InputType.TYPE_CLASS_PHONE
            }
            is TdApi.AuthorizationStateWaitCode -> {
                message = "اكتب الكود اللي وصلك على تيليجرام"
                type = InputType.TYPE_CLASS_NUMBER
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                message = "اكتب باسورد التحقق بخطوتين"
                type = text or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            is TdApi.AuthorizationStateReady -> {
                message = "إنت مسجل دخول ✅"
                signedIn = true
            }
        }
        status.text = if (error == null) message else "$message\n$error"
        if (error == null) input.text.clear()
        type?.let { input.inputType = it }
        input.visibility = if (type == null) View.GONE else View.VISIBLE
        next.visibility = input.visibility
        next.isEnabled = true
        logout.visibility = if (signedIn) View.VISIBLE else View.GONE
        listOf(link, download, cancel, bar, progress).forEach { it.visibility = logout.visibility }
    }
}
