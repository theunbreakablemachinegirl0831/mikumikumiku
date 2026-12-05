package mmm.app.ui.sori

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mmm.app.MmmApplication
import mmm.app.sori.SoriBundle
import mmm.app.sori.SoriServer
import mmm.app.ui.components.glass.GlassButton
import mmm.app.ui.components.glass.GlassTopBar
import mmm.app.ui.components.glass.GroupCard
import mmm.app.ui.components.glass.LocalPanelInset
import mmm.app.ui.theme.GlassTheme
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * The 소리도감+ tab as a destination. Once the web files are in, the tab itself is empty: the page
 * is drawn by [SoriLayer], which the shell keeps alive across tabs. Until then this explains where
 * the files come from and takes the ZIP.
 */
@Composable
fun SoriScreen(app: MmmApplication) {
    val info by app.sori.info.collectAsStateWithLifecycle()
    if (info != null) {
        Box(Modifier.fillMaxSize())
        return
    }
    val import = rememberSoriImport(app)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassTopBar(title = "소리도감+")
        GroupCard {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("웹 파일을 한 번 넣어 주면 열린다", style = MaterialTheme.typography.titleMedium)
                Text(
                    "소리도감+는 다른 사람이 만든 웹 앱이라 이 앱에 같이 들어 있지 않다. 받은 소리도감+ ZIP(SoriDogamPlus_source_….zip)을 고르면 " +
                        "그 안의 웹 파일만 꺼내 이 앱 안에 넣는다. 새 버전을 받으면 설정에서 다시 넣으면 된다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "예전 소리도감+ 앱의 기록은 저절로 넘어오지 않는다. 예전 앱에서 백업 ZIP을 내보낸 다음, 여기서 열린 소리도감+의 백업 가져오기로 넣는다. " +
                        "옮긴 뒤에는 예전 앱을 지우거나 강제 종료해 둔다 - 둘이 같은 주소를 쓰려고 다툰다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                GlassButton("소리도감+ ZIP 고르기", onClick = import, primary = true)
            }
        }
        Spacer(Modifier.height(LocalPanelInset.current))
    }
}

/**
 * Opens the file picker for a 소리도감+ ZIP and installs its web files. The page, if open, loads
 * the new version by itself.
 */
@Composable
fun rememberSoriImport(app: MmmApplication): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            app.sori.import(uri).fold(
                onSuccess = { Toast.makeText(context, "소리도감+${it.version?.let { v -> " v$v" }.orEmpty()}를 넣었다.", Toast.LENGTH_SHORT).show() },
                onFailure = { Toast.makeText(context, it.message ?: "가져오지 못했다.", Toast.LENGTH_LONG).show() },
            )
        }
    }
    return { launcher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
}

/**
 * The page itself, created the first time the tab is opened and then kept for as long as the app
 * is on screen, so a YouTube track or the Spotify polling carries on while another tab is in front.
 * Hidden, it is moved out of view rather than detached or paused.
 *
 * It sits between the screens and the floating panel and stops at the panel's top edge, so the
 * page's own bottom bar is never under the glass. Its background, the strip behind the status bar
 * included, takes the colour the page reports for its bars.
 *
 * @param onExit what the back button does when the page has nothing left to close
 */
