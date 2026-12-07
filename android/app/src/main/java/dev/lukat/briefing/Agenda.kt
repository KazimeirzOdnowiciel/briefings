package dev.lukat.briefing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/* The week ahead: "🔜 Coming up" as a calendar, not a list of stories. */

internal fun events(section: Section): List<Item> =
    section.items.filter { it.type == "event" && it.date != null }.sortedWith(compareBy({ it.date }, { it.time ?: "99:99" }))

/** Entries grouped under their day, in order. */
internal fun byDay(section: Section): List<Pair<String, List<Item>>> =
    events(section).groupBy { it.date!! }.toList()

/** "Tomorrow", "Thursday", or "Thu 3 Dec" once it is more than a week out — relative to the edition, not the clock. */
internal fun dayLabel(date: String, edition: String): Pair<String, String> = runCatching {
    val d = LocalDate.parse(date)
    val from = runCatching { LocalDate.parse(edition) }.getOrDefault(LocalDate.now())
    val days = ChronoUnit.DAYS.between(from, d)
    val top = when (days) {
        0L -> "Today"
        1L -> "Tomorrow"
        in 2L..6L -> d.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))
        else -> d.format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH))
    }
    top to d.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
}.getOrDefault(date to "")

/** "Wednesday" -> "Wed"; "Today" and "Tomorrow" stay whole. */
private fun shortDayName(top: String) =
    if (top in setOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")) top.take(3) else top

/** Home: the next few entries under their day, the date set as a numeral like a desk diary. */
@Composable
internal fun AgendaCard(section: Section, edition: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val days = remember(section) { byDay(section) }
    val total = days.sumOf { it.second.size }
    Column(modifier.fillMaxWidth().clickable { onClick() }) {
        SectionHead("Coming up", "next 7 days")
        var shown = 0
        days.forEachIndexed { i, (date, items) ->
            if (shown >= 6) return@forEachIndexed
            val (top, sub) = dayLabel(date, edition)
            if (i > 0) Hairline()
            Row(Modifier.padding(vertical = 9.dp)) {
                Column(Modifier.width(74.dp)) {
                    SmallCaps(shortDayName(top), Accent, 9.5f)
                    Text(sub.substringBefore(" "), color = Ink, fontSize = 22.sp, lineHeight = 24.sp, fontFamily = Display, fontWeight = FontWeight.Medium)
                }
                Column(Modifier.weight(1f).padding(top = 2.dp)) {
                    items.take(6 - shown).forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                            Text(
                                e.text.orEmpty(), color = Ink, fontSize = 14.sp, lineHeight = 19.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                            e.time?.let {
                                Spacer(Modifier.width(8.dp))
                                Text(it, color = Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum, lnum"))
                            }
                        }
                        shown++
                    }
                }
            }
        }
        Hairline()
        Text(
            if (total > shown) "${total - shown} more in the calendar  →" else "The full calendar  →",
            color = Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** The category screen: a diary, one block per day, each entry with its time, why it matters and its link. */
@Composable
internal fun AgendaBoard(section: Section, edition: String) {
    val context = LocalContext.current
    val hue = sectionHue(section.name)
    val days = remember(section) { byDay(section) }
    val notes = remember(section) { section.items.filter { it.type == "note" }.mapNotNull { it.text } }
    LazyColumn(
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize()
    ) {
        if (days.isEmpty()) {
            item { Text("Nothing dated for the week ahead.", color = Dim, modifier = Modifier.padding(24.dp)) }
        }
        items(days, key = { it.first }) { (date, items) ->
            val (top, sub) = dayLabel(date, edition)
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                Row(Modifier.padding(vertical = 14.dp)) {
                    Column(Modifier.width(74.dp)) {
                        SmallCaps(shortDayName(top), hue, 10f)
                        Text(sub.substringBefore(" "), color = Ink, fontSize = 36.sp, lineHeight = 38.sp, fontFamily = Display, fontWeight = FontWeight.Medium)
                        SmallCaps(sub.substringAfter(" "), Dim, 10f)
                    }
                    Column(Modifier.weight(1f).padding(top = 2.dp)) {
                        items.forEachIndexed { i, e ->
                            if (i > 0) Hairline(Modifier.padding(vertical = 10.dp))
                            Column(Modifier.fillMaxWidth().clickable(enabled = e.url != null) { e.url?.let { openUrl(context, it) } }) {
                                Row(verticalAlignment = Alignment.Top) {
                                    Text(
                                        e.text.orEmpty(), color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontFamily = Serif,
                                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                                    )
                                    e.time?.let {
                                        Spacer(Modifier.width(10.dp))
                                        TimeChip(it, hue)
                                    }
                                }
                                e.note?.let {
                                    Spacer(Modifier.height(4.dp))
                                    Text(sentenceCase(it), color = Body, fontSize = 14.sp, lineHeight = 20.sp)
                                }
                            }
                        }
                    }
                }
                Hairline()
            }
        }
        items(notes) { Text(it, color = Dim, fontSize = 13.sp, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(top = 12.dp)) }
    }
}

@Composable
private fun TimeChip(time: String, hue: Color) {
    Text(
        time, color = Ink, fontSize = 17.sp, fontFamily = Display, fontWeight = FontWeight.SemiBold,
        style = TextStyle(fontFeatureSettings = "tnum, lnum"),
        modifier = Modifier.border(1.dp, hue.copy(alpha = 0.6f), RoundedCornerShape(3.dp)).padding(horizontal = 7.dp, vertical = 1.dp)
    )
}
