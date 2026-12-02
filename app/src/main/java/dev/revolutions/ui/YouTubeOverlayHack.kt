package dev.revolutions.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.content.edit
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * BREAKS YOUTUBE'S API TERMS (accepted for sideloaded personal use; see docs/SPEC.md).
 *
 * YouTube's mobile embed ignores `controls=0` and shows its control layer (title, share,
 * a large pause button, the YouTube logo) for ~4.3 s after every seek, so a short loop is
 * covered most of the time. This hides that one layer inside YouTube's frame. Nothing else
 * in the player is touched: video, captions, errors and consent prompts stay visible.
 *
 * Everything for the hack is in this file. To remove it, delete this file, its call in
 * PlayerScreen and the toggle. It targets YouTube's internal class names, so expect it to
 * stop working (the overlay just comes back) when YouTube redesigns its mobile player.
 */
object YouTubeOverlayHack {
    private const val CSS =
        ".player-controls-content, .player-controls-background " +
            "{ opacity: 0 !important; pointer-events: none !important; }"

    private const val SCRIPT = """
        (function () {
          var s = document.createElement('style');
          s.id = 'revolutions-hide-overlay';
          s.textContent = '$CSS';
          document.documentElement.appendChild(s);
        })();
    """

    private const val PREFS = "player"
    private const val KEY = "hide_youtube_overlay"

    fun isEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, enabled) }

    /**
     * Installs the style into YouTube's frame. Must run before the player loads its page.
     * Returns false if this WebView can't inject scripts (the overlay then shows as normal).
     */
    fun install(playerView: View): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return false
        val webView = findWebView(playerView) ?: return false
        WebViewCompat.addDocumentStartJavaScript(webView, SCRIPT, setOf("https://www.youtube.com"))
        return true
    }

    private fun findWebView(v: View): WebView? = when (v) {
        is WebView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findWebView(v.getChildAt(it)) }
        else -> null
    }
}
