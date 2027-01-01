/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 */
package code.name.monkey.retromusic.activities

import android.content.Context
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
        listener?.invoke(null)
    }

    private fun parameters(context: Context) = TdApi.SetTdlibParameters().apply {
        // noBackupFilesDir keeps the signed-in session out of cloud backups
        val directory = File(context.noBackupFilesDir, "telegram")
        databaseDirectory = directory.absolutePath
        filesDirectory = File(directory, "files").absolutePath
        databaseEncryptionKey = ByteArray(0)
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

class TelegramLoginActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var next: MaterialButton
    private lateinit var logout: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (24 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 16f }
        input = EditText(this)
        next = MaterialButton(this).apply { text = "التالي" }
        logout = MaterialButton(this).apply { text = "تسجيل الخروج" }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(padding, padding, padding, padding)
            addView(status)
            addView(input)
            addView(next)
            addView(logout)
        })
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
            return
        }
        TelegramSession.listener = { error -> render(error) }
        TelegramSession.start(this)
        render(null)
    }

    override fun onStop() {
        TelegramSession.listener = null
        super.onStop()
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
    }
}
