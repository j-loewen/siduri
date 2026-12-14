package io.github.jloewen.siduri

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import org.json.JSONException
import org.json.JSONObject

/**
 * Shows the web app of the user's Siduri server, and does for it what a WebView can't: keep the
 * screen on, ring on brew day, and save and choose files. The messages are described in
 * packages/shared/src/shell.ts.
 */
class MainActivity : ComponentActivity() {
    private val background = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var server: String
    private var frame: FrameLayout? = null
    private var webView: WebView? = null

    /** Where to report whether alarms are allowed, once the page has asked. */
    private var alarmPage: JavaScriptReplyProxy? = null
    private var chosenFile: ValueCallback<Array<Uri>>? = null

    private val askForNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { reportAlarmStatus() }

    private val chooseFile =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data?.takeIf { result.resultCode == RESULT_OK }
            chosenFile?.onReceiveValue(uri?.let { arrayOf(it) })
            chosenFile = null
        }

    private val saveFile =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
            if (target != null) background.execute { copyDownload(target) }
        }

    /** Between fetching a file and the user choosing where to save it. */
    private val downloaded get() = File(cacheDir, "download")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        server = prefs.server ?: return openConnect(failed = false)
        onBackPressedDispatcher.addCallback(this) {
            val view = webView
            if (view?.canGoBack() == true) view.goBack() else moveTaskToBack(true)
        }
        showServer(path(intent))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // From a notification: to the brew day, unless it is open already.
        val path = path(intent) ?: return
        val view = webView ?: return
        if (view.url != server + path) view.loadUrl(server + path)
    }

    override fun onResume() {
        super.onResume()
        // The user may come back from the system settings.
        reportAlarmStatus()
    }

    override fun onPause() {
        super.onPause()
        // Or a sign-in just before the app is closed would be lost.
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        background.shutdown()
        webView?.destroy()
    }

    // ---- The web app ----------------------------------------------------------------------------

    private fun showServer(path: String?) {
        val view = createWebView()
        // Brew-day sounds start from a timer, not from a tap.
        view.settings.mediaPlaybackRequiresUserGesture = false
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        connectPage(view)
        webView = view
        frame = showBetweenBars(view)
        applyTheme(prefs.theme ?: Theme(isSystemDark(), getColor(R.color.window)))
        view.loadUrl(server + (path ?: "/"))
    }

    private fun connectPage(view: WebView) {
        // Very old WebViews lack these. The web app then works like in a browser.
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val info = JSONObject().put("platform", "android").put("version", BuildConfig.VERSION_NAME)
        WebViewCompat.addDocumentStartJavaScript(view, "window.siduriApp = $info;", setOf(server))
        // Only pages from the user's server can send messages.
        WebViewCompat.addWebMessageListener(view, "siduriNative", setOf(server)) { _, message, _, isMainFrame, reply ->
            val data = message.data
            if (!isMainFrame || data == null) return@addWebMessageListener
            try {
                receive(JSONObject(data), reply)
            } catch (_: JSONException) {
                // From a newer server: ignore what this version doesn't understand.
            }
        }
    }

    private fun receive(message: JSONObject, reply: JavaScriptReplyProxy) {
        when (message.getString("type")) {
            "keepAwake" -> keepScreenOn(message.getBoolean("on"))
            "alarms" -> {
                val batchId = message.getString("batchId")
                if (!BATCH_ID.matches(batchId)) return
                val alarms = Alarm.list(message.getJSONArray("alarms"))
                Alarms.set(this, batchId, alarms)
                alarmPage = reply
                // A brew day started on another device: nobody has asked on this one yet.
                if (alarms.isNotEmpty() && !prefs.askedForNotifications && !Alarms.allowed(this)) allowAlarms() else reportAlarmStatus()
            }
            "enableAlarms" -> {
                alarmPage = reply
                if (Alarms.allowed(this)) reportAlarmStatus() else allowAlarms()
            }
            "clearAlarms" -> Alarms.clear(this)
            "download" -> download(message.getString("path"), message.getString("name"))
            "theme" -> {
                val theme = Theme(message.getBoolean("dark"), parseColor(message.getString("color")) ?: return)
                prefs.saveTheme(theme)
                applyTheme(theme)
            }
        }
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun applyTheme(theme: Theme) {
        frame?.setBackgroundColor(theme.color)
        setBarIcons(theme.dark)
    }

    private fun isSystemDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (url.scheme == APP_SCHEME) {
                openConnect(failed = false)
                return true
            }
            val origin = Server.origin(url.toString())
            if (origin == server) return false
            if (origin != null && request.isForMainFrame && request.isRedirect && url.host == Uri.parse(server).host) {
                // The server moved, e.g. to HTTPS. The channel to the page is tied to the address,
                // so start over with the new one.
                prefs.server = origin
                recreate()
                return true
            }
            openExternal(url)
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) openConnect(failed = true)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            // A reverse proxy whose Siduri is down.
            if (request.isForMainFrame && response.statusCode in 502..504) openConnect(failed = true)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (Server.origin(error.url) == server) openConnect(failed = true)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // The system takes memory back this way. Without this, it would end the whole app.
            val path = view.url?.removePrefix(server)?.takeIf { it.startsWith("/") }
            frame?.removeAllViews()
            view.destroy()
            showServer(path)
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            chosenFile?.onReceiveValue(null)
            chosenFile = callback
            // Pictures can be filtered. Recipe files can't: Android doesn't know BeerXML.
            val pictures = params.acceptTypes.isNotEmpty() && params.acceptTypes.all { it.startsWith("image/") }
            val intent = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (pictures) "image/*" else "*/*")
            try {
                chooseFile.launch(intent)
            } catch (_: ActivityNotFoundException) {
                chosenFile = null
                toast(R.string.no_file_app)
                return false
            }
            return true
        }
    }

    private fun openConnect(failed: Boolean) {
        if (isFinishing) return
        startActivity(ConnectActivity.intent(this, failed))
        finish()
    }

    private fun openExternal(url: Uri) {
        if (url.scheme !in setOf("http", "https", "mailto")) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_app)
        }
    }

    // ---- Alarms ---------------------------------------------------------------------------------

    private fun allowAlarms() {
        val canAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (!prefs.askedForNotifications || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        prefs.askedForNotifications = true
        if (canAsk) {
            askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            // Asking again has no effect once the user declined: only the settings help.
            toast(R.string.alarms_blocked)
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun reportAlarmStatus() {
        alarmPage?.postMessage(JSONObject().put("type", "alarmStatus").put("ok", Alarms.allowed(this)).toString())
    }

    // ---- Downloads ------------------------------------------------------------------------------

    private fun download(path: String, fallbackName: String) {
        background.execute {
            try {
                val name = Downloads.fetch(server, path, fallbackName, downloaded)
                runOnUiThread { if (!isDestroyed) askWhereToSave(name) }
            } catch (_: IOException) {
                runOnUiThread { toast(R.string.download_failed) }
            }
        }
    }

    private fun askWhereToSave(name: String) {
        try {
            saveFile.launch(name)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_file_app)
        }
    }

    private fun copyDownload(target: Uri) {
        val message =
            try {
                val output = contentResolver.openOutputStream(target, "wt") ?: throw IOException("Can't write $target")
                output.use { out -> downloaded.inputStream().use { it.copyTo(out) } }
                R.string.download_saved
            } catch (_: IOException) {
                R.string.download_failed
            }
        downloaded.delete()
        runOnUiThread { toast(message) }
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        /** The web app opens siduri://change-server (CHANGE_SERVER_URL in packages/shared/src/shell.ts). */
        private const val APP_SCHEME = "siduri"
        private const val EXTRA_BATCH = "batch"
        private val BATCH_ID = Regex("[A-Za-z0-9-]{1,64}")

        fun brewDayIntent(context: Context, batchId: String): Intent =
            Intent(context, MainActivity::class.java)
                // Tells the intents of different batches apart; extras don't count for that.
                .setAction("$EXTRA_BATCH:$batchId")
                .putExtra(EXTRA_BATCH, batchId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private fun path(intent: Intent): String? = intent.getStringExtra(EXTRA_BATCH)?.takeIf(BATCH_ID::matches)?.let { "/batches/$it/brewday" }

        private fun parseColor(color: String): Int? =
            try {
                Color.parseColor(color)
            } catch (_: IllegalArgumentException) {
                null
            }
    }
}
