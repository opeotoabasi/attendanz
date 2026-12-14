package dev.attendanz.app.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.attendanz.app.R

/** What a link on the payment page is, and so what to do with it. */
enum class CheckoutStep {
    /** A web page: show it. */
    PAGE,

    /** Novac sent the student back to our server, which checks the payment as it loads. */
    RETURN,

    /** Our own "back to the app" link. */
    DONE,

    /** A bank or wallet app, or the dialler for a USSD code. */
    OTHER_APP,

    /** Never follow: unencrypted pages, files and scripts in a link. */
    BLOCKED,
}

fun checkoutStep(url: String, returnUrl: String): CheckoutStep {
    val scheme = url.substringBefore(':', "").lowercase()
    return when {
        url == returnUrl || url.startsWith("$returnUrl?") -> CheckoutStep.RETURN
        scheme == "https" -> CheckoutStep.PAGE
        scheme == "attendanz" || (scheme == "intent" && "scheme=attendanz;" in url) -> CheckoutStep.DONE
        scheme in setOf("", "http", "file", "content", "javascript", "data", "about", "blob") -> CheckoutStep.BLOCKED
        else -> CheckoutStep.OTHER_APP
    }
}

private fun openOutside(context: Context, url: String) {
    try {
        val intent = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(url))
        // Only what a web page may open: never a named component inside another app.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        // That app is not on this phone; the page offers other ways to pay.
    } catch (e: java.net.URISyntaxException) {
        // A broken link: ignore it.
    }
}

/**
 * Novac's payment page inside the app (ADR 0030). The app only shows it: there is no script
 * bridge and nothing on the page is read, so card details stay between the student and Novac.
 * The host is shown at the top so the student can see whose page they are typing into.
 */
@SuppressLint("SetJavaScriptEnabled") // the payment page cannot work without it
@Composable
fun PaymentScreen(url: String, returnUrl: String, onReturned: () -> Unit, onPaid: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var host by remember { mutableStateOf(Uri.parse(url).host.orEmpty()) }
    var loading by remember { mutableStateOf(true) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val returned by rememberUpdatedState(onReturned)
    val closed by rememberUpdatedState(onClose)
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: closed() }
    AppBackground {
        Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().topClearance().padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                GlassIconButton(R.drawable.ic_cross, "Close payment", onClose)
                Column(Modifier.weight(1f)) {
                    Text("Pay with Novac", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    Mono(host)
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { viewContext ->
                    WebView(viewContext).apply {
                        // Without this the view is sized to its content, and a page that sizes
                        // itself to the screen (the card form) collapses to a blank one.
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val to = request.url.toString()
                                return when (checkoutStep(to, returnUrl)) {
                                    CheckoutStep.PAGE, CheckoutStep.RETURN -> false
                                    CheckoutStep.DONE -> true.also { returned() }
                                    CheckoutStep.OTHER_APP -> true.also { openOutside(context, to) }
                                    CheckoutStep.BLOCKED -> true
                                }
                            }

                            override fun onPageStarted(view: WebView, pageUrl: String, favicon: android.graphics.Bitmap?) {
                                loading = true
                                Uri.parse(pageUrl).host?.let { host = it }
                            }

                            override fun onPageFinished(view: WebView, pageUrl: String) {
                                loading = false
                                // Loaded, so our server has checked with Novac: show the result.
                                if (checkoutStep(pageUrl, returnUrl) == CheckoutStep.RETURN) returned()
                            }
                        }
                        loadUrl(url)
                        web = this
                    }
                },
                onRelease = {
                    web = null
                    it.destroy()
                },
            )
            SecondaryButton(onClick = onPaid, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) { ButtonLabel("I have paid") }
        }
    }
}
