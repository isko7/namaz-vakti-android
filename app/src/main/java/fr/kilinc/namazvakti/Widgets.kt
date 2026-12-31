package fr.kilinc.namazvakti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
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

/** Élément d'un widget dont la taille se règle, en % (0 : la mosquée disparaît). */
enum class Part(val label: Int, val min: Int, val max: Int) {
    DATE(R.string.part_date, 50, 150), HOUR(R.string.part_hour, 50, 150), NEXT(R.string.part_next, 50, 150),
    TIMER(R.string.part_timer, 70, 150), ROW(R.string.part_row, 50, 150), MOSQUE(R.string.part_mosque, 0, 200)
}

/** w et h : taille en dp quand le lanceur ne la donne pas. sizes : éléments réglables et taille de départ. */
enum class Kind(val type: Class<out NamazWidget>, val layout: Int, val button: Int, val label: Int, val w: Int, val h: Int, val sizes: Map<Part, Int>) {
    MEDIUM(MediumWidget::class.java, R.layout.widget_medium, R.string.widget_medium, R.string.widget_medium_name, 320, 155, sizes(Part.DATE, Part.NEXT, Part.TIMER, Part.ROW)),
    CLOCK(ClockWidget::class.java, R.layout.widget_clock, R.string.widget_clock, R.string.widget_clock_name, 320, 155, sizes(Part.DATE, Part.HOUR, Part.TIMER, Part.ROW)),
    SMALL(SmallWidget::class.java, R.layout.widget_small, R.string.widget_small, R.string.widget_small_name, 155, 155, sizes(Part.NEXT, Part.TIMER)),
    DAY(DayWidget::class.java, R.layout.widget_day, R.string.widget_day, R.string.widget_day_name, 340, 70, sizes(Part.TIMER, Part.ROW, mosque = 0)),   // une ligne
    LINE(LineWidget::class.java, R.layout.widget_line, R.string.widget_line, R.string.widget_line_name, 340, 70, sizes(Part.NEXT, Part.TIMER)),           // une ligne
    MINI(MiniWidget::class.java, R.layout.widget_mini, R.string.widget_mini, R.string.widget_mini_name, 155, 70, sizes(Part.NEXT, Part.TIMER, mosque = 0));   // une ligne, demi-largeur

    fun partLabel(part: Part) = when {
        this == CLOCK && part == Part.TIMER -> R.string.part_city_timer
        this == MEDIUM && part == Part.DATE -> R.string.part_city_date
        this == SMALL && part == Part.NEXT -> R.string.part_city_next
        else -> part.label
    }
}

