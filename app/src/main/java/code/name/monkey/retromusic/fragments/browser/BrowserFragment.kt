/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.fragments.browser

import code.name.monkey.retromusic.util.PreferenceUtil
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.extensions.miniPlayerPadding
import code.name.monkey.retromusic.MINI_PLAYER_DISMISSED
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.Gravity
import android.content.SharedPreferences
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadActivity
import code.name.monkey.retromusic.activities.MainActivity
import code.name.monkey.retromusic.databinding.FragmentBrowserBinding
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import code.name.monkey.retromusic.extensions.fadeToggle
import code.name.monkey.retromusic.extensions.loadGlassBackground
import code.name.monkey.retromusic.extensions.popIn
import code.name.monkey.retromusic.extensions.setDrifting
import code.name.monkey.retromusic.extensions.showToast
import code.name.monkey.retromusic.fragments.LibraryViewModel
import com.bumptech.glide.Glide
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class BrowserFragment : Fragment(R.layout.fragment_browser) {

    private var _binding: FragmentBrowserBinding? = null
    private val binding get() = _binding!!
    private val libraryViewModel: LibraryViewModel by activityViewModel()
    private var webState: Bundle? = null
    private var openSiteUrl: String? = null
    private var openSiteUrlHidden: String? = null
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val dismissListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == MINI_PLAYER_DISMISSED) updatePlayerButton()
        }

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            fileCallback?.onReceiveValue(
                if (result.resultCode == Activity.RESULT_OK) {
                    WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
                } else {
                    null
                }
            )
            fileCallback = null
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentBrowserBinding.bind(view)

        libraryViewModel.getFabMargin().observe(viewLifecycleOwner) { margin ->
            binding.browser.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                // No extra gap: the page gets the whole height above the player
                bottomMargin = miniPlayerPadding(margin)
            }
        }
        loadGlassBackground(binding.glassBackground)
        binding.glassBackground.setDrifting(true)
        setupWebView()
        setupControls()
        popInTiles()
        setupBackNavigation()

        val state = webState ?: savedInstanceState?.getBundle(KEY_WEB_STATE)
        openSiteUrl = openSiteUrl ?: savedInstanceState?.getString(KEY_SITE)
        if (state != null && binding.webView.restoreState(state) != null) {
            showBrowser(openSiteUrl != null)
        }
    }

    private fun setupControls() {
        mapOf(
            binding.tileFacebook to "https://m.facebook.com",
            binding.tileInstagram to "https://www.instagram.com",
            binding.tileTiktok to "https://www.tiktok.com",
            binding.tileYoutube to "https://m.youtube.com"
        ).forEach { (tile, url) ->
            // Each tile shows the icon that the site itself publishes
            Glide.with(this)
                .load("https://www.google.com/s2/favicons?sz=256&domain=${Uri.parse(url).host}")
                .placeholder(R.drawable.ic_web_globe)
                .into(tile.getChildAt(0) as ImageView)
            tile.setOnClickListener { openSite(url) }
        }
        binding.btnHome.setOnClickListener {
            binding.webView.onPause()
            showBrowser(false)
            popInTiles()
            openSiteUrlHidden = openSiteUrl
            openSiteUrl = null
        }
        binding.searchButton.setOnClickListener { askSearch() }
        binding.btnRefresh.setOnClickListener { binding.webView.reload() }
        binding.btnReader.setOnClickListener { ReaderMode.open(binding.webView) }
        setupRail()
        binding.btnDownload.setOnClickListener { binding.webView.url?.let(::downloadVideo) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupRail() {
        val prefs = requireContext().getSharedPreferences(RAIL_PREFS, Context.MODE_PRIVATE)
        dockRail(prefs.getBoolean(KEY_RAIL_RIGHT, false))
        binding.railActions.isVisible = !prefs.getBoolean(KEY_RAIL_FOLDED, false)
        binding.btnPlayer.setOnClickListener { (activity as? MainActivity)?.restoreMiniPlayer() }
        binding.railHandle.setOnClickListener {
            val fold = binding.railActions.isVisible
            binding.railActions.isVisible = !fold
            prefs.edit().putBoolean(KEY_RAIL_FOLDED, fold).apply()
        }
        val slop = ViewConfiguration.get(requireContext()).scaledTouchSlop
        var downX = 0f
        var dragging = false
        binding.railHandle.setOnTouchListener { handle, event ->
            val rail = binding.viewerCapsule
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    if (dragging || kotlin.math.abs(dx) > slop) {
                        dragging = true
                        rail.translationX = dx
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) {
                    val center = rail.x + rail.width / 2f
                    val right = center > binding.browser.width / 2f
                    val from = rail.x
                    rail.translationX = 0f
                    dockRail(right)
                    prefs.edit().putBoolean(KEY_RAIL_RIGHT, right).apply()
                    rail.post {
                        rail.translationX = from - rail.left
                        rail.animate().translationX(0f).setDuration(220L).start()
                    }
                } else {
                    handle.performClick()
                }
                MotionEvent.ACTION_CANCEL -> rail.translationX = 0f
            }
            true
        }
        PreferenceUtil.registerOnSharedPreferenceChangedListener(dismissListener)
        updatePlayerButton()
    }

    /** Uses absolute sides so that the choice survives a change between Arabic and English. */
    private fun dockRail(right: Boolean) {
        binding.viewerCapsule.updateLayoutParams<FrameLayout.LayoutParams> {
            gravity = Gravity.BOTTOM or if (right) Gravity.RIGHT else Gravity.LEFT
        }
    }

    private fun updatePlayerButton() {
        _binding?.btnPlayer?.isVisible = PreferenceUtil.miniPlayerDismissed &&
            MusicPlayerRemote.playingQueue.isNotEmpty()
        // While a page is open the rail replaces the floating chip
        (activity as? MainActivity)?.restoreChipSuppressed = _binding?.browser?.isVisible == true
    }

    private fun askSearch() {
        val input = android.widget.EditText(requireContext()).apply {
            hint = getString(R.string.web_search_hint)
            setSingleLine()
        }
        val engines = arrayOf("Google", "DuckDuckGo", "Bing")
        val bases = listOf(
            "https://www.google.com/search?q=",
            "https://duckduckgo.com/?q=",
            "https://www.bing.com/search?q="
        )
        var chosen = 0
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle(engines[chosen])
            .setView(input)
        fun go(engine: Int) {
            val text = input.text.toString().trim()
            if (text.isEmpty()) return
            chosen = engine
            val isAddress = !text.contains(' ') && text.contains('.')
            openSite(
                when {
                    text.startsWith("http") -> text
                    isAddress -> "https://$text"
                    else -> bases[chosen] + Uri.encode(text)
                }
            )
        }
        dialog.setPositiveButton(engines[0]) { _, _ -> go(0) }
            .setNeutralButton(engines[1]) { _, _ -> go(1) }
            .setNegativeButton(engines[2]) { _, _ -> go(2) }
            .setTitle(R.string.web_search_title)
            .show()
    }

    private fun openSite(url: String) {
        // Going back to the same site keeps the page where it was left
        if (url != openSiteUrlHidden || binding.webView.url == null) {
            binding.webView.loadUrl(url)
        }
        openSiteUrl = url
        binding.webView.onResume()
        showBrowser(true)
    }

    private fun popInTiles() {
        listOf(
            binding.tileFacebook,
            binding.tileInstagram,
            binding.tileTiktok,
            binding.tileYoutube
        ).forEachIndexed { index, tile -> tile.popIn(index * 70L) }
    }

    private fun showBrowser(show: Boolean) {
        binding.browser.fadeToggle(show, 220L)
        binding.launcher.fadeToggle(!show, 180L)
        (activity as? MainActivity)?.setBottomNavVisibility(!show)
        (activity as? MainActivity)?.restoreChipSuppressed = show
        binding.btnPlayer.isVisible = PreferenceUtil.miniPlayerDismissed &&
            MusicPlayerRemote.playingQueue.isNotEmpty()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val web = binding.webView
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
        }
        web.webViewClient = object : WebViewClient() {
            // Block app links such as intent:// or fb://, which the WebView cannot load
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = request.url.scheme !in listOf("http", "https")
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                _binding?.progress?.progress = newProgress
                _binding?.progress?.isVisible = newProgress < 100
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    filePicker.launch(fileChooserParams.createIntent())
                    true
                } catch (_: android.content.ActivityNotFoundException) {
                    fileCallback = null
                    false
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                exitFullscreen()
                view.setBackgroundColor(Color.BLACK)
                (requireActivity().window.decorView as FrameLayout).addView(view)
                fullscreenView = view
                fullscreenCallback = callback
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            downloadFile(url, userAgent, contentDisposition, mimeType)
        }
        web.setOnLongClickListener { onLongPress() }
    }

    private fun exitFullscreen() {
        val view = fullscreenView ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
    }

    private fun onLongPress(): Boolean {
        val hit = binding.webView.hitTestResult
        val target = hit.extra ?: return false
        return when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                showDownloadMenu(image = null, link = target)
                true
            }
            WebView.HitTestResult.IMAGE_TYPE -> {
                showDownloadMenu(image = target, link = null)
                true
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                // The hit result only has the image address, so ask for the link too
                val handler = Handler(Looper.getMainLooper()) { message ->
                    showDownloadMenu(image = target, link = message.data.getString("url"))
                    true
                }
                binding.webView.requestFocusNodeHref(handler.obtainMessage())
                true
            }
            else -> false
        }
    }

    private fun showDownloadMenu(image: String?, link: String?) {
        if (_binding == null) return
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (link != null) {
            actions += getString(R.string.web_download_link) to { downloadVideo(link) }
        }
        if (image != null) {
            actions += getString(R.string.web_download_image) to {
                downloadFile(image, binding.webView.settings.userAgentString, null, null)
            }
        }
        if (actions.isEmpty()) return
        MaterialAlertDialogBuilder(requireContext())
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second()
            }
            .show()
    }

    /** Videos go to the yt-dlp screen, where the user picks video or audio and quality. */
    private fun downloadVideo(url: String) {
        startActivity(
            Intent(requireContext(), DownloadActivity::class.java)
                .putExtra(DownloadActivity.EXTRA_SHARED_URL, url)
        )
    }

    private fun downloadFile(
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?
    ) {
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url))
                .addRequestHeader("User-Agent", userAgent)
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "Retro Plus/$name"
                )
            CookieManager.getInstance().getCookie(url)?.let {
                request.addRequestHeader("Cookie", it)
            }
            val manager =
                requireContext().getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            showToast(R.string.web_download_started)
        } catch (_: IllegalArgumentException) {
            // blob: and data: addresses cannot be handed to DownloadManager
            showToast(R.string.web_download_failed)
        } catch (_: SecurityException) {
            showToast(R.string.web_download_failed)
        }
    }

    private fun setupBackNavigation() {
        val dispatcher = requireActivity().onBackPressedDispatcher
        dispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val playerExpanded = (activity as? MainActivity)
                    ?.getBottomSheetBehavior()?.state == BottomSheetBehavior.STATE_EXPANDED
                when {
                    fullscreenView != null -> exitFullscreen()
                    !playerExpanded && binding.browser.isVisible -> {
                        if (binding.webView.canGoBack()) {
                            binding.webView.goBack()
                        } else {
                            binding.btnHome.performClick()
                        }
                    }
                    else -> {
                        isEnabled = false
                        dispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (_binding?.browser?.isVisible == true) binding.webView.onResume()
    }

    override fun onPause() {
        _binding?.webView?.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = _binding?.let { Bundle().apply { it.webView.saveState(this) } } ?: webState
        state?.let { outState.putBundle(KEY_WEB_STATE, it) }
        outState.putString(KEY_SITE, openSiteUrl)
    }

    override fun onDestroyView() {
        PreferenceUtil.unregisterOnSharedPreferenceChangedListener(dismissListener)
        (activity as? MainActivity)?.restoreChipSuppressed = false
        exitFullscreen()
        webState = Bundle().also { binding.webView.saveState(it) }
        (binding.webView.parent as ViewGroup).removeView(binding.webView)
        binding.webView.destroy()
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val KEY_WEB_STATE = "web_state"
        private const val RAIL_PREFS = "retro_plus_web_rail"
        private const val KEY_RAIL_RIGHT = "right"
        private const val KEY_RAIL_FOLDED = "folded"
        private const val KEY_SITE = "web_site"
    }
}
