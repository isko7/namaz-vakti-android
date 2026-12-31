package fr.kilinc.namazvakti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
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

/** w et h : taille en dp quand le lanceur ne la donne pas. */
enum class Kind(val type: Class<out NamazWidget>, val layout: Int, val button: Int, val w: Int, val h: Int) {
    MEDIUM(MediumWidget::class.java, R.layout.widget_medium, R.string.widget_medium, 320, 155),
    SMALL(SmallWidget::class.java, R.layout.widget_small, R.string.widget_small, 155, 155),
    DAY(DayWidget::class.java, R.layout.widget_day, R.string.widget_day, 340, 70),      // une ligne : les 6 horaires et le compte à rebours
    LINE(LineWidget::class.java, R.layout.widget_line, R.string.widget_line, 340, 70),  // une ligne : prochain horaire
    MINI(MiniWidget::class.java, R.layout.widget_mini, R.string.widget_mini, 155, 70),  // une ligne, demi-largeur
}

object Widgets {
    private val CELLS = listOf(R.id.cell1, R.id.cell2, R.id.cell3, R.id.cell4, R.id.cell5, R.id.cell6)
    private val CELL_NAMES = listOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4, R.id.name5, R.id.name6)
    private val CELL_TIMES = listOf(R.id.time1, R.id.time2, R.id.time3, R.id.time4, R.id.time5, R.id.time6)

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
                views(context, state, kind, w.toFloat(), h.toFloat())
            }
            views.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0,
                Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(id, views)
        }
    }

    /** Horaires pas encore reçus, ou dépassés après une semaine sans réseau. */
    private fun empty(context: Context) = RemoteViews(context.packageName, R.layout.widget_empty)

    /** w et h : taille du widget en dp. */
    fun views(context: Context, state: Now, kind: Kind, w: Float, h: Float): RemoteViews {
        val views = RemoteViews(context.packageName, kind.layout)
        when (kind) {
            Kind.MEDIUM -> medium(context, views, state, w, h)
            Kind.SMALL -> small(context, views, state, w, h)
            Kind.DAY -> day(context, views, state, w, h)
            Kind.LINE -> line(context, views, state, w, h)
            Kind.MINI -> mini(context, views, state, w, h)
        }
        return views
    }

    private fun density(context: Context) = context.resources.displayMetrics.density
    private fun sharp(context: Context) = density(context).coerceAtMost(2.5f)   // au-delà, l'image pèse sans que cela se voie
    private fun RemoteViews.size(id: Int, dp: Float) = setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp)

    private fun next(views: RemoteViews, state: Now) {
        views.setTextViewText(R.id.prayer, state.city.names[state.next.prayer])
        views.setTextViewText(R.id.time, state.next.time)
    }

    /** Bloc de w × h dp (sans le halo) et son compte à rebours. */
    private fun box(context: Context, views: RemoteViews, state: Now, w: Float, h: Float) {
        views.setImageViewBitmap(R.id.box, Sky.box(state, w, h, density(context)))
        countdown(views, state)
        views.setTextColor(R.id.countdown, Sky.COLORS.getValue(state.level))
    }

    /** Nom et horaire de la case i. past : couleur d'un horaire passé. */
    private fun cell(views: RemoteViews, state: Now, i: Int, name: Int, time: Int, past: Int) {
        val prayer = PRAYERS[i]
        val day = state.next.day
        val color = if (prayer == state.next.prayer) 0xFF1F4F8C.toInt() else if (day.at.getValue(prayer) <= state.now) past else -1
        views.setTextViewText(name, state.city.names[prayer])
        views.setTextViewText(time, day.times[prayer])
        views.setTextColor(name, color)
        views.setTextColor(time, color)
    }

    private fun medium(context: Context, views: RemoteViews, state: Now, w: Float, h: Float) {
        next(views, state)
        box(context, views, state, 136f, 58f)
        views.setTextViewText(R.id.city, state.city.name)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp(context), w - 224, h - 62, 64f))   // entre l'heure et le bloc
        views.setViewVisibility(R.id.header, if (h < 138) View.GONE else View.VISIBLE)
        val narrow = w < 300
        views.size(R.id.time, if (narrow) 27f else 34f)
        CELL_TIMES.forEach { views.size(it, if (narrow) 12f else 13.5f) }
        val locale = Locale.forLanguageTag(context.getString(R.string.lang))
        val day = state.next.day
        val date = day.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)).replaceFirstChar { it.titlecase(locale) }
        views.setTextViewText(R.id.date, if (day.hijri.isEmpty()) date else "$date · ${day.hijri}")
        views.setTextViewText(R.id.label, context.getString(if (state.next.prayer == "sunrise") R.string.before_sunrise else R.string.before_ezan))
        PRAYERS.forEachIndexed { i, p ->
            cell(views, state, i, CELL_NAMES[i], CELL_TIMES[i], 0x9EFFFFFF.toInt())
            views.setInt(CELLS[i], "setBackgroundResource", if (p == state.next.prayer) R.drawable.cell_next else 0)
        }
    }

    private fun small(context: Context, views: RemoteViews, state: Now, w: Float, h: Float) {
        next(views, state)
        box(context, views, state, w - 20, 36f)
        views.setTextViewText(R.id.city, state.city.name)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp(context), w - 66, h - 50, 52f))
        views.size(R.id.countdown, if (w < 130) 18f else 21f)
        views.setViewVisibility(R.id.city, if (h < 124) View.GONE else View.VISIBLE)
    }

    /** Le contenu garde `content` dp de haut au plus, au milieu : la hauteur d'une ligne change selon le téléphone. Retourne sa hauteur. */
    private fun middle(context: Context, views: RemoteViews, h: Float, content: Float, side: Float): Float {
        val inner = h.coerceIn(30f, content)
        val x = (side * density(context)).toInt()
        val y = ((h - inner).coerceAtLeast(0f) / 2 * density(context)).toInt()
        views.setViewPadding(R.id.row, x, y, x, y)
        return inner
    }

    /** Les horaires du jour ; le prochain est remplacé par le bloc, qui avance donc au fil de la journée. */
    private fun day(context: Context, views: RemoteViews, state: Now, w: Float, h: Float) {
        val inner = middle(context, views, h, 64f, 6f)
        val narrow = w < 320
        val block = if (narrow) 96f else 114f   // widget_day_box_narrow.xml, widget_day_box.xml, sans le halo
        val size = ((w - 12 - block - 2 * Sky.HALO) / 5 / 3.1f).coerceIn(9f, 14.5f)   // « 13:02 » tient dans sa case
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp(context), 0f, 0f, 0f))
        views.removeAllViews(R.id.row)
        PRAYERS.forEachIndexed { i, p ->
            val next = p == state.next.prayer
            val part = RemoteViews(context.packageName, if (!next) R.layout.widget_day_cell else if (narrow) R.layout.widget_day_box_narrow else R.layout.widget_day_box)
            if (next) {
                box(context, part, state, block, inner - 2 * Sky.HALO)
                part.setTextViewText(R.id.prayer, "${state.city.names[p]} ${state.next.time}")
                part.size(R.id.countdown, if (inner < 58) 16f else if (narrow) 17.5f else 21f)
            } else {
                cell(part, state, i, R.id.name1, R.id.time1, 0xB8FFFFFF.toInt())
                part.size(R.id.time1, size)
            }
            views.addView(R.id.row, part)
        }
    }

    private fun line(context: Context, views: RemoteViews, state: Now, w: Float, h: Float) {
        val inner = middle(context, views, h, 58f, 8f)
        val mosque = (h * .8f).coerceAtMost(72f)
        val free = w - 240                                  // entre l'heure et le bloc
        next(views, state)
        box(context, views, state, 124f, inner - 2 * Sky.HALO)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp(context), 96 + (free - mosque) / 2, h, if (free > mosque + 8) mosque else 0f))
        views.size(R.id.time, if (h < 60) 21f else 25f)
    }

    private fun mini(context: Context, views: RemoteViews, state: Now, w: Float, h: Float) {
        val inner = middle(context, views, h, 66f, 5f)
        next(views, state)
        box(context, views, state, w - 10 - 2 * Sky.HALO, inner - 20 - 2 * Sky.HALO)
        views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp(context), 0f, 0f, 0f))
        views.size(R.id.countdown, if (inner < 56) 14.5f else if (w < 130) 16f else 19f)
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
