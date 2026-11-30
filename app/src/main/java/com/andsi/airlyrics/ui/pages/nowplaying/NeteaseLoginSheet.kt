package com.andsi.airlyrics.ui.pages.nowplaying

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.theme.TonalScheme
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.model.NeteaseAccountStatusUi
import com.andsi.airlyrics.ui.model.UiRequestHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val MOBILE_LOGIN_URL = "https://music.163.com/m/login"
private const val DESKTOP_LOGIN_URL = "https://music.163.com/#/login"
private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

/**
 * In-app WebView browser sheet for signing into NetEase Cloud Music and capturing the `MUSIC_U`
 * login cookie (plus exchanging an OpenAPI accessToken when supported by the server).
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
internal fun showNeteaseLoginSheet(
    host: MainUiHost,
    ui: Context,
    onSessionChanged: () -> Unit = {}
) {
    val sheet = createSheet(
        host = host,
        ui = ui,
        title = host.getString(R.string.ui_netease_account),
        expanded = true
    )
    val scheme = sheet.scheme
    var destroyed = false
    var verifying = false
    var autoCaptured = false
    var loginHandle: UiRequestHandle? = null
    val initialStatus = host.neteaseAccountStatus()
    val initialMusicU = readNeteaseCookies().let(::extractMusicU)

    val statusText = TextView(ui).apply {
        textSize = 13f
        setTextColor(scheme.onSurfaceVariant)
        setPadding(host.dp(8), host.dp(2), host.dp(8), host.dp(8))
    }

    lateinit var logoutButton: TextView
    lateinit var captureButton: TextView

    fun renderAccountStatus(status: NeteaseAccountStatusUi, overrideMessage: String? = null) {
        statusText.text = overrideMessage ?: when {
            status.loggedIn && status.hasOpenApiToken -> host.getString(R.string.ui_netease_logged_in_openapi)
            status.loggedIn -> host.getString(R.string.ui_netease_logged_in)
            else -> host.getString(R.string.ui_netease_not_logged_in)
        }
        logoutButton.visibility = if (status.loggedIn) View.VISIBLE else View.GONE
    }

    fun submitCookies(cookies: String) {
        if (destroyed || verifying) return
        verifying = true
        captureButton.isEnabled = false
        statusText.text = host.getString(R.string.ui_netease_verifying)
        loginHandle?.cancel()
        loginHandle = host.completeNeteaseLogin(cookies) { result ->
            loginHandle = null
            verifying = false
            captureButton.isEnabled = true
            if (destroyed) return@completeNeteaseLogin
            result.onSuccess { updated ->
                renderAccountStatus(updated)
                onSessionChanged()
                sheet.dialog.dismiss()
            }.onFailure { error ->
                autoCaptured = false
                val msg = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                statusText.text = host.getString(R.string.ui_netease_login_failed, msg)
            }
        }
    }

    fun tryAutoCapture() {
        if (destroyed || verifying || autoCaptured) return
        val cookies = readNeteaseCookies()
        val musicU = extractMusicU(cookies) ?: return
        if (initialStatus.loggedIn && musicU == initialMusicU) return
        autoCaptured = true
        submitCookies(cookies)
    }

    val webHeight = (host.resources.displayMetrics.heightPixels * 0.54f).toInt()
        .coerceIn(host.dp(280), host.dp(520))
    val webView = WebView(ui).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, webHeight).apply {
            topMargin = host.dp(6)
        }
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            userAgentString = MOBILE_UA
            useWideViewPort = false
            loadWithOverviewMode = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        setOnTouchListener { view, event ->
            view.parent?.requestDisallowInterceptTouchEvent(
                event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            )
            false
        }
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (!destroyed) tryAutoCapture()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (!destroyed && request.isForMainFrame) {
                    statusText.text = host.getString(R.string.ui_netease_login_failed, error.description)
                }
            }
        }
        loadUrl(MOBILE_LOGIN_URL)
    }

    val modeRow = LinearLayout(ui).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(host.dp(8), 0, host.dp(8), host.dp(4))
        addView(modePill(host, ui, scheme, host.getString(R.string.ui_netease_switch_mobile)) {
            webView.settings.apply {
                userAgentString = MOBILE_UA
                useWideViewPort = false
                loadWithOverviewMode = false
            }
            webView.loadUrl(MOBILE_LOGIN_URL)
        })
        addView(modePill(host, ui, scheme, host.getString(R.string.ui_netease_switch_desktop)) {
            webView.settings.apply {
                userAgentString = DESKTOP_UA
                useWideViewPort = true
                loadWithOverviewMode = true
            }
            webView.loadUrl(DESKTOP_LOGIN_URL)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = host.dp(8)
        })
    }

    captureButton = ui.pillButton(host, scheme, host.getString(R.string.ui_netease_login_capture), filled = true).apply {
        setOnClickListener {
            val cookies = readNeteaseCookies()
            if (extractMusicU(cookies) == null) {
                statusText.text = host.getString(R.string.ui_netease_login_not_found)
            } else {
                submitCookies(cookies)
            }
        }
    }
    logoutButton = ui.pillButton(host, scheme, host.getString(R.string.ui_netease_logout)).apply {
        setOnClickListener {
            host.logoutNeteaseAccount()
            autoCaptured = false
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            renderAccountStatus(host.neteaseAccountStatus())
            onSessionChanged()
            webView.loadUrl(MOBILE_LOGIN_URL)
        }
    }

    val hintView = TextView(ui).apply {
        setText(R.string.ui_netease_login_hint)
        textSize = 12f
        setTextColor(scheme.outline)
        setPadding(host.dp(8), host.dp(8), host.dp(8), host.dp(2))
    }

    renderAccountStatus(initialStatus)
    sheet.content.addView(statusText)
    sheet.content.addView(modeRow)
    sheet.content.addView(webView)
    sheet.content.addView(hintView)
    sheet.content.addView(actionRow(host, logoutButton, captureButton))

    val pollJob: Job = host.activity.lifecycleScope.launch {
        while (isActive && !destroyed) {
            delay(1_200L)
            tryAutoCapture()
        }
    }

    dismissWithActivity(host, sheet.dialog) {
        destroyed = true
        pollJob.cancel()
        loginHandle?.cancel()
        loginHandle = null
        webView.stopLoading()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.destroy()
    }
    sheet.dialog.show()
}

private fun modePill(
    host: MainUiHost,
    ui: Context,
    scheme: TonalScheme,
    label: String,
    onClick: () -> Unit
): TextView = TextView(ui).apply {
    text = label
    textSize = 12f
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    setTextColor(scheme.onSecondaryContainer)
    background = rippleOf(scheme.onSecondaryContainer, roundedRect(scheme.secondaryContainer, host.dp(14).toFloat()))
    setPadding(host.dp(12), host.dp(6), host.dp(12), host.dp(6))
    setOnClickListener { onClick() }
}

private fun readNeteaseCookies(): String {
    val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return ""
    val merged = linkedMapOf<String, String>()
    for (url in listOf("https://music.163.com", "https://interface.music.163.com")) {
        val raw = runCatching { manager.getCookie(url) }.getOrNull() ?: continue
        raw.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) merged[name] = value
            }
        }
    }
    return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

private fun extractMusicU(cookieHeader: String): String? {
    if (cookieHeader.isBlank()) return null
    return cookieHeader.split(';')
        .asSequence()
        .map { it.trim() }
        .mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else part.substring(0, idx).trim() to part.substring(idx + 1).trim()
        }
        .firstOrNull { (name, value) -> name == "MUSIC_U" && value.isNotBlank() }
        ?.second
}
