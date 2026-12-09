package dev.lukat.briefing

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.unit.ColorProvider as GlanceColor
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// The broadsheet palette from Theme.kt (newsprint by day, ink-black by night). Glance resolves
// day/night pairs itself, so it can't read Palette's state getters and keeps its own copies.
private val WPaper = ColorProvider(Color(0xFFF3EEE4), Color(0xFF181613))
private val WInk = ColorProvider(Color(0xFF14120F), Color(0xFFF1EADD))
private val WBody = ColorProvider(Color(0xFF3F3B34), Color(0xFFCFC7B8))
private val WDim = ColorProvider(Color(0xFF746D61), Color(0xFF968E80))
private val WLine = ColorProvider(Color(0xFFD9D0BF), Color(0xFF2A2621))
private val WAccent = ColorProvider(Color(0xFFC2410C), Color(0xFFFF7A45))

/**
 * Home-screen widget as a folded front page: nameplate and date over a heavy rule, the lead
 * headline in serif, an index of sections (small-caps label in the section's colour, its lead
 * headline), and on a tall widget the next kick-offs from Tonight. Each size gets its own layout.
 */
class BriefingWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            DpSize(120.dp, 60.dp),    // 2x1: date and headline
            DpSize(180.dp, 110.dp),   // 2x2
            DpSize(250.dp, 110.dp),   // 4x2: headline and index
            DpSize(250.dp, 220.dp),   // 4x4: plus Tonight
        )
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val feed = FeedStore.cached(context)
        val unseen = feed != null && !Seen.isSeen(context, feed.date)
        provideContent { WidgetFront(feed, unseen, context) }
    }

    companion object {
        /** Swapped in tests, so Tonight can be drawn for a past edition. */
        internal var clock: () -> LocalDateTime = { LocalDateTime.now() }

        /** "🐉 World of Warcraft Forever" -> "WOW", "🇵🇱 Polska" -> "POLSKA": short enough for the label column. */
        internal fun shortName(name: String): String {
            val clean = cleanName(name)
            return when {
                "warcraft" in clean.lowercase() -> "WOW"
                clean.length > 9 -> clean.substringBefore(" ").uppercase().take(9)
                else -> clean.uppercase()
            }
        }

        /** "2026-11-24" -> "TUESDAY 24 NOV", or "TUE 24" when short */
        internal fun widgetDate(iso: String, short: Boolean = false): String = runCatching {
            LocalDate.parse(iso).format(DateTimeFormatter.ofPattern(if (short) "EEE d" else "EEEE d MMM", Locale.ENGLISH)).uppercase()
        }.getOrDefault(iso)

        /**
         * Tonight's kick-offs that are still to come, at most three, Polish ones first. Only for the
         * edition of the day (the window runs to 07:00 the next morning), and a fixture drops off
         * once it has kicked off, since the widget refreshes every half hour.
         */
        internal fun upcoming(feed: Feed, now: LocalDateTime): List<Fixture> {
            val day = runCatching { LocalDate.parse(feed.date) }.getOrNull() ?: return emptyList()
            if (now.isBefore(day.atStartOfDay()) || !now.isBefore(day.plusDays(1).atTime(7, 0))) return emptyList()
            val section = feed.sections.firstOrNull { it.kind == "fixtures" && "tonight" in it.name.lowercase() } ?: return emptyList()
            val ahead = section.items.mapNotNull { it.text }.map(::parseFixture).filter { f ->
                val t = f.time?.let { runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull() } ?: return@filter false
                // after midnight the line carries the weekday, and the time belongs to the next day
                val kick = if (f.day != null || t.isBefore(LocalTime.of(7, 0))) day.plusDays(1).atTime(t) else day.atTime(t)
                kick.isAfter(now)
            }
            return (ahead.filter { it.poland } + ahead.filterNot { it.poland }).take(3).sortedBy { f ->
                val t = f.time.orEmpty().padStart(5, '0')
                if (f.day != null || t < "07:00") "1$t" else "0$t"
            }
        }
    }
}

/* ---------- the front page itself, top level so the screenshot test can compose it ---------- */

