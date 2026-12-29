/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.fragments.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.MainActivity
import code.name.monkey.retromusic.databinding.FragmentBrowserBinding
import code.name.monkey.retromusic.databinding.ItemWebBookmarkBinding
import code.name.monkey.retromusic.extensions.showToast
import code.name.monkey.retromusic.fragments.LibraryViewModel
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import com.google.android.material.transition.MaterialFadeThrough
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class BrowserFragment : Fragment(R.layout.fragment_browser) {

    private var _binding: FragmentBrowserBinding? = null
    private val binding get() = _binding!!
    private val libraryViewModel: LibraryViewModel by activityViewModel()
    private val prefs by lazy {
        requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
    private val bookmarks = mutableListOf<Bookmark>()
    private val bookmarksAdapter = BookmarksAdapter(::openSite, ::confirmDelete)
    private var webState: Bundle? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        enterTransition = MaterialFadeThrough()
        reenterTransition = MaterialFadeThrough()
        _binding = FragmentBrowserBinding.bind(view)

        libraryViewModel.getFabMargin().observe(viewLifecycleOwner) { margin ->
            binding.webView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = margin
            }
            binding.bookmarksList.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = margin
            }
        }

        loadBookmarks()
        binding.bookmarksList.layoutManager = LinearLayoutManager(requireContext())
        binding.bookmarksList.adapter = bookmarksAdapter
        showBookmarks()
        setupWebView()
        setupControls()
        setupBackNavigation()

        val state = webState ?: savedInstanceState?.getBundle(KEY_WEB_STATE)
        if (state == null || binding.webView.restoreState(state) == null) {
            binding.webView.loadUrl(prefs.getString(KEY_LAST_URL, null) ?: URL_FACEBOOK)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }

        binding.webView.webViewClient = object : WebViewClient() {
            // Block app links such as intent:// or fb://, which the WebView cannot load
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = request.url.scheme !in listOf("http", "https")

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                onUrlChanged(url)
            }

            // Also covers in-page navigation on single page sites
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                onUrlChanged(url)
            }
        }

        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                _binding?.progress?.progress = newProgress
                _binding?.progress?.isVisible = newProgress < 100
            }
        }
    }

    private fun onUrlChanged(url: String) {
        val views = _binding ?: return
        if (!views.urlInput.hasFocus()) views.urlInput.setText(url)
        if (url.startsWith("http")) prefs.edit { putString(KEY_LAST_URL, url) }
        updateButtons()
    }

    private fun setupControls() {
        binding.btnBack.setOnClickListener { binding.webView.goBack() }
        binding.btnForward.setOnClickListener { binding.webView.goForward() }
        binding.btnRefresh.setOnClickListener { binding.webView.reload() }
        binding.btnBookmark.setOnClickListener { toggleBookmark() }
        binding.urlInput.setOnEditorActionListener { _, actionId, event ->
            val go = actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (go) navigateFromInput()
            go
        }
        binding.chipFacebook.setOnClickListener { openSite(URL_FACEBOOK) }
        binding.chipInstagram.setOnClickListener { openSite(URL_INSTAGRAM) }
        binding.chipTiktok.setOnClickListener { openSite(URL_TIKTOK) }
        binding.chipYoutube.setOnClickListener { openSite(URL_YOUTUBE) }
        binding.chipBookmarks.setOnClickListener {
            binding.bookmarksPanel.isVisible = !binding.bookmarksPanel.isVisible
        }
    }

    private fun setupBackNavigation() {
        val dispatcher = requireActivity().onBackPressedDispatcher
        dispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val playerExpanded = (activity as? MainActivity)
                    ?.getBottomSheetBehavior()?.state == BottomSheetBehavior.STATE_EXPANDED
                when {
                    !playerExpanded && binding.bookmarksPanel.isVisible ->
                        binding.bookmarksPanel.isVisible = false
                    !playerExpanded && binding.webView.canGoBack() -> binding.webView.goBack()
                    else -> {
                        isEnabled = false
                        dispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun navigateFromInput() {
        val raw = binding.urlInput.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return
        val url = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.contains('.') && !raw.contains(' ') -> "https://$raw"
            else -> "https://www.google.com/search?q=${Uri.encode(raw)}"
        }
        binding.urlInput.clearFocus()
        openSite(url)
    }

    private fun openSite(url: String) {
        binding.bookmarksPanel.isVisible = false
        binding.webView.loadUrl(url)
    }

    private fun toggleBookmark() {
        val url = binding.webView.url ?: return
        if (bookmarks.removeAll { it.url == url }) {
            showToast(R.string.web_bookmark_removed)
        } else {
            val title = binding.webView.title?.takeIf { it.isNotBlank() } ?: url
            bookmarks.add(0, Bookmark(title, url))
            showToast(R.string.web_bookmark_saved)
        }
        onBookmarksChanged()
    }

    private fun confirmDelete(bookmark: Bookmark) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.web_remove_bookmark)
            .setMessage(bookmark.title)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                bookmarks.remove(bookmark)
                onBookmarksChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun onBookmarksChanged() {
        val array = JSONArray()
        bookmarks.forEach { array.put(JSONObject().put("title", it.title).put("url", it.url)) }
        prefs.edit { putString(KEY_BOOKMARKS, array.toString()) }
        showBookmarks()
        updateButtons()
    }

    private fun loadBookmarks() {
        bookmarks.clear()
        try {
            val array = JSONArray(prefs.getString(KEY_BOOKMARKS, "[]"))
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                bookmarks.add(Bookmark(item.getString("title"), item.getString("url")))
            }
        } catch (_: JSONException) {
            bookmarks.clear()
        }
    }

    private fun showBookmarks() {
        val views = _binding ?: return
        bookmarksAdapter.submit(bookmarks)
        views.bookmarksEmpty.isVisible = bookmarks.isEmpty()
    }

    private fun updateButtons() {
        val views = _binding ?: return
        val web = views.webView
        views.btnBack.isEnabled = web.canGoBack()
        views.btnBack.alpha = if (web.canGoBack()) 1f else 0.35f
        views.btnForward.isEnabled = web.canGoForward()
        views.btnForward.alpha = if (web.canGoForward()) 1f else 0.35f
        views.btnBookmark.setImageResource(
            if (bookmarks.any { it.url == web.url }) R.drawable.ic_favorite
            else R.drawable.ic_favorite_border
        )
    }

    override fun onResume() {
        super.onResume()
        _binding?.webView?.onResume()
    }

    override fun onPause() {
        _binding?.webView?.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = _binding?.let { Bundle().apply { it.webView.saveState(this) } } ?: webState
        state?.let { outState.putBundle(KEY_WEB_STATE, it) }
    }

    override fun onDestroyView() {
        webState = Bundle().also { binding.webView.saveState(it) }
        (binding.webView.parent as ViewGroup).removeView(binding.webView)
        binding.webView.destroy()
        binding.bookmarksList.adapter = null
        _binding = null
        super.onDestroyView()
    }

    private data class Bookmark(val title: String, val url: String)

    private class BookmarksAdapter(
        private val onOpen: (String) -> Unit,
        private val onLongPress: (Bookmark) -> Unit
    ) : RecyclerView.Adapter<BookmarksAdapter.ViewHolder>() {

        private val items = mutableListOf<Bookmark>()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<Bookmark>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(
            ItemWebBookmarkBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.binding.title.text = item.title
            holder.binding.url.text = item.url
            holder.binding.root.setOnClickListener { onOpen(item.url) }
            holder.binding.root.setOnLongClickListener {
                onLongPress(item)
                true
            }
        }

        override fun getItemCount() = items.size

        class ViewHolder(val binding: ItemWebBookmarkBinding) :
            RecyclerView.ViewHolder(binding.root)
    }

    companion object {
        private const val PREFS = "retro_plus_web_browser"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val KEY_LAST_URL = "last_url"
        private const val KEY_WEB_STATE = "web_state"
        private const val URL_FACEBOOK = "https://m.facebook.com"
        private const val URL_INSTAGRAM = "https://www.instagram.com"
        private const val URL_TIKTOK = "https://www.tiktok.com"
        private const val URL_YOUTUBE = "https://m.youtube.com"
    }
}