@Composable
fun SoriLayer(app: MmmApplication, shown: Boolean, bottomInset: Dp, onExit: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity ?: return
    val server by produceState<Result<SoriServer>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { SoriServer.start(app.sori) } }
    }
    val started = server ?: return
    val running = started.getOrNull()
    if (running == null) {
        val reason = started.exceptionOrNull()?.message
        LaunchedEffect(Unit) { Toast.makeText(context, "소리도감+를 열지 못했다: $reason", Toast.LENGTH_LONG).show() }
        return
    }
    val dark = GlassTheme.colors.isDark
    var bar by remember { mutableStateOf(if (dark) Color(0xFF121212) else Color(0xFFF2F4F7)) }
    var barDark by remember { mutableStateOf(dark) }
    val currentExit by rememberUpdatedState(onExit)

    // A pending file-chooser answer, and the backup bytes waiting for the place to save them.
    val pick = remember { arrayOfNulls<ValueCallback<Array<Uri>>>(1) }
    val backup = remember { arrayOfNulls<Pair<String, ByteArray>>(1) }
    val host = remember { arrayOfNulls<SoriHost>(1) }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pick[0]?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        pick[0] = null
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val pending = backup[0]
        backup[0] = null
        val web = host[0] ?: return@rememberLauncherForActivityResult
        if (uri == null || pending == null) {
            web.reportSave("{\"cancelled\":true}")
            return@rememberLauncherForActivityResult
        }
        thread(name = "sori-backup") {
            val json = try {
                context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(pending.second) }
                JSONObject().put("ok", true).put("name", pending.first).toString()
            } catch (e: Exception) {
                "{\"ok\":false,\"error\":\"파일에 쓰지 못했어.\"}"
            }
            web.post { web.reportSave(json) }
        }
    }

    val soriHost = remember(running) {
        runCatching {
            SoriHost(
                activity = activity,
                origin = running.origin,
                background = bar,
                onBars = { color, isDark ->
                    bar = color
                    barDark = isDark
                },
                onPick = { callback, intent ->
                    pick[0]?.onReceiveValue(null)
                    pick[0] = callback
                    try {
                        pickLauncher.launch(intent)
                        true
                    } catch (e: Exception) {
                        pick[0] = null
                        false
                    }
                },
                onSave = { name, bytes ->
                    backup[0] = name to bytes
                    try {
                        saveLauncher.launch(name)
                        true
                    } catch (e: Exception) {
                        backup[0] = null
                        false
                    }
                },
            )
        }.getOrNull()
    }
    if (soriHost == null) {
        LaunchedEffect(Unit) { Toast.makeText(context, "소리도감+를 열지 못했다 - 이 폰의 WebView를 확인해 줘.", Toast.LENGTH_LONG).show() }
        return
    }
    host[0] = soriHost
    DisposableEffect(soriHost) {
        if (!running.usesPreferredPort) {
            Toast.makeText(
                context,
                "다른 앱(예전 소리도감+)이 소리도감+의 주소를 쓰고 있다. 그 앱을 강제 종료하고 이 앱을 다시 열어야 기록과 Spotify 로그인이 맞는다.",
                Toast.LENGTH_LONG,
            ).show()
        }
        onDispose { soriHost.destroy() }
    }

    // A newly imported version: drop the page's offline copy and load it again.
    val info by app.sori.info.collectAsStateWithLifecycle()
    var shownVersion by remember { mutableStateOf(info) }
    LaunchedEffect(info) {
        if (info != null && info != shownVersion) soriHost.reloadFresh()
        shownVersion = info
    }

    BackHandler(enabled = shown) { soriHost.back { currentExit() } }

    // The status bar's icons follow the page's bar colour while the page is in front.
    val view = LocalView.current
    DisposableEffect(shown, barDark, dark) {
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, view)
        if (shown) controller.isAppearanceLightStatusBars = !barDark
        onDispose { controller.isAppearanceLightStatusBars = !dark }
    }

    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 220 else 120), label = "sori")
    Box(
        Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                // Out of view rather than gone: the page keeps running and takes no touches.
                layout(placeable.width, placeable.height) {
                    placeable.place(if (alpha > 0f) 0 else placeable.width * 2, 0)
                }
            }
            .graphicsLayer { this.alpha = alpha }
            .background(bar),
    ) {
        AndroidView(
            factory = { soriHost.view },
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(bottom = bottomInset)
                .fillMaxSize(),
        )
    }
}

