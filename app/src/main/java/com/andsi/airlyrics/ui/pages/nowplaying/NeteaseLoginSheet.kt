package com.andsi.airlyrics.ui.pages.nowplaying

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.model.NeteaseAccountStatusUi
import com.andsi.airlyrics.ui.model.UiRequestHandle

internal object NeteaseLoginConfig {
    const val MOBILE_LOGIN_URL = "https://music.163.com/m/"
    const val DESKTOP_LOGIN_URL = "https://music.163.com/#/login"
    const val POLL_INTERVAL_MS = 1_500L
    val COOKIE_DOMAINS = listOf(
        "https://music.163.com",
        "https://y.music.163.com",
        "https://interface.music.163.com"
    )
    const val MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun extractMusicU(rawCookies: String): String =
        rawCookies.split(';', '\n', '\r')
            .map { it.trim() }
            .firstNotNullOfOrNull { entry ->
                val idx = entry.indexOf('=')
                if (idx <= 0) null
                else {
                    val name = entry.substring(0, idx).trim()
                    val value = entry.substring(idx + 1).trim()
                    if (name == "MUSIC_U" && value.isNotEmpty()) value else null
                }
            }.orEmpty()

    fun mergeDomainCookies(domainCookies: List<String?>): String {
        val map = LinkedHashMap<String, String>()
        domainCookies.forEach { raw ->
            if (raw.isNullOrBlank()) return@forEach
            raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { entry ->
                val idx = entry.indexOf('=')
                if (idx > 0) {
                    val name = entry.substring(0, idx).trim()
                    val value = entry.substring(idx + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        map[name] = value
                    }
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
}

/**
 * Displays NetEase Cloud Music account state with in-app browser login, manual cookie paste,
 * and sign-out actions.
 */
internal fun showNeteaseAccountSheet(
    host: MainUiHost,
    ui: Context,
    onAccountChanged: () -> Unit = {}
) {
    val sheet = createSheet(host, ui, host.getString(R.string.ui_netease_account))
    val scheme = sheet.scheme
    val statusView = TextView(ui).apply {
        textSize = 15f
        setTextColor(scheme.onSurface)
        setPadding(host.dp(8), host.dp(4), host.dp(8), host.dp(4))
    }
    val hintView = TextView(ui).apply {
        setText(R.string.ui_netease_account_hint)
        textSize = 13f
        setLineSpacing(0f, 1.25f)
        setTextColor(scheme.onSurfaceVariant)
        setPadding(host.dp(8), 0, host.dp(8), host.dp(12))
    }
    val actionsContainer = LinearLayout(ui).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(host.dp(8), 0, host.dp(8), 0)
    }

    fun renderState() {
        val status = host.neteaseAccountStatus()
        statusView.text = if (status.loggedIn) {
            host.getString(R.string.ui_netease_account_signed_in, status.nickname)
        } else {
            host.getString(R.string.ui_netease_account_not_signed_in)
        }
        actionsContainer.removeAllViews()
        val primaryLabel = host.getString(
            if (status.loggedIn) R.string.ui_netease_relogin else R.string.ui_netease_browser_login
        )
        actionsContainer.addView(
            ui.pillButton(host, scheme, primaryLabel, filled = true).apply {
                setOnClickListener {
                    sheet.dialog.dismiss()
                    showNeteaseWebLoginSheet(host, ui) {
                        onAccountChanged()
                    }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        actionsContainer.addView(
            ui.pillButton(host, scheme, host.getString(R.string.ui_netease_paste_cookie)).apply {
                setOnClickListener {
                    showNeteaseCookiePasteSheet(host, ui) {
                        renderState()
                        onAccountChanged()
                    }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = host.dp(10)
            }
        )
        if (status.loggedIn) {
            actionsContainer.addView(
                ui.pillButton(host, scheme, host.getString(R.string.ui_netease_sign_out)).apply {
                    setOnClickListener {
                        host.logoutNeteaseAccount()
                        runCatching { CookieManager.getInstance().removeAllCookies(null) }
                        renderState()
                        onAccountChanged()
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = host.dp(10)
                }
            )
        }
    }

    sheet.content.addView(statusView)
    sheet.content.addView(hintView)
    sheet.content.addView(actionsContainer)
    sheet.content.addView(
        actionRow(
            host,
            ui.pillButton(host, scheme, host.getString(R.string.ui_close)).apply {
                setOnClickListener { sheet.dialog.dismiss() }
            }
        )
    )
    renderState()
    dismissWithActivity(host, sheet.dialog)
    sheet.dialog.show()
}

/**
 * In-app WebView login for NetEase Cloud Music modeled after Lumen-Music: polls cookies across
 * NetEase domains, ignores previously rejected credentials to prevent loops, and allows switching
 * between mobile and desktop pages or clearing storage/cookies.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun showNeteaseWebLoginSheet(
    host: MainUiHost,
    ui: Context,
    onLoggedIn: (NeteaseAccountStatusUi) -> Unit = {}
) {
    val sheet = createSheet(
        host,
        ui,
        host.getString(R.string.ui_netease_login_title),
        host.getString(R.string.ui_netease_login_hint),
        expanded = true,
        heightFraction = 0.90f
    )
    sheet.dialog.behavior.isDraggable = false
    val scheme = sheet.scheme
    var mobileMode = true
    var completed = false
    var verifying = false
    var verifyHandle: UiRequestHandle? = null
    val rejectedCredentials = HashSet<String>()
    val mainHandler = Handler(Looper.getMainLooper())

    val statusBanner = TextView(ui).apply {
        setText(R.string.ui_netease_status_waiting)
        textSize = 12f
        setTextColor(scheme.onSurfaceVariant)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(host.dp(12), host.dp(6), host.dp(12), host.dp(6))
        background = roundedRect(scheme.surfaceContainerHighest, host.dp(10).toFloat())
    }
    val progressBar = ProgressBar(ui, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        visibility = View.GONE
    }
    val webView = WebView(ui).apply {
        setBackgroundColor(Color.WHITE)
    }

    fun applyWebSettings(isMobile: Boolean) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = !isMobile
            loadWithOverviewMode = !isMobile
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = if (isMobile) NeteaseLoginConfig.MOBILE_USER_AGENT else NeteaseLoginConfig.DESKTOP_USER_AGENT
        }
    }

    fun readCombinedCookies(): String = runCatching {
        val manager = CookieManager.getInstance()
        manager.flush()
        NeteaseLoginConfig.mergeDomainCookies(
            NeteaseLoginConfig.COOKIE_DOMAINS.map { manager.getCookie(it) }
        )
    }.getOrDefault("")

    fun scanCookies(manual: Boolean) {
        if (completed || verifying) return
        val mergedCookies = readCombinedCookies()
        val musicU = NeteaseLoginConfig.extractMusicU(mergedCookies)
        if (musicU.isBlank()) {
            if (manual) statusBanner.setText(R.string.ui_netease_status_no_cookie)
            return
        }
        if (!manual && musicU in rejectedCredentials) {
            return
        }
        verifying = true
        statusBanner.setText(R.string.ui_netease_status_verifying)
        verifyHandle?.cancel()
        verifyHandle = host.completeNeteaseLogin(mergedCookies) { result ->
            verifying = false
            verifyHandle = null
            if (completed) return@completeNeteaseLogin
            result.onSuccess { status ->
                completed = true
                mainHandler.removeCallbacksAndMessages(null)
                sheet.dialog.dismiss()
                onLoggedIn(status)
            }.onFailure { error ->
                rejectedCredentials.add(musicU)
                if (manual) {
                    val msg = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    statusBanner.text = host.getString(R.string.ui_netease_login_failed, msg)
                } else {
                    statusBanner.setText(R.string.ui_netease_status_stale)
                }
            }
        }
    }

    val pollRunnable = object : Runnable {
        override fun run() {
            if (completed || !sheet.dialog.isShowing) return
            scanCookies(manual = false)
            mainHandler.postDelayed(this, NeteaseLoginConfig.POLL_INTERVAL_MS)
        }
    }

    val modeButton = ui.pillButton(host, scheme, host.getString(R.string.ui_netease_mode_desktop))
    modeButton.setOnClickListener {
        mobileMode = !mobileMode
        modeButton.text = host.getString(
            if (mobileMode) R.string.ui_netease_mode_desktop else R.string.ui_netease_mode_mobile
        )
        applyWebSettings(mobileMode)
        webView.loadUrl(if (mobileMode) NeteaseLoginConfig.MOBILE_LOGIN_URL else NeteaseLoginConfig.DESKTOP_LOGIN_URL)
    }
    val clearButton = ui.pillButton(host, scheme, host.getString(R.string.ui_netease_clear_session)).apply {
        setOnClickListener {
            rejectedCredentials.clear()
            verifyHandle?.cancel()
            verifying = false
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                webView.evaluateJavascript("try{localStorage.clear();sessionStorage.clear();}catch(e){}", null)
            }
            statusBanner.setText(R.string.ui_netease_status_cleared)
            webView.loadUrl(if (mobileMode) NeteaseLoginConfig.MOBILE_LOGIN_URL else NeteaseLoginConfig.DESKTOP_LOGIN_URL)
        }
    }
    val captureButton = ui.pillButton(host, scheme, host.getString(R.string.ui_netease_capture_cookie), filled = true).apply {
        setOnClickListener { scanCookies(manual = true) }
    }

    val controlsBar = LinearLayout(ui).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(host.dp(16), 0, host.dp(16), host.dp(8))
        addView(modeButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(clearButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = host.dp(8)
        })
        addView(View(ui), LinearLayout.LayoutParams(0, 0, 1f))
        addView(captureButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // Replace NestedScrollView body inside the expanded sheet so WebView scrolls vertically without conflict.
    sheet.root.removeView(sheet.scroll)
    sheet.root.addView(
        statusBanner,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = host.dp(16)
            marginEnd = host.dp(16)
            bottomMargin = host.dp(6)
        }
    )
    sheet.root.addView(controlsBar)
    sheet.root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(3)))
    sheet.root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)
    applyWebSettings(mobileMode)

    webView.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            progressBar.progress = newProgress
            progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }
    }
    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val schemeStr = request?.url?.scheme?.lowercase().orEmpty()
            return schemeStr != "http" && schemeStr != "https"
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            scanCookies(manual = false)
        }
    }
    webView.loadUrl(NeteaseLoginConfig.MOBILE_LOGIN_URL)

    dismissWithActivity(host, sheet.dialog) {
        completed = true
        mainHandler.removeCallbacksAndMessages(null)
        verifyHandle?.cancel()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.destroy()
    }
    sheet.dialog.show()
    mainHandler.postDelayed(pollRunnable, NeteaseLoginConfig.POLL_INTERVAL_MS)
}

internal fun showNeteaseCookiePasteSheet(
    host: MainUiHost,
    ui: Context,
    onLoggedIn: (NeteaseAccountStatusUi) -> Unit = {}
) {
    val sheet = createSheet(host, ui, host.getString(R.string.ui_netease_paste_cookie))
    val scheme = sheet.scheme
    val (inputLayout, inputEdit) = schemeTextField(
        host,
        ui,
        scheme,
        label = host.getString(R.string.ui_netease_cookie_input_hint),
        value = ""
    ) { edit ->
        edit.maxLines = 4
    }
    val errorText = TextView(ui).apply {
        textSize = 13f
        setTextColor(scheme.error)
        setPadding(host.dp(8), host.dp(8), host.dp(8), 0)
        visibility = View.GONE
    }
    var pending: UiRequestHandle? = null
    val saveButton = ui.pillButton(host, scheme, host.getString(R.string.ui_save), filled = true)
    saveButton.setOnClickListener {
        val raw = inputEdit.text?.toString().orEmpty().trim()
        if (raw.isEmpty()) {
            errorText.setText(R.string.ui_netease_status_no_cookie)
            errorText.visibility = View.VISIBLE
            return@setOnClickListener
        }
        saveButton.isEnabled = false
        errorText.visibility = View.GONE
        pending?.cancel()
        pending = host.completeNeteaseLogin(raw) { result ->
            saveButton.isEnabled = true
            pending = null
            result.onSuccess { status ->
                sheet.dialog.dismiss()
                onLoggedIn(status)
            }.onFailure { error ->
                val msg = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                errorText.text = host.getString(R.string.ui_netease_login_failed, msg)
                errorText.visibility = View.VISIBLE
            }
        }
    }
    sheet.content.addView(inputLayout)
    sheet.content.addView(errorText)
    sheet.content.addView(
        actionRow(
            host,
            ui.pillButton(host, scheme, host.getString(R.string.ui_cancel)).apply {
                setOnClickListener { sheet.dialog.dismiss() }
            },
            saveButton
        )
    )
    dismissWithActivity(host, sheet.dialog) { pending?.cancel() }
    sheet.dialog.show()
}