private fun sizes(vararg parts: Part, mosque: Int = 100) = parts.associateWith { 100 } + (Part.MOSQUE to mosque)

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
                views(context, state, kind, w.toFloat(), h.toFloat(), store.look, store.opacity, store.sizes(kind))
            }
            if (kind == Kind.CLOCK && state != null) views.setOnClickPendingIntent(R.id.left, alarms(context))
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
    fun views(context: Context, state: Now, kind: Kind, w: Float, h: Float, look: Look = Look.SKY, opacity: Int = 100, sizes: Map<Part, Int> = kind.sizes): RemoteViews =
        Drawing(context, state, kind, w, h, look, sizes).views.apply {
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

private const val LINE_HEIGHT = 1.19f   // hauteur d'une ligne de texte, pour une taille de 1
private const val DIGITS = 4.05f        // largeur de « 23:59:59 » en gras
private const val TIME = 2.8f           // largeur de « 23:59 » en gras

/**
 * Dessin d'un widget. Chaque élément a sa taille de départ, multipliée par le réglage. Quand la place manque, ceux qui se la partagent
 * rétrécissent ensemble : agrandir l'un réduit donc ses voisins, et rien n'est coupé.
 */
private class Drawing(private val context: Context, private val state: Now, kind: Kind, private val w: Float, private val h: Float, private val look: Look, sizes: Map<Part, Int>) {
    val views = RemoteViews(context.packageName, kind.layout)
    private val date = (sizes[Part.DATE] ?: 100) / 100f
    private val hour = (sizes[Part.HOUR] ?: 100) / 100f
    private val next = (sizes[Part.NEXT] ?: 100) / 100f
    private val timer = (sizes[Part.TIMER] ?: 100) / 100f
    private val row = (sizes[Part.ROW] ?: 100) / 100f
    private val mosque = (sizes[Part.MOSQUE] ?: 0) / 100f
    private val density = context.resources.displayMetrics.density
    private val paint = Paint()

    private fun RemoteViews.size(id: Int, dp: Float) = setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp)
    private fun color(vararg ids: Int) = ids.forEach { views.setTextColor(it, look.text) }

    /** Taille du texte : celle voulue, ou moins pour tenir en largeur. */
    private fun fit(text: String, width: Float, wanted: Float, bold: Boolean = false): Float {
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textSize = 100f
        return minOf(wanted, width * 97f / paint.measureText(text).coerceAtLeast(1f))
    }

    private fun prayer(name: Float, time: Float, width: Float) {
        val text = state.city.names.getValue(state.next.prayer)
        views.setTextViewText(R.id.prayer, text)
        views.setTextViewText(R.id.time, state.next.time)
        views.size(R.id.prayer, fit(text, width, name))
        views.size(R.id.time, time)
        color(R.id.prayer, R.id.time)
    }

    private fun city(size: Float, width: Float) {
        views.setTextViewText(R.id.city, state.city.name)
        views.size(R.id.city, fit(state.city.name, width, size, true))
        color(R.id.city)
    }

    /** Bloc de w × h dp, halo compris, et son compte à rebours. */
    private fun box(w: Float, h: Float, digits: Float, views: RemoteViews = this.views) {
        val box = Sky.box(state, w - 2 * Sky.HALO, h - 2 * Sky.HALO, density, look)
        box.density = context.resources.displayMetrics.densityDpi   // l'image donne sa taille au bloc
        views.setImageViewBitmap(R.id.box, box)
        Widgets.countdown(views, state)
        views.setTextColor(R.id.countdown, Sky.COLORS.getValue(state.level))
        views.size(R.id.countdown, digits.coerceAtMost((w - 20) / DIGITS))
    }

    private fun label(size: Float, width: Float) {
        val text = context.getString(if (state.next.prayer == "sunrise") R.string.before_sunrise else R.string.before_ezan)
        views.setTextViewText(R.id.label, text)
        views.size(R.id.label, fit(text, width, size))
    }

    /** Ciel et mosquée. center : son milieu, foot : son pied. */
    private fun sky(center: Float, foot: Float, width: Float) {
        val sharp = density.coerceAtMost(2.5f)   // au-delà, l'image pèse sans que cela se voie
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, center - width * mosque / 2, foot, width * mosque, look))
    }

    /** Nom et horaire de la case i. past : couleur d'un horaire passé. */
    private fun cell(views: RemoteViews, i: Int, name: Int, time: Int, size: Float, width: Float, past: Int = look.past) {
        val prayer = PRAYERS[i]
        val day = state.next.day
        val text = state.city.names.getValue(prayer)
        val color = if (prayer == state.next.prayer) look.next else if (day.at.getValue(prayer) <= state.now) past else look.text
        views.setTextViewText(name, text)
        views.setTextViewText(time, day.times[prayer])
        views.size(name, fit(text, width, size * .815f))
        views.size(time, size.coerceAtMost(width / TIME))
        views.setTextColor(name, color)
        views.setTextColor(time, color)
    }

    /** Les 6 horaires, en bas des widgets de deux lignes. */
    private fun today(scale: Float) {
        views.setInt(R.id.strip, "setBackgroundResource", look.strip)
        PRAYERS.forEachIndexed { i, p ->
            cell(views, i, CELL_NAMES[i], CELL_TIMES[i], 13.5f * scale, (w - 32) / 6 - 1)
            views.setInt(CELLS[i], "setBackgroundResource", if (p == state.next.prayer) look.cell else 0)
        }
    }

    private fun locale() = Locale.forLanguageTag(context.getString(R.string.lang))
    private fun todayHeight(scale: Float) = 16 + 24.5f * LINE_HEIGHT * scale

    /** Réduction commune pour que `needs` tienne dans `room`, dont `fixed` de marges. */
    private fun shrink(room: Float, needs: Float, fixed: Float = 0f) = ((room - fixed) / (needs - fixed)).coerceAtMost(1f)

    private fun medium() {
        val f = shrink(w - 28, 34 * TIME * next + 8 + 144 * timer)
        val top = maxOf(66 * timer, 49 * LINE_HEIGHT * next) * f
        val g = shrink(h - 22, 13 * LINE_HEIGHT * date + top + todayHeight(row), 16f)
        val n = next * f * g
        val t = timer * f * g
        prayer(15 * n, 34 * n, w - 36 - 144 * t)
        box(144 * t, 66 * t, 27 * t)
        label(11.5f * t, 144 * t - 20)
        val locale = locale()
        val day = state.next.day
        val short = day.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)).replaceFirstChar { it.titlecase(locale) }
        val text = if (day.hijri.isEmpty()) short else "$short · ${day.hijri}"
        views.setTextViewText(R.id.date, text)
        val header = fit("${state.city.name}  $text", w - 34, 13 * date * g, true)
        views.size(R.id.date, header)
        city(header, w)
        color(R.id.date)
        today(row * g)
        sky((16 + 34 * TIME * n + w - 12 - 144 * t) / 2, h - 12 - todayHeight(row * g), 64f)
    }

    /** Date et heure à gauche, ville et compte à rebours à droite. */
    private fun clock() {
        val today = Instant.ofEpochMilli(state.millis).atZone(ZoneId.systemDefault()).toLocalDate()
        val hijri = state.city.days.find { it.date == today }?.hijriFull.orEmpty()
        val f = shrink(w - 34, 42 * DIGITS * hour + 134 * timer)
        val dates = (if (hijri.isEmpty()) 14f else 25.5f) * LINE_HEIGHT * date
        val top = maxOf(dates + 42 * LINE_HEIGHT * hour * f, (66 + 13.5f * LINE_HEIGHT) * timer * f)
        val g = shrink(h - 22, top + todayHeight(row), 16f)
        val t = timer * f * g
        val c = 42 * hour * f * g
        val left = w - 34 - 134 * t
        box(134 * t, 66 * t, 25 * t)
        label(11.5f * t, 134 * t - 20)
        city(13.5f * t, 134 * t)
        val locale = locale()
        val text = today.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale)).replaceFirstChar { it.titlecase(locale) }
        views.setTextViewText(R.id.date, text)
        val size = fit(text, left, 14 * date * g, true)
        views.size(R.id.date, size)
        val end = 16 + paint.measureText(text) * size / 100   // mesuré en gras, à 100
        views.setTextViewText(R.id.hijri, hijri)
        views.size(R.id.hijri, fit(hijri, left, 11.5f * date * g))
        views.setViewVisibility(R.id.hijri, if (hijri.isEmpty()) View.GONE else View.VISIBLE)
        views.size(R.id.clock, c)
        color(R.id.date, R.id.hijri, R.id.clock)
        today(row * g)
        // Mosquée : dans l'espace libre à droite de la date, posée sur les chiffres de l'heure.
        val free = h - 22 - todayHeight(row * g)
        sky((end + w - 12 - 134 * t) / 2, 10 + (free + dates * g - c * LINE_HEIGHT) / 2 + c * .2f, 46f)
    }

    private fun small() {
        val g = shrink(h - 14, 55 * LINE_HEIGHT * next + 44 * timer)
        val n = next * g
        val t = timer * g
        prayer(15 * n, (28 * n).coerceAtMost((w - 26) / TIME), w - 26)
        city(12 * n, w - 26)
        box((w - 12) * timer.coerceAtMost(1f), 44 * t, 21 * t)
        sky(w - 14 - 26 * mosque, h - 8 - 44 * t, 52f)
    }

    /** Les horaires du jour ; le prochain est remplacé par le bloc, qui avance donc au fil de la journée. */
    private fun day() {
        val f = shrink(w - 12, 122 * timer + 5 * 41 * row)
        val t = timer * f * shrink(h - 4, 64 * timer * f)
        val width = (w - 12 - 122 * t) / 5 - 2
        views.removeAllViews(R.id.row)
        PRAYERS.forEachIndexed { i, p ->
            val next = p == state.next.prayer
            val part = RemoteViews(context.packageName, if (next) R.layout.widget_day_box else R.layout.widget_day_cell)
            if (next) {
                val text = "${state.city.names[p]} ${state.next.time}"
                box(122 * t, 64 * t, 21 * t, part)
                part.setTextViewText(R.id.prayer, text)
                part.size(R.id.prayer, fit(text, 122 * t - 22, 12.5f * t, true))
            } else cell(part, i, R.id.name1, R.id.time1, 13.5f * row * f, width, (look.past and 0xFFFFFF) or (0xB8 shl 24))
            views.addView(R.id.row, part)
        }
        sky(w / 2, h, 64f)
    }

    private fun line() {
        val f = shrink(w - 28, 25 * TIME * next + 132 * timer) * shrink(h - 4, maxOf(39 * LINE_HEIGHT * next, 58 * timer))
        val n = next * f
        val t = timer * f
        prayer(14 * n, 25 * n, w - 28 - 132 * t)
        box(132 * t, 58 * t, 23 * t)
        sky((16 + 25 * TIME * n + w - 8 - 132 * t) / 2, h, (h * .8f).coerceAtMost(72f))
    }

    private fun mini() {
        val g = shrink(h - 4, 17 * next + 48 * timer)
        val text = state.city.names.getValue(state.next.prayer)
        val size = fit("$text  ${state.next.time}", w - 28, 14 * next * g, true)
        prayer(size, size, w)
        box((w - 10) * timer.coerceAtMost(1f), 48 * timer * g, 19.5f * timer * g)
        sky(w / 2, h, 60f)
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
