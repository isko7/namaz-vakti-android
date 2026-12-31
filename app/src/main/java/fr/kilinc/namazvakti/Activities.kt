package fr.kilinc.namazvakti

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.concurrent.thread

/** Page de cartes, aux couleurs du site. */
abstract class PageActivity : Activity() {
    protected val store by lazy { Store(this) }
    protected val page by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }

    protected fun scroll() = ScrollView(this).apply {
        setBackgroundColor(getColor(R.color.bg))
        clipToPadding = false
        addView(page)
        margins(this, top = true)
    }

    /** Marges de la page, plus les barres du téléphone. */
    protected fun margins(view: View, top: Boolean) {
        val p = dp(18)
        view.setPadding(p, if (top) p else 0, p, p)
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(p + bars.left, if (top) p + bars.top else 0, p + bars.right, p + bars.bottom)
            insets
        }
    }

    protected fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    protected fun space(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    protected fun card(content: LinearLayout.() -> Unit) = page.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(16)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply { setColor(getColor(R.color.card)); cornerRadius = dp(14).toFloat(); setStroke(dp(1), getColor(R.color.line)) }
        content()
    }, space(14))

    protected fun LinearLayout.title(text: Int) = addView(TextView(context).apply { setText(text); textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(getColor(R.color.text)) })
    protected fun LinearLayout.note(text: String) = addView(TextView(context).apply { this.text = text; textSize = 15f; setTextColor(getColor(R.color.muted)) }, space(4))
    protected fun LinearLayout.button(text: Int, primary: Boolean = false, enabled: Boolean = true, action: () -> Unit) =
        addView(this@PageActivity.button(text, primary, enabled, action), space(10))

    protected fun button(text: Int, primary: Boolean = false, enabled: Boolean = true, action: () -> Unit): View = Button(this).apply {
        setText(text)
        isAllCaps = false
        textSize = 16f
        isEnabled = enabled
        stateListAnimator = null
        setTextColor(getColor(if (primary) R.color.accent_text else R.color.accent))
        background = GradientDrawable().apply { setColor(getColor(if (primary) R.color.accent else R.color.accent_soft)); cornerRadius = dp(10).toFloat() }
        setOnClickListener { action() }
    }
}

/** Couleurs et opacité de tous les widgets, puis taille des éléments de chacun. L'aperçu reste en haut pendant les réglages. */
class LookActivity : PageActivity() {
    private val preview by lazy { FrameLayout(this) }
    private var kind = Kind.CLOCK

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kind = Kind.entries[savedInstanceState?.getInt("kind") ?: intent.getIntExtra("kind", Kind.CLOCK.ordinal)]
        preview.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF7A5C8E.toInt(), 0xFFC98A7A.toInt(), 0xFF5E8C86.toInt())).apply { cornerRadius = dp(14).toFloat() }   // comme un fond d'écran
        val scroll = ScrollView(this).apply { clipToPadding = false; addView(page) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg))
            margins(this, top = true)
            addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, dp(175)))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        render()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putInt("kind", kind.ordinal)
    }

    override fun onStop() {
        super.onStop()
        Refresh.all(this)   // réglage fait au clavier ou par un lecteur d'écran
    }

    private fun draw() {
        preview.removeAllViews()
        val state = store.times(store.city)?.at(System.currentTimeMillis()) ?: return
        val density = resources.displayMetrics.density
        val w = (resources.displayMetrics.widthPixels / density - 52).coerceAtMost(kind.w.toFloat())   // marges de la page et de l'aperçu
        val views = Widgets.views(this, state, kind, w, kind.h.toFloat(), store.look, store.opacity, store.sizes(kind))
        preview.addView(views.apply(applicationContext, preview).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS },
            FrameLayout.LayoutParams((w * density).toInt(), dp(kind.h), Gravity.CENTER))
    }

    private fun render() {
        page.removeAllViews()
        card {
            title(R.string.look)
            addView(RadioGroup(context).apply {
                orientation = LinearLayout.HORIZONTAL
                Look.entries.forEach { look ->
                    addView(RadioButton(context).apply { id = look.ordinal + 1; setText(look.label); textSize = 15f; setTextColor(getColor(R.color.text)) },
                        RadioGroup.LayoutParams(0, WRAP_CONTENT, 1f))
                }
                check(store.look.ordinal + 1)
                setOnCheckedChangeListener { _, id -> store.look = Look.entries[id - 1]; draw(); Refresh.all(context) }
            }, space(8))
            slider(R.string.opacity_label, 0, 100, store.opacity) { store.opacity = it }
        }
        card {
            title(R.string.sizes)
            button(kind.label) { pickKind() }
            val sizes = store.sizes(kind)
            kind.sizes.keys.forEach { part -> slider(kind.partLabel(part), part.min, part.max, sizes.getValue(part)) { store.setSize(kind, part, it) } }
            note(getString(R.string.sizes_note))
            button(R.string.sizes_reset) { store.resetSizes(kind); Refresh.all(context); render() }
        }
        draw()
    }

    private fun pickKind() {
        AlertDialog.Builder(this).setTitle(R.string.sizes)
            .setSingleChoiceItems(Kind.entries.map { getString(it.label) }.toTypedArray(), kind.ordinal) { dialog, i -> dialog.dismiss(); kind = Kind.entries[i]; render() }
            .show()
    }

    /** Curseur en %, de 5 en 5. */
    private fun LinearLayout.slider(name: Int, min: Int, max: Int, start: Int, set: (Int) -> Unit) {
        val label = TextView(context).apply { textSize = 15f; setTextColor(getColor(R.color.muted)) }
        fun show(value: Int) { label.text = getString(R.string.percent, getString(name), value) }
        show(start)
        addView(label, space(10))
        addView(SeekBar(context).apply {
            this.max = (max - min) / 5
            progress = (start - min) / 5
            contentDescription = getString(name)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) { if (user) { set(min + value * 5); show(min + value * 5); draw() } }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) = Refresh.all(context)
            })
        }, space(2))
    }
}