/**
 * The WebView and its bridge, `window.SoriAndroid`, as the standalone 소리도감+ app set them up:
 * the page's own origin and the Spotify sign-in pages open inside, everything else in the app it
 * belongs to; https text fetches the page cannot make itself (CORS) go through [Bridge.httpGet];
 * a backup is saved where the listener chooses.
 *
 * The bridge answers only while the page on show is the 소리도감+ origin, not a sign-in page.
 */
@SuppressLint("SetJavaScriptEnabled")
private class SoriHost(
    private val activity: Activity,
    private val origin: String,
    background: Color,
    private val onBars: (Color, Boolean) -> Unit,
    private val onPick: (ValueCallback<Array<Uri>>, Intent) -> Boolean,
    private val onSave: (String, ByteArray) -> Boolean,
) {
    val view = WebView(activity)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var onOurPage = true
    private var destroyed = false

    init {
        view.setBackgroundColor(background.toArgb())
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            loadWithOverviewMode = true
            useWideViewPort = true
            // The page has its own text size setting; the phone's setting only picks its first value.
            textZoom = 100
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.addJavascriptInterface(Bridge(), "SoriAndroid")
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        view.loadUrl("$origin/")
    }

    fun post(block: () -> Unit) {
        main.post { if (!destroyed) block() }
    }

    fun destroy() {
        destroyed = true
        view.stopLoading()
        view.destroy()
    }

    /** Lets the page close what it has open; [exit] when it has nothing left. */
    fun back(exit: () -> Unit) {
        val url = view.url
        if (url == null || !url.startsWith(origin)) {
            // Leaving an unfinished Spotify sign-in goes back to the collection.
            view.loadUrl("$origin/")
            return
        }
        view.evaluateJavascript("(function(){try{return !!(window.soriBack&&window.soriBack());}catch(e){return false;}})()") { handled ->
            if (handled != "true" && !destroyed) exit()
        }
    }

    fun reportSave(json: String) {
        if (!destroyed) view.evaluateJavascript("window.soriAndroidSaved&&window.soriAndroidSaved($json)", null)
    }

    /** Clears the page's offline copy (not its data) so a new version is what loads. */
    fun reloadFresh() {
        if (destroyed) return
        view.clearCache(false)
        view.evaluateJavascript(
            "(async()=>{try{for(const k of await caches.keys())await caches.delete(k);" +
                "for(const r of await navigator.serviceWorker.getRegistrations())await r.update();}catch(e){}location.reload();})()",
            null,
        )
    }

    private fun ours(u: Uri): Boolean = u.scheme == "http" && u.host == "127.0.0.1" && origin.endsWith(":${u.port}")

    private fun signInPage(u: Uri): Boolean {
        if (u.scheme != "https") return false
        return when (u.host?.lowercase().orEmpty()) {
            "accounts.spotify.com", "challenge.spotify.com", "www.spotify.com", "login.spotify.com", "partner-provider.spotify.com" -> true
            else -> false
        }
    }

    private fun openOutside(u: Uri) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, "열 수 있는 앱이 없다.", Toast.LENGTH_SHORT).show()
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            if (request == null || !request.isForMainFrame) return false
            val u = request.url
            if (ours(u) || signInPage(u)) return false
            openOutside(u)
            return true
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            onOurPage = url != null && ours(Uri.parse(url))
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            onOurPage = url != null && ours(Uri.parse(url))
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
            if (callback == null || params == null) return false
            val intent = try {
                params.createIntent().addCategory(Intent.CATEGORY_OPENABLE)
            } catch (e: Exception) {
                callback.onReceiveValue(null)
                return false
            }
            if (params.acceptTypes.any { it != null && it.contains("zip") }) {
                intent.type = "*/*"
                intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }
            if (!onPick(callback, intent)) {
                callback.onReceiveValue(null)
                return false
            }
            return true
        }
    }

    /** Opens Spotify so it shows up as a Connect device, then brings this app back to the front. */
    private fun wakeSpotifyNow(uri: String, backMs: Int) {
        val open = activity.packageManager.getLaunchIntentForPackage(SPOTIFY) ?: Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try {
            activity.startActivity(open)
        } catch (e: ActivityNotFoundException) {
            view.evaluateJavascript("window.soriSpotifyMissing&&window.soriSpotifyMissing()", null)
            return
        }
        main.postDelayed({
            val back = Intent(activity, activity.javaClass)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            runCatching { activity.startActivity(back) }
        }, backMs.coerceIn(600, 8000).toLong())
    }

    private inner class Bridge {
        @JavascriptInterface
        fun wakeSpotify(uri: String?, backMs: Int) {
            if (!onOurPage) return
            val target = if (uri != null && uri.startsWith("spotify:")) uri else "spotify:"
            post { wakeSpotifyNow(target, backMs) }
        }

        @JavascriptInterface
        fun setBars(status: String?, nav: String?, dark: Boolean) {
            if (status == null || nav == null || !HEX.matches(status) || !HEX.matches(nav)) return
            val color = Color(android.graphics.Color.parseColor(nav))
            post {
                view.setBackgroundColor(color.toArgb())
                onBars(color, dark)
            }
        }

        /** Fetches a public https text file (squig.link measurements) and hands it to the page. */
        @JavascriptInterface
        fun httpGet(id: String, url: String) {
            if (!onOurPage) return
            thread(name = "sori-http") {
                var status = 0
                var text = ""
                var c: HttpURLConnection? = null
                try {
                    val u = URL(url)
                    val host = u.host?.lowercase().orEmpty()
                    if (u.protocol != "https" || host.isEmpty() || u.userInfo != null) {
                        status = 400
                    } else if (host == "hangout.audio" || host.endsWith(".hangout.audio")) {
                        status = 403
                    } else {
                        c = (u.openConnection() as HttpURLConnection).apply {
                            connectTimeout = 15_000
                            readTimeout = 15_000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "SoriDogam/1.3 (personal measurement viewer)")
                        }
                        status = c.responseCode
                        if (status in 200..299) {
                            c.inputStream.use { input ->
                                val buf = ByteArrayOutputStream()
                                val chunk = ByteArray(16 * 1024)
                                var total = 0
                                while (total < MAX_FETCH_BYTES) {
                                    val n = input.read(chunk)
                                    if (n <= 0) break
                                    buf.write(chunk, 0, n)
                                    total += n
                                }
                                text = buf.toString("UTF-8")
                            }
                        }
                    }
                } catch (e: Exception) {
                    status = 0
                } finally {
                    c?.disconnect()
                }
                val js = "window.soriHttpDone&&window.soriHttpDone(${JSONObject.quote(id)},$status,${JSONObject.quote(text)})"
                post { view.evaluateJavascript(js, null) }
            }
        }

        @JavascriptInterface
        fun systemFontScale(): Float = activity.resources.configuration.fontScale

        @JavascriptInterface
        fun viewWidthDp(): Float {
            val density = activity.resources.displayMetrics.density
            val px = view.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
            return px / density
        }

        @JavascriptInterface
        fun saveBackup(filename: String?, base64: String?) {
            if (!onOurPage || filename == null || base64 == null) return
            post {
                val bytes = try {
                    Base64.decode(base64, Base64.DEFAULT)
                } catch (e: Exception) {
                    null
                }
                if (bytes == null || !onSave(filename, bytes)) reportSave("{\"ok\":false,\"error\":\"저장 화면을 열지 못했어.\"}")
            }
        }
    }

    companion object {
        private const val SPOTIFY = "com.spotify.music"
        private const val MAX_FETCH_BYTES = 4 * 1024 * 1024
        private val HEX = Regex("#[0-9a-fA-F]{6}")
    }
}

/** The bundle's version for display, e.g. "v1.6.9", or a plain word when it has none. */
fun SoriBundle.Info.label(): String = version?.let { "v$it" } ?: "버전 모름"
