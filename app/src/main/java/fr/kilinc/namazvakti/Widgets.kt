package fr.kilinc.namazvakti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

abstract class NamazWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Refresh.all(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = Refresh.all(context)
    override fun onDeleted(context: Context, ids: IntArray) {
        Store(context).removeWidgets(ids)
        Refresh.all(context)
    }
}

class SmallWidget : NamazWidget()
class MediumWidget : NamazWidget()
class DayWidget : NamazWidget()
class LineWidget : NamazWidget()
class MiniWidget : NamazWidget()
class ClockWidget : NamazWidget()

/** w et h : taille en dp quand le lanceur ne la donne pas. */
enum class Kind(val type: Class<out NamazWidget>, val layout: Int, val button: Int, val w: Int, val h: Int) {
    MEDIUM(MediumWidget::class.java, R.layout.widget_medium, R.string.widget_medium, 320, 155),
    CLOCK(ClockWidget::class.java, R.layout.widget_clock, R.string.widget_clock, 320, 155),
    SMALL(SmallWidget::class.java, R.layout.widget_small, R.string.widget_small, 155, 155),
    DAY(DayWidget::class.java, R.layout.widget_day, R.string.widget_day, 340, 70),      // une ligne : les 6 horaires et le compte à rebours
    LINE(LineWidget::class.java, R.layout.widget_line, R.string.widget_line, 340, 70),  // une ligne : prochain horaire
    MINI(MiniWidget::class.java, R.layout.widget_mini, R.string.widget_mini, 155, 70),  // une ligne, demi-largeur
}

object Widgets {
    fun ids(context: Context) = Kind.entries.flatMap { ids(context, it.type) }
    private fun ids(context: Context, type: Class<*>) =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, type)).toList()

    fun draw(context: Context, store: Store, states: Map<Int, Now?>) {
        val manager = AppWidgetManager.getInstance(context)
        for (kind in Kind.entries) for (id in ids(context, kind.type)) {
            val state = states[store.widgetCity(id)]
            val views = if (state == null) empty(context) else {
                val options = manager.getAppWidgetOptions(id)   // en portrait : la plus petite largeur et la plus grande hauteur
                val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: kind.w
                val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: kind.h
                views(context, state, kind, w.toFloat(), h.toFloat(), store.look, store.opacity)
            }
            if (kind == Kind.CLOCK && state != null) views.setOnClickPendingIntent(R.id.clock, alarms(context))
            views.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0,
                Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(id, views)
        }
    }

    /** Alarmes du téléphone. Sans appli d'horloge, Namaz Vakti s'ouvre. */
    private fun alarms(context: Context): PendingIntent {
        val show = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        val target = if (show.resolveActivity(context.packageManager) != null) show else Intent(context, StartActivity::class.java)
        return PendingIntent.getActivity(context, 4, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Horaires pas encore reçus, ou dépassés après une semaine sans réseau. */
    private fun empty(context: Context) = RemoteViews(context.packageName, R.layout.widget_empty)

    /** w et h : taille du widget en dp. opacity : celle du fond, en %. */
    fun views(context: Context, state: Now, kind: Kind, w: Float, h: Float, look: Look = Look.SKY, opacity: Int = 100): RemoteViews =
        Drawing(context, state, kind, w, h, look).views.apply {
            setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_clear)
            setInt(R.id.sky, "setImageAlpha", opacity * 255 / 100)
        }

    /** Compte à rebours qui avance tout seul, chaque seconde, toujours en hh:mm:ss : Android n'écrit que 07:12 ou 1:08:55, on complète devant. */
    fun countdown(views: RemoteViews, state: Now) {
        views.setChronometer(R.id.countdown, SystemClock.elapsedRealtime() + state.next.at * 1000 - state.millis, format(state), true)
        views.setChronometerCountDown(R.id.countdown, true)
    }

    private fun format(state: Now): String {
        val left = (state.next.at * 1000 - state.millis + 500) / 1000   // Chronometer arrondit à la seconde
        val zero = String.format("%d", 0)   // chiffres de la langue du téléphone, comme Chronometer
        return if (left >= 10 * ONE_HOUR) "%s" else if (left >= ONE_HOUR) "$zero%s" else "$zero$zero:%s"
    }
}