/** Réglages : ville, notification, widgets, mise à jour. Ouverts par « Widgets » dans le menu du site, ou par un appui long sur l'icône. */
class SettingsActivity : PageActivity() {
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(scroll())
        load()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /** Villes, puis horaires de la ville choisie, puis dernière version. */
    private fun load() {
        thread {
            val ok = runCatching { Fetch.cities(store) }.isSuccess
            runCatching { Fetch.version(store) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (!ok && store.cities.isEmpty()) toast(R.string.no_network)
                if (store.city == 0 && store.cities.size == 1) choose(store.cities[0].id) else render()
            }
        }
    }

    private fun choose(city: Int) {
        store.city = city
        render()
        thread {
            runCatching { Fetch.times(this, store, city) }
            Refresh.all(this)
            runOnUiThread { if (!isDestroyed) render() }
        }
    }

    private fun render() {
        page.removeAllViews()
        page.addView(TextView(this).apply { text = getString(R.string.app_name); textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(getColor(R.color.text)) })

        if (Update.available(store)) card {
            title(R.string.update_available)
            button(if (busy) R.string.update_busy else R.string.update_install, enabled = !busy) { update() }
        }

        val cities = store.cities
        val city = cities.find { it.id == store.city }
        card {
            title(R.string.my_city)
            note(city?.name ?: getString(if (cities.isEmpty()) R.string.loading else R.string.choose_city))
            if (cities.isEmpty()) button(R.string.retry) { load() }
            else button(R.string.choose_city, primary = city == null) { pickCity(cities, store.city) { choose(it) } }
        }
        if (city != null) options()
        page.addView(button(R.string.open, primary = city != null) { startActivity(Intent(this, StartActivity::class.java)); finish() }, space(16))
        page.addView(TextView(this).apply {
            text = getString(R.string.version, BuildConfig.VERSION_NAME)
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.muted))
        }, space(16))
    }

    private fun options() {
        card {
            addView(Switch(context).apply {
                text = getString(R.string.notification)
                textSize = 17f
                setTextColor(getColor(R.color.text))
                typeface = Typeface.DEFAULT_BOLD
                isChecked = store.notification && Notif.allowed(context)
                setOnCheckedChangeListener { _, on -> notification(on) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            note(getString(R.string.notification_note))
        }
        card {
            title(R.string.look)
            note(getString(R.string.look_note))
            button(R.string.look_open) { startActivity(Intent(context, LookActivity::class.java)) }
        }
        card {
            title(R.string.widgets)
            note(getString(R.string.widgets_note))
            if (getSystemService(AppWidgetManager::class.java).isRequestPinAppWidgetSupported) {
                Kind.entries.forEach { kind -> button(kind.button) { pin(kind.type) } }
            }
        }
    }

    private fun notification(on: Boolean) {
        store.notification = on
        store.dismissed = 0
        if (on && !Notif.allowed(this)) {
            // Déjà refusée deux fois : Android ne repose plus la question, seule la page des réglages reste.
            if (Build.VERSION.SDK_INT >= 33 && !asked) { asked = true; requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
            else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        Refresh.all(this)
    }

    private var asked = false

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        Refresh.all(this)
        render()
    }

    private fun pin(widget: Class<*>) {
        getSystemService(AppWidgetManager::class.java).requestPinAppWidget(ComponentName(this, widget), null, null)
    }

    private fun update() {
        if (!packageManager.canRequestPackageInstalls()) {
            toast(R.string.update_allow)
            return startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
        }
        busy = true
        render()
        thread {
            val ok = runCatching { Update.install(applicationContext) }.isSuccess
            runOnUiThread { busy = false; if (!ok) toast(R.string.update_failed); if (!isDestroyed) render() }
        }
    }
}

/** Posé à la main, un widget demande sa ville. Un appui long permet de la changer ensuite (Android 12 et plus). */
class WidgetCityActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widget = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
        setResult(RESULT_CANCELED, result)
        if (widget == 0) return finish()
        val store = Store(this)
        fun show() = pickCity(store.cities, store.widgetCity(widget), onCancel = { finish() }) { city ->
            store.setWidgetCity(widget, city)
            if (store.city == 0) store.city = city
            setResult(RESULT_OK, result)
            Refresh.all(this)     // sans horaires, FetchJob les demande tout de suite
            finish()
        }
        if (store.cities.isNotEmpty()) return show()
        thread {
            runCatching { Fetch.cities(store) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (store.cities.isNotEmpty()) show()
                else { Toast.makeText(this, R.string.no_network, Toast.LENGTH_LONG).show(); finish() }
            }
        }
    }
}

private fun Activity.dp(n: Int) = (n * resources.displayMetrics.density).toInt()

private fun Activity.pickCity(cities: List<City>, current: Int, onCancel: () -> Unit = {}, onPick: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(R.string.choose_city)
        .setSingleChoiceItems(cities.map { it.name }.toTypedArray(), cities.indexOfFirst { it.id == current }) { dialog, i -> dialog.dismiss(); onPick(cities[i].id) }
        .setOnCancelListener { onCancel() }
        .show()
}
