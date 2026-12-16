package com.hhst.youtubelite.account

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.hhst.youtubelite.R
import com.hhst.youtubelite.core.Constants
import com.hhst.youtubelite.core.WebViewTimerHandle
import com.hhst.youtubelite.core.WebViewTimerOccupancy
import com.hhst.youtubelite.core.WebViewTimerOwner
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.data.media.MediaClient
import com.hhst.youtubelite.data.media.MediaSession
import com.liskovsoft.youtubeapi.videoinfo.V2.WebSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.json.JSONTokener
import org.koin.android.ext.android.inject

/**
 * Main account sign-in (MinTube 1.0.17+). MediaServiceCore v1.0.1 dropped the TV device-code flow,
 * so the user signs in to Google in a WebView with its own cookie profile; the resulting YouTube
 * cookies become the app's [WebSession] (validated by `AccountSession.install`, stored encrypted).
 */
class SignInActivity : ComponentActivity() {

    /** The page the user is on; exposed for instrumentation. */
    var currentUrl: String? = null
        private set

    private var web: WebView? = null
    private val timers: WebViewTimerOccupancy by inject()
    private val okHttp: OkHttpClient by inject()
    private var timerHandle: WebViewTimerHandle? = null
    private lateinit var status: TextView
    private lateinit var verify: Button
    private var checking = false
    private var autoChecked = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.hhst.youtubelite.ui.PhoneOrientation.lockOnPhone(this)
        val fixtures = ContentRepositories.fixtures(intent)
        val colors = ChatWebSignInActivity.ChromeColors.of(this)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.background)
        }
        val close = Button(this, null, 0).apply {
            text = getString(R.string.sign_in_web_close)
            isAllCaps = false
            setTextColor(colors.accentText); textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            background = pill(colors.surface, dp(20), dp(8))
            minHeight = dp(56); minimumHeight = dp(56); minWidth = dp(48); minimumWidth = dp(48)
            setPadding(dp(20), 0, dp(20), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(8); marginEnd = dp(8) }
            setOnClickListener { finish() }
        }
        status = TextView(this).apply {
            setTextColor(colors.ink); textSize = 14f
            setLineSpacing(0f, 1.2f)
            setBackgroundColor(colors.panel)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            setText(R.string.sign_in_web_explanation)
        }
        verify = Button(this, null, 0).apply {
            text = getString(R.string.chat_auth_continue)
            isAllCaps = false
            setTextColor(android.content.res.ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(colors.secondary, colors.onAccent)))
            textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            background = pill(colors.accent, dp(24), dp(8), colors.surface)
            minHeight = dp(64); minimumHeight = dp(64)
            setPadding(dp(24), 0, dp(24), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(16); marginEnd = dp(16) }
            setOnClickListener { verifySession() }
        }
        root.addView(close); root.addView(status)
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        if (fixtures) { currentUrl = SIGN_IN; return }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            status.setText(R.string.chat_auth_webview_update)
            return
        }
        val browser = WebView(this)
        WebViewCompat.setProfile(browser, PROFILE)
        browser.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = Constants.userAgent().replace("; wv", "").replace("Version/4.0 ", "")
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !allowed(request.url.toString())
            @Suppress("OverridingDeprecatedMember")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = !allowed(url)
            override fun onPageFinished(view: WebView, url: String?) {
                currentUrl = url
                // Back on YouTube with a signed-in cookie jar: finish without an extra tap, once.
                if (!autoChecked && onYouTube(url) && signedInCookies(view)) {
                    autoChecked = true
                    verifySession()
                }
            }
        }
        web = browser
        timers.attach(browser)
        timerHandle = timers.acquire(WebViewTimerOwner.BROWSER)
        root.addView(browser, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(verify)
        if (savedInstanceState?.getBundle(WEB_STATE)?.let(browser::restoreState) == null) {
            // A fresh attempt starts from an empty jar, so a previous account cannot leak in.
            WebViewCompat.getProfile(browser).cookieManager.removeAllCookies { browser.loadUrl(SIGN_IN) }
        }
    }

    private fun signedInCookies(view: WebView): Boolean = runCatching {
        WebSession(WebViewCompat.getProfile(view).cookieManager.getCookie(YOUTUBE).orEmpty(), 0).signedIn
    }.getOrDefault(false)

    private fun verifySession() {
        val browser = web ?: return
        if (checking) return
        if (!onYouTube(browser.url)) {
            status.setText(R.string.chat_auth_finish_signin)
            return
        }
        checking = true
        verify.isEnabled = false
        status.setText(R.string.sign_in_web_checking)
        browser.evaluateJavascript("JSON.stringify({index:(window.ytcfg&&ytcfg.get('SESSION_INDEX'))||0})") { encoded ->
            lifecycleScope.launch {
                try {
                    val config = runCatching { JSONObject(JSONTokener(encoded).nextValue() as? String ?: "{}") }
                        .getOrDefault(JSONObject())
                    val manager = WebViewCompat.getProfile(browser).cookieManager
                    manager.flush()
                    val session = WebSession(manager.getCookie(YOUTUBE).orEmpty(), config.optInt("index", 0))
                    check(session.signedIn) { "not_signed_in" }
                    MediaClient(okHttp).read { _, http -> MediaSession.completeWebSignIn(session, http) }
                    setResult(RESULT_OK)
                    finish()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    status.setText(R.string.sign_in_web_failed)
                } finally {
                    checking = false
                    verify.isEnabled = true
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        web?.let { view -> outState.putBundle(WEB_STATE, Bundle().also { view.saveState(it) }) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        timerHandle?.release()
        web?.let { view -> view.stopLoading(); (view.parent as? ViewGroup)?.removeView(view); view.destroy() }
        web = null
        super.onDestroy()
    }

    private fun pill(color: Int, radius: Int, inset: Int, disabled: Int = color): android.graphics.drawable.Drawable {
        fun shape(fill: Int) = android.graphics.drawable.InsetDrawable(
            android.graphics.drawable.GradientDrawable().apply { cornerRadius = radius.toFloat(); setColor(fill) }, 0, inset, 0, inset)
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(disabled))
            addState(intArrayOf(), shape(color))
        }
    }

    companion object {
        private const val PROFILE = "account-sign-in"
        private const val WEB_STATE = "sign_in_web_state"
        private const val YOUTUBE = "https://www.youtube.com"
        internal const val SIGN_IN = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"
        private fun onYouTube(url: String?): Boolean =
            android.net.Uri.parse(url.orEmpty()).host in setOf("www.youtube.com", "m.youtube.com")
        private fun allowed(url: String): Boolean {
            val uri = android.net.Uri.parse(url)
            return uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) &&
                uri.host in setOf("accounts.google.com", "accounts.youtube.com", "www.youtube.com", "m.youtube.com",
                    "consent.youtube.com", "consent.google.com", "myaccount.google.com", "gds.google.com")
        }
    }
}