private val CELLS = listOf(R.id.cell1, R.id.cell2, R.id.cell3, R.id.cell4, R.id.cell5, R.id.cell6)
private val CELL_NAMES = listOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4, R.id.name5, R.id.name6)
private val CELL_TIMES = listOf(R.id.time1, R.id.time2, R.id.time3, R.id.time4, R.id.time5, R.id.time6)

/** Dessin d'un widget. */
private class Drawing(private val context: Context, private val state: Now, kind: Kind, private val w: Float, private val h: Float, private val look: Look) {
    val views = RemoteViews(context.packageName, kind.layout)
    private val density = context.resources.displayMetrics.density
    private val sharp = density.coerceAtMost(2.5f)   // au-delà, l'image pèse sans que cela se voie
    private fun RemoteViews.size(id: Int, dp: Float) = setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp)

    private fun next() {
        views.setTextViewText(R.id.prayer, state.city.names[state.next.prayer])
        views.setTextViewText(R.id.time, state.next.time)
        color(R.id.prayer, R.id.time)
    }

    private fun color(vararg ids: Int) = ids.forEach { views.setTextColor(it, look.text) }

    /** Bloc de w × h dp (sans le halo) et son compte à rebours. */
    private fun box(w: Float, h: Float, views: RemoteViews = this.views) {
        views.setImageViewBitmap(R.id.box, Sky.box(state, w, h, density, look))
        Widgets.countdown(views, state)
        views.setTextColor(R.id.countdown, Sky.COLORS.getValue(state.level))
    }

    /** Nom et horaire de la case i. past : couleur d'un horaire passé. */
    private fun cell(views: RemoteViews, i: Int, name: Int, time: Int, past: Int = look.past) {
        val prayer = PRAYERS[i]
        val day = state.next.day
        val color = if (prayer == state.next.prayer) look.next else if (day.at.getValue(prayer) <= state.now) past else look.text
        views.setTextViewText(name, state.city.names[prayer])
        views.setTextViewText(time, day.times[prayer])
        views.setTextColor(name, color)
        views.setTextColor(time, color)
    }

    private fun medium() {
        next()
        box(136f, 58f)
        views.setTextViewText(R.id.city, state.city.name)
        color(R.id.city)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, w - 224, h - 62, 64f, look))   // entre l'heure et le bloc
        views.setViewVisibility(R.id.header, if (h < 138) View.GONE else View.VISIBLE)
        val narrow = w < 300
        views.size(R.id.time, if (narrow) 27f else 34f)
        CELL_TIMES.forEach { views.size(it, if (narrow) 12f else 13.5f) }
        val locale = locale()
        val day = state.next.day
        val date = day.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)).replaceFirstChar { it.titlecase(locale) }
        views.setTextViewText(R.id.date, if (day.hijri.isEmpty()) date else "$date · ${day.hijri}")
        color(R.id.date)
        today()
    }

    private fun locale() = Locale.forLanguageTag(context.getString(R.string.lang))

    /** Les 6 horaires, en bas des widgets de deux lignes. */
    private fun today() {
        views.setTextViewText(R.id.label, context.getString(if (state.next.prayer == "sunrise") R.string.before_sunrise else R.string.before_ezan))
        views.setInt(R.id.strip, "setBackgroundResource", look.strip)
        PRAYERS.forEachIndexed { i, p ->
            cell(views, i, CELL_NAMES[i], CELL_TIMES[i])
            views.setInt(CELLS[i], "setBackgroundResource", if (p == state.next.prayer) look.cell else 0)
        }
    }

    /** Date et heure à gauche, ville et compte à rebours à droite. */
    private fun clock() {
        val free = h - 20 - 48                                       // au-dessus des horaires du jour
        val block = (free - 17 - 2 * Sky.HALO).coerceIn(30f, 58f)
        val y = ((free - 17 - 2 * Sky.HALO - block).coerceAtLeast(0f) / 2 * density).toInt()
        views.setViewPadding(R.id.right, 0, y, 0, y)
        box(126f, block)
        views.setTextViewText(R.id.city, state.city.name)
        views.setViewVisibility(R.id.label, if (block < 46) View.GONE else View.VISIBLE)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, 0f, 0f, 0f, look))
        val date = Instant.ofEpochMilli(state.millis).atZone(ZoneId.systemDefault()).toLocalDate()
        val locale = locale()
        views.setTextViewText(R.id.date, date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale)).replaceFirstChar { it.titlecase(locale) })
        val hijri = state.city.days.find { it.date == date }?.hijriFull.orEmpty()
        views.setTextViewText(R.id.hijri, hijri)
        views.setViewVisibility(R.id.hijri, if (hijri.isEmpty() || h < 148) View.GONE else View.VISIBLE)
        views.size(R.id.clock, ((w - 24 - 134 - 10) / 4.05f).coerceIn(22f, 42f))   // « 23:59:59 » sur la largeur libre
        color(R.id.city, R.id.date, R.id.hijri, R.id.clock)
        today()
    }

    private fun small() {
        next()
        box(w - 20, 36f)
        views.setTextViewText(R.id.city, state.city.name)
        color(R.id.city)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, w - 66, h - 50, 52f, look))
        views.size(R.id.countdown, if (w < 130) 18f else 21f)
        views.setViewVisibility(R.id.city, if (h < 124) View.GONE else View.VISIBLE)
    }

    /** Le contenu garde `content` dp de haut au plus, au milieu : la hauteur d'une ligne change selon le téléphone. Retourne sa hauteur. */
    private fun middle(content: Float, side: Float): Float {
        val inner = h.coerceIn(30f, content)
        val x = (side * density).toInt()
        val y = ((h - inner).coerceAtLeast(0f) / 2 * density).toInt()
        views.setViewPadding(R.id.row, x, y, x, y)
        return inner
    }

    /** Les horaires du jour ; le prochain est remplacé par le bloc, qui avance donc au fil de la journée. */
    private fun day() {
        val inner = middle(64f, 6f)
        val narrow = w < 320
        val block = if (narrow) 96f else 114f   // widget_day_box_narrow.xml, widget_day_box.xml, sans le halo
        val size = ((w - 12 - block - 2 * Sky.HALO) / 5 / 3.1f).coerceIn(9f, 14.5f)   // « 13:02 » tient dans sa case
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, 0f, 0f, 0f, look))
        views.removeAllViews(R.id.row)
        PRAYERS.forEachIndexed { i, p ->
            val next = p == state.next.prayer
            val part = RemoteViews(context.packageName, if (!next) R.layout.widget_day_cell else if (narrow) R.layout.widget_day_box_narrow else R.layout.widget_day_box)
            if (next) {
                box(block, inner - 2 * Sky.HALO, part)
                part.setTextViewText(R.id.prayer, "${state.city.names[p]} ${state.next.time}")
                part.size(R.id.countdown, if (inner < 58) 16f else if (narrow) 17.5f else 21f)
            } else {
                cell(part, i, R.id.name1, R.id.time1, (look.past and 0xFFFFFF) or (0xB8 shl 24))
                part.size(R.id.time1, size)
            }
            views.addView(R.id.row, part)
        }
    }

    private fun line() {
        val inner = middle(58f, 8f)
        val mosque = (h * .8f).coerceAtMost(72f)
        val free = w - 240                                  // entre l'heure et le bloc
        next()
        box(124f, inner - 2 * Sky.HALO)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, 96 + (free - mosque) / 2, h, if (free > mosque + 8) mosque else 0f, look))
        views.size(R.id.time, if (h < 60) 21f else 25f)
    }

    private fun mini() {
        val inner = middle(66f, 5f)
        next()
        box(w - 10 - 2 * Sky.HALO, inner - 20 - 2 * Sky.HALO)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, 0f, 0f, 0f, look))
        views.size(R.id.countdown, if (inner < 56) 14.5f else if (w < 130) 16f else 19f)
    }

    init {
        when (kind) {
            Kind.MEDIUM -> medium()
            Kind.CLOCK -> clock()
            Kind.SMALL -> small()
            Kind.DAY -> day()
            Kind.LINE -> line()
            Kind.MINI -> mini()
        }
    }
}