@Composable
internal fun WidgetFront(feed: Feed?, unseen: Boolean, context: Context) {
    val size = LocalSize.current
    val compact = size.width < 200.dp || size.height < 100.dp
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(WPaper)
            .cornerRadius(18.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
    ) {
        // Glance keeps only the first ten children of a Row or Column and drops the rest without a
        // word, so the page is built from a few blocks, each well under that
        Column(modifier = GlanceModifier.fillMaxWidth()) {
            Nameplate(feed?.date, unseen, narrow = size.width < 200.dp)
            Rule(WInk, 2)
            Spacer(GlanceModifier.height(7.dp))
            if (feed == null) {
                Text("Open Briefing once to load today's edition", style = TextStyle(color = WDim, fontSize = 13.sp))
            } else {
                Text(
                    feed.title ?: "Briefing",
                    style = TextStyle(color = WInk, fontSize = if (compact) 14.sp else 17.sp, fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Serif),
                    maxLines = if (compact) (if (size.height >= 140.dp) 4 else 3) else if (size.height >= 260.dp) 3 else 2
                )
            }
        }
        if (feed == null) return@Column
        if (compact) {
            if (size.height >= 140.dp) {
                Spacer(GlanceModifier.defaultWeight())
                Footer(feed, narrow = true)
            }
            return@Column
        }

        val now = BriefingWidget.clock()
        val tonight = if (size.height >= 200.dp) BriefingWidget.upcoming(feed, now) else emptyList()
        // measured on the screenshots: header 89 dp with a two-line headline (+21 for a third), footer
        // and padding 30, Tonight 25 + 20 a line; an index row is 24 dp, and it gets what is left
        val header = if (size.height >= 260.dp) 110f else 89f
        val reserved = header + 30f + (if (tonight.isNotEmpty()) 25f + 20f * tonight.size else 0f)
        val room = ((size.height.value - reserved) / 24f).toInt().coerceIn(1, 9)
        Column(modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp)) {
            Rule(WLine, 1)
            index(feed).take(room).forEach { (section, headline) -> IndexRow(section, headline) }
        }

        if (tonight.isNotEmpty()) {
            Column(modifier = GlanceModifier.fillMaxWidth().padding(top = 9.dp)) {
                Label("TONIGHT", ColorProvider(sectionHue("tonight"), sectionHue("tonight")))
                tonight.forEach { FixtureRow(it) }
            }
        }

        Spacer(GlanceModifier.defaultWeight())
        Footer(feed, narrow = false)
    }
}

/** Today's session on the left, the reading time on the right (dropped when narrow). */
@Composable
private fun Footer(feed: Feed, narrow: Boolean) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            feed.workout?.let { compactWorkout(it) } ?: "",
            style = TextStyle(color = WAccent, fontSize = 11.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight()
        )
        if (!narrow) feed.readMinutes?.let {
            Text("$it MIN READ", style = TextStyle(color = WDim, fontSize = 9.5.sp, fontWeight = FontWeight.Bold))
        }
    }
}

@Composable
private fun Nameplate(date: String?, unseen: Boolean, narrow: Boolean) {
    Row(modifier = GlanceModifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Briefing",
            style = TextStyle(color = WInk, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
        )
        if (unseen) {
            // a vermilion "NEW" in the nameplate, like a late-edition stamp, not a pill
            Text(if (narrow) " ●" else "  ● NEW", style = TextStyle(color = WAccent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold))
        }
        Spacer(GlanceModifier.defaultWeight())
        Text(
            date?.let { BriefingWidget.widgetDate(it, short = narrow) }.orEmpty(),
            style = TextStyle(color = WDim, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
        )
    }
}

@Composable
private fun Rule(color: GlanceColor, thickness: Int) {
    Box(GlanceModifier.fillMaxWidth().height(thickness.dp).background(color)) {}
}

@Composable
private fun Label(text: String, color: GlanceColor, width: Int? = null) {
    val modifier = if (width != null) GlanceModifier.width(width.dp) else GlanceModifier
    Text(text, style = TextStyle(color = color, fontSize = 9.5.sp, fontWeight = FontWeight.Bold), maxLines = 1, modifier = modifier)
}

@Composable
private fun IndexRow(section: Section, headline: String) {
    val hue = sectionHue(section.name)
    Column {
        Row(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(BriefingWidget.shortName(section.name), ColorProvider(hue, hue), width = 62)
            Text(headline, style = TextStyle(color = WBody, fontSize = 12.5.sp), maxLines = 1)
        }
        Rule(WLine, 1)
    }
}

@Composable
private fun FixtureRow(f: Fixture) {
    Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            f.time.orEmpty(),
            style = TextStyle(color = WInk, fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.width(44.dp)
        )
        // "Tottenham v Arsenal; Bundesliga — Elversberg v VfB Stuttgart" is three kick-offs at one time:
        // the first is named, the rest counted
        val all = f.matches.flatMap { it.split(";") }.map { it.substringAfter(" — ").trim() }.filter { it.isNotEmpty() }
        val more = if (all.size > 1) " +${all.size - 1}" else ""
        Text(
            listOfNotNull(f.label, all.firstOrNull()).joinToString(" · ") + more,
            style = TextStyle(color = if (f.poland) WInk else WBody, fontSize = 12.5.sp,
                fontWeight = if (f.poland) FontWeight.Bold else FontWeight.Normal),
            maxLines = 1
        )
    }
}

/** The lead story of each news section, skipping one that only repeats the edition title. */
private fun index(feed: Feed): List<Pair<Section, String>> =
    feed.sections
        .filter { kindOf(it) == Kind.News }
        .mapNotNull { section ->
            readableStories(section).firstOrNull { !it.headline.isNullOrBlank() }?.let { section to it.headline!! }
        }
        .filterNot { (_, h) -> feed.title?.let { repeats(h, it) } ?: false }

/** "Iran says three tankers caught fire…" is the title again in other words: most of its words are in it. */
private fun repeats(headline: String, title: String): Boolean {
    fun words(s: String) = Regex("[\\p{L}\\p{N}]{4,}").findAll(s.lowercase()).map { it.value.take(5) }.toSet()
    val h = words(headline)
    return h.isNotEmpty() && h.count { it in words(title) } * 2 >= h.size
}

class BriefingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BriefingWidget()
}
