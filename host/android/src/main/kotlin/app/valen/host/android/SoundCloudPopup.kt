/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import android.os.Message
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.URI

/** Keep SoundCloud's opener alive for the provider's postMessage and window.close(). */
internal class SoundCloudPopup(private val host: HiddenPageHost) : WebChromeClient() {
    private var child: WebView? = null

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        if (child != null || !allowsLoginPopup(view.url, isUserGesture)) return false
        val container = view.parent as? ViewGroup ?: return false
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        val window = host.loginWindow(view.context)
        window.webViewClient = WebViewClient()
        window.webChromeClient = this
        child = window
        container.addView(window, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        transport.webView = window
        resultMsg.sendToTarget()
        return true
    }

    override fun onCloseWindow(window: WebView) {
        if (window === child) close()
    }

    fun close(): Boolean {
        val window = child ?: return false
        child = null
        (window.parent as? ViewGroup)?.removeView(window)
        window.destroy()
        return true
    }
}

internal fun allowsLoginPopup(url: String?, gesture: Boolean): Boolean {
    if (!gesture || url == null) return false
    val page = runCatching { URI(url) }.getOrNull() ?: return false
    val host = page.host ?: return false
    return page.scheme == "https" && (host == "soundcloud.com" || host.endsWith(".soundcloud.com"))
}
