package pro.cslauncher.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.account.MicrosoftAuthenticator
import pro.cslauncher.core.account.MsaRedirect

/**
 * Microsoft's own sign-in page (login.live.com) inside the launcher, the way CSL2 and the other Android Minecraft
 * launchers do it. The page is never scripted or read: the activity only waits for the OAuth redirect address
 * (`oauth20_desktop.srf?code=…`), stops there and hands the one-time code back. The password stays on Microsoft's page.
 *
 * Result: RESULT_OK with [EXTRA_CODE], or RESULT_CANCELED with an optional [EXTRA_ERROR].
 */
class MicrosoftLoginActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_ERROR = "error"
    }

    private var web: WebView? = null
    private var finished = false

    private fun complete(result: MsaRedirect) {
        if (finished) return
        finished = true
        when (result) {
            is MsaRedirect.Code -> setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_CODE, result.code))
            is MsaRedirect.Failed -> setResult(Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, result.message))
            MsaRedirect.Cancelled -> setResult(Activity.RESULT_CANCELED)
        }
        web?.stopLoading()
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every sign-in starts clean so another Microsoft account can be added; nothing from an earlier visit is reused.
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        setContent {
            CsTheme(false, false) {
                val p = LocalPalette.current
                var progress by remember { mutableIntStateOf(0) }
                var host by remember { mutableStateOf("login.live.com") }
                var loadError by remember { mutableStateOf<String?>(null) }
                BackHandler { val w = web; if (w != null && w.canGoBack()) w.goBack() else complete(MsaRedirect.Cancelled) }
                Column(Modifier.fillMaxSize().background(Color(0xFF0C0D10))) {
                    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassIconButton("close", "Cancel sign-in", { complete(MsaRedirect.Cancelled) }, size = 36.dp)
                        Spacer(Modifier.width(10.dp))
                        AppIcon("microsoft", size = 18.dp, tint = p.text)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Sign in with Microsoft", color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AppIcon("shield", size = 11.dp, tint = p.accent); Spacer(Modifier.width(4.dp))
                                Text("$host · Microsoft's page, the launcher never sees your password", color = p.textMuted, fontSize = 10.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        GlassIconButton("refresh", "Reload", { loadError = null; web?.reload() }, size = 36.dp)
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp)) {
                        if (progress in 1..99) GlassProgress(progress / 100f, Modifier.fillMaxWidth(), height = 2.dp)
                    }
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(-1, -1)
                                setBackgroundColor(android.graphics.Color.WHITE)
                                settings.javaScriptEnabled = true          // Microsoft's login page needs it
                                settings.domStorageEnabled = true
                                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                settings.setSupportMultipleWindows(false)
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                webChromeClient = object : android.webkit.WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                                }
                                webViewClient = object : WebViewClient() {
                                    private fun intercept(url: String?): Boolean {
                                        val r = url?.let { MicrosoftAuthenticator.parseRedirect(it) } ?: return false
                                        complete(r); return true
                                    }
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = intercept(request?.url?.toString())
                                    @Deprecated("Deprecated in Java")
                                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?) = intercept(url)
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        if (intercept(url)) { view?.stopLoading(); return }
                                        host = runCatching { android.net.Uri.parse(url).host }.getOrNull() ?: host
                                    }
                                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                                        if (request?.isForMainFrame == true && !finished) loadError = error?.description?.toString() ?: "The page could not be loaded"
                                    }
                                }
                                web = this
                                loadUrl(MicrosoftAuthenticator.authorizeUrl())
                            }
                        }, modifier = Modifier.fillMaxSize())
                        loadError?.let { e ->
                            Column(Modifier.fillMaxSize().background(Color(0xFF0C0D10)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                AppIcon("warning", size = 32.dp, tint = p.warning)
                                Text("Microsoft's page did not load", color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                                Text(e, color = p.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                                Spacer(Modifier.height(12.dp))
                                GlassButton("Try again", { loadError = null; web?.reload() }, style = GlassStyle.PRIMARY, icon = "refresh", height = 40.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }
        web = null
        // Leave no Microsoft session cookies behind once the code has been handed over.
        CookieManager.getInstance().removeAllCookies(null)
        super.onDestroy()
    }
}
