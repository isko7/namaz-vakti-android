package fr.kilinc.namazvakti

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** L'appli : le site en plein écran (connexion, Raspis, accès), affiché ici même et non par le navigateur. Dans le menu du site,
    « Widgets » (/appli) ouvre SettingsActivity. */
class StartActivity : Activity() {
    @VisibleForTesting internal lateinit var web: WebView
    private lateinit var bar: View
    private lateinit var root: LinearLayout
    private lateinit var offline: View
    private var failed = false
    private var files: ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString += " NamazVaktiApp/${BuildConfig.VERSION_NAME}"   // le site adapte son menu
            setBackgroundColor(getColor(R.color.bg))
            webViewClient = Client()
            webChromeClient = Files()
            addJavascriptInterface(Bridge(), "NamazApp")
        }
        offline = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(getColor(R.color.bg))
            isClickable = true
            visibility = View.GONE
            addView(TextView(context).apply { setText(R.string.no_network); textSize = 17f; gravity = Gravity.CENTER; setPadding(48, 48, 48, 48); setTextColor(getColor(R.color.text)) })
            addView(Button(context).apply { setText(R.string.retry); isAllCaps = false; setOnClickListener { web.reload() } }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        bar = View(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, 0))
            addView(FrameLayout(context).apply { addView(web); addView(offline) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        // Le site s'arrête au bord des barres du téléphone et du clavier.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            bar.layoutParams = bar.layoutParams.apply { height = bars.top }
            root.setPadding(bars.left, 0, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        colors(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            web.loadUrl("$SITE/")
            open(intent)
        }
    }

    /** Lien du site touché dans une autre appli. L'icône et les widgets, eux, retrouvent la page déjà ouverte. */
    private fun open(intent: Intent) {
        val uri = intent.data ?: return
        if (isSite(uri) && !settings(uri)) web.loadUrl(uri.toString())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    override fun onStart() {
        super.onStart()
        Refresh.all(this)
        val store = Store(this)
        if (!Update.available(store) || store.proposed == store.available) return
        store.proposed = store.available
        AlertDialog.Builder(this).setTitle(R.string.update_available)
            .setPositiveButton(R.string.update_install) { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onPause() {
        web.onPause()
        CookieManager.getInstance().flush()   // la connexion reste, même si Android ferme l'appli
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web.saveState(out)
    }

    override fun onDestroy() {
        root.removeAllViews()
        web.destroy()
        super.onDestroy()
    }

    /** Page précédente ; à la première, l'appli passe derrière sans se fermer. */
    private fun back() {
        if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
    }

    // Android 15 et moins. Android 16 et plus : onBackInvokedDispatcher, dans onCreate.
    @SuppressLint("GestureBackNavigation") @Deprecated("Remplacé dans Android 16")
    override fun onBackPressed() = back()

    private fun isSite(uri: Uri) = uri.scheme == "https" && uri.host == SITE.toUri().host

    private fun settings(uri: Uri): Boolean {
        if (uri.path != "/appli") return false
        startActivity(Intent(this, SettingsActivity::class.java))
        return true
    }

    /** Bords de l'écran de la même couleur que le bandeau et le fond du site. */
    private fun colors(dark: Boolean) {
        val config = Configuration(resources.configuration)
        config.uiMode = config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val themed = createConfigurationContext(config)
        bar.setBackgroundColor(themed.getColor(R.color.top))
        root.setBackgroundColor(themed.getColor(R.color.bg))
        WindowCompat.getInsetsController(window, root).apply { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = !dark }
    }

    /** Appelé par app.js : thème affiché, qui peut être différent de celui du téléphone. */
    private inner class Bridge {
        @JavascriptInterface fun theme(dark: Boolean) = runOnUiThread { if (!isDestroyed) colors(dark) }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (isSite(request.url)) return settings(request.url)
            if (request.isForMainFrame) try {
                startActivity(Intent(Intent.ACTION_VIEW, request.url).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) { /* aucune appli pour ce lien */ }
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) { failed = false }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) { failed = true; offline.visibility = View.VISIBLE }
        }
        override fun onPageFinished(view: WebView, url: String) { if (!failed) offline.visibility = View.GONE }

        /** Android a repris la mémoire de la page : on la rouvre au lieu de laisser l'appli se fermer. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (!isDestroyed) recreate()
            return true
        }
    }

    /** Envoi de MP3 depuis le site. */
    private inner class Files : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            files?.onReceiveValue(null)
            files = callback
            // Le site annonce aussi des extensions (« .mp3 ») : seuls les vrais types vont à Android.
            val types = params.acceptTypes.flatMap { it.split(",") }.map { it.trim() }.filter { "/" in it }
            val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(types.singleOrNull() ?: "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
            return try { startActivityForResult(pick, 1); true } catch (_: ActivityNotFoundException) { files = null; false }
        }
    }

    @Deprecated("Simple et suffisant ici")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val clip = data?.clipData
        val picked = if (result != RESULT_OK) null else if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri } else data?.data?.let { arrayOf(it) }
        files?.onReceiveValue(picked)
        files = null
    }
}
