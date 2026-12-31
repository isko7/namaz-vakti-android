package fr.kilinc.namazvakti

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Parcours de l'appli : première ouverture, réglages, widgets, notification, alarmes. Aux deux bouts des versions d'Android. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28, 31, 36], qualifiers = "fr-w400dp-h850dp-xhdpi", application = Application::class)
class AppTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val store get() = Store(context)
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    /** Réponse du site : le prochain horaire (Öğle) est dans `minutes`, les autres suivent toutes les deux heures. */
    private fun answer(minutes: Int, id: Int = 1): String {
        val first = System.currentTimeMillis() / 1000 + minutes * 60 - 4 * 3600
        val day = { d: Int -> """{"date":"2026-12-${28 + d}","hijri":"20 Recep 1448","hijri_short":"20 Recep","events":[],
            "times":{${PRAYERS.withIndex().joinToString { (i, p) -> "\"$p\":\"1$i:00\"" }}},
            "at":{${PRAYERS.withIndex().joinToString { (i, p) -> "\"$p\":${first + d * 86400 + i * 7200}" }}}}""" }
        return """{"city":{"id":$id,"name":"Châteaudun"},"lang":"fr","tz":"Europe/Paris",
            "names":{"fajr":"İmsak","sunrise":"Güneş","dhuhr":"Öğle","asr":"İkindi","maghrib":"Akşam","isha":"Yatsı"},"days":[${day(0)},${day(1)}]}"""
    }

    private fun ready(minutes: Int) {
        store.saveCities("""{"cities":[{"id":1,"name":"Châteaudun"},{"id":2,"name":"Vendôme"}]}""")
        store.city = 1
        store.saveTimes(1, answer(minutes))
    }

    private fun shot(activity: android.app.Activity, name: String) {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/rendu").mkdirs()
        File("build/rendu/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** L'appli s'ouvre sur le site, même sans ville choisie, et se rouvre sur la page où on l'a laissée. */
    @Test fun site() {
        val c = Robolectric.buildActivity(StartActivity::class.java).setup()
        val app = c.get()
        val web = shadowOf(app.web)
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals("$SITE/", web.lastLoadedUrl)
        assertTrue(app.web.settings.userAgentString.contains("NamazVaktiApp/"))
        c.pause().stop()
        c.newIntent(Intent(Intent.ACTION_MAIN)).restart().resume()
        assertTrue(!app.isFinishing); assertEquals("$SITE/", web.lastLoadedUrl)
        // Page de départ : « retour » met l'appli derrière, sans la fermer.
        @Suppress("DEPRECATION") app.onBackPressed()
        assertTrue(!app.isFinishing)
        // Une deuxième ouverture après la fermeture marche aussi.
        c.pause().stop().destroy()
        assertEquals("$SITE/", shadowOf(Robolectric.buildActivity(StartActivity::class.java).setup().get().web).lastLoadedUrl)
    }

    @Test fun links() {
        val c = Robolectric.buildActivity(StartActivity::class.java).setup()
        val app = c.get()
        fun follow(url: String) = app.web.webViewClient.shouldOverrideUrlLoading(app.web, object : android.webkit.WebResourceRequest {
            override fun getUrl() = android.net.Uri.parse(url)
            override fun isForMainFrame() = true
            override fun isRedirect() = false
            override fun hasGesture() = true
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        })
        assertTrue(!follow("$SITE/devices/1"))                       // reste dans l'appli
        assertTrue(follow("$SITE/appli"))                            // « Widgets » du menu
        assertEquals(SettingsActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
        assertTrue(follow("https://namaz-vakti.kilinc.fr.exemple.com/"))
        assertEquals(Intent.ACTION_VIEW, shadowOf(app).nextStartedActivity.action)
        c.newIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("$SITE/devices/2")))
        assertEquals("$SITE/devices/2", shadowOf(app.web).lastLoadedUrl)
        c.newIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://exemple.com/")))
        assertEquals("$SITE/devices/2", shadowOf(app.web).lastLoadedUrl)
    }

    @Test fun settings() {
        store.saveCities("""{"cities":[{"id":1,"name":"Châteaudun"},{"id":2,"name":"Vendôme"}]}""")
        shot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "reglages-debut")
        assertTrue(alarms.isEmpty())
        ready(68)
        store.available = 99
        shot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "reglages")
        for (kind in Kind.entries) shot(Robolectric.buildActivity(LookActivity::class.java, Intent().putExtra("kind", kind.ordinal)).setup().get(), "aspect-${kind.name.lowercase()}")
    }

    /** Sans ouvrir les réglages : ils liraient la vraie dernière version sur Internet. */
    @Test fun newVersion() {
        store.available = 99
        Robolectric.buildActivity(StartActivity::class.java).setup()
        assertEquals(99, store.proposed)
        assertNotNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test fun notificationAndAlarms() {
        ready(68)
        Refresh.all(context)
        assertEquals(0, notifications.size()); assertTrue(alarms.isEmpty())
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(1))
        store.notification = true
        Refresh.all(context)
        assertEquals("Öğle à 12:00", shadowOf(notifications.getNotification(1)).contentTitle)
        val next = store.times(1)!!.at(System.currentTimeMillis())!!.next.at
        assertEquals(listOf((next - 3599) * 1000), alarms.filter { it.type == AlarmManager.RTC_WAKEUP }.map { it.triggerAtMs })
        assertEquals(1, alarms.count { it.type == AlarmManager.RTC })
        // Balayée : absente jusqu'à l'horaire suivant.
        RefreshReceiver().onReceive(context, Intent(Notif.DISMISSED).putExtra(Notif.TARGET, next))
        context.getSystemService(NotificationManager::class.java).cancelAll()
        Refresh.all(context); assertEquals(0, notifications.size())
        store.saveTimes(1, answer(5)); Refresh.all(context); assertEquals(1, notifications.size())
        store.notification = false; Refresh.all(context); assertEquals(0, notifications.size()); assertTrue(alarms.isEmpty())
    }

    @Test fun widgets() {
        ready(30)
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val medium = manager.createWidget(MediumWidget::class.java, R.layout.widget_empty)
        val small = manager.createWidget(SmallWidget::class.java, R.layout.widget_empty)
        store.setWidgetCity(small, 2)                               // autre ville, pas encore reçue
        Refresh.all(context)
        assertEquals("Châteaudun", manager.getViewFor(medium).findViewById<android.widget.TextView>(R.id.city).text)
        assertNull(manager.getViewFor(small).findViewById(R.id.city))
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(2))
        store.saveTimes(2, answer(30, 2)); Refresh.all(context)
        assertEquals(0xFFFFB547.toInt(), manager.getViewFor(small).findViewById<android.widget.TextView>(R.id.countdown).currentTextColor)
        for (kind in listOf(Kind.DAY, Kind.LINE, Kind.MINI)) {
            val line = manager.createWidget(kind.type, R.layout.widget_empty)
            assertTrue(line in Widgets.ids(context))
            Refresh.all(context)
            assertTrue(manager.getViewFor(line).findViewById<android.widget.TextView>(R.id.countdown).text.startsWith("00:"))
        }
        // Heure : les alarmes du téléphone ; ailleurs, l'appli.
        val clock = manager.createWidget(ClockWidget::class.java, R.layout.widget_empty)
        val phone = shadowOf(RuntimeEnvironment.getApplication())
        val alarmApp = android.content.ComponentName("horloge", "horloge.Alarmes")
        shadowOf(context.packageManager).addActivityIfNotPresent(alarmApp)
        shadowOf(context.packageManager).addIntentFilterForActivity(alarmApp, android.content.IntentFilter(android.provider.AlarmClock.ACTION_SHOW_ALARMS).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        store.look = Look.LIGHT; store.opacity = 40
        Refresh.all(context)
        manager.getViewFor(clock).findViewById<android.view.View>(R.id.left).performClick()
        assertEquals(android.provider.AlarmClock.ACTION_SHOW_ALARMS, phone.nextStartedActivity.action)
        assertEquals("20 Recep 1448", store.times(1)!!.days[0].hijriFull)
        manager.getViewFor(clock).performClick()
        assertEquals(StartActivity::class.java.name, phone.nextStartedActivity.component!!.className)
        assertEquals(102, manager.getViewFor(clock).findViewById<android.widget.ImageView>(R.id.sky).imageAlpha)
        SmallWidget().onDeleted(context, intArrayOf(small))
        assertEquals(1, store.widgetCity(small))
    }

    @Test fun widgetCity() {
        ready(68)
        val c = Robolectric.buildActivity(WidgetCityActivity::class.java, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7)).setup().get()
        val dialog = shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
        dialog.clickOnItem(1)
        assertEquals(2, store.widgetCity(7)); assertTrue(c.isFinishing); assertEquals(android.app.Activity.RESULT_OK, shadowOf(c).resultCode)
    }

    @Test fun badAnswer() {
        store.city = 1; store.saveTimes(1, "<html>"); store.notification = true
        Refresh.all(context)
        assertEquals(0, notifications.size())
    }
}
