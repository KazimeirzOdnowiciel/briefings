package dev.lukat.briefing

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * Today, laid out as a front page: the nameplate and dateline, the lead story under a
 * full-width photograph, the market tape, "In short", then an index of the sections, each
 * with its lead headline and a thumbnail. Rules, not boxes, divide it. Tapping an entry
 * opens that category's story deck.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    feed: Feed,
    wide: Boolean,
    offline: Boolean,
    dates: List<String>,
    selected: String,
    read: Set<String>,
    savedCount: Int,
    updateLabel: String?,
    updateError: String?,
    onUpdate: () -> Unit,
    onSelectDate: (String) -> Unit,
    onLatest: () -> Unit,
    onCategory: (String) -> Unit,
    onSearch: () -> Unit,
    onSaved: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
) {
    val news = remember(feed) { feed.sections.filter { kindOf(it) == Kind.News && !isMotorsport(it) } }
    val sport = remember(feed) { feed.sections.filter { kindOf(it) == Kind.Sport || (isMotorsport(it) && readableStories(it).isNotEmpty()) } }
    val agenda = remember(feed) { feed.sections.firstOrNull { kindOf(it) == Kind.Agenda && events(it).isNotEmpty() } }
    val digest = remember(feed) { feed.sections.filter { kindOf(it) == Kind.Digest } }
    val longRead = remember(feed) { feed.sections.firstOrNull { kindOf(it) == Kind.LongRead } }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    // the lead's photo is not repeated as a thumbnail in the index below it
    val hero = remember(feed) { heroPhoto(news) }
    // the market tape from Money, as figures across the page rather than an entry nobody opens
    val tape = remember(feed) {
        news.flatMap { storiesOf(it).filter(::isStatusLine) }.mapNotNull { it.headline }
            .filter { "WIG20" in it || "USD/PLN" in it }
    }
    // live weather belongs to today's edition, not to last week's or a stale offline copy
    val latest = feed.date == java.time.LocalDate.now().toString()
    val weather by produceState<Weather?>(null, latest, refreshing) {
        if (latest && !refreshing) value = fetchWeather() ?: value
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh) {
      BoxWithConstraints {
        // one column on a phone, two on a small tablet or split screen, three on the unfolded inner screen
        val columns = when {
            maxWidth >= 840.dp -> 3
            maxWidth >= 560.dp -> 2
            else -> 1
        }
        val sideBySide = columns >= 3 && digest.isNotEmpty()
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            item(span = full) { TopBar(savedCount, onSearch, onSaved, onLatest) }
            item(span = full) { Dateline(feed.date, weather.takeIf { latest }?.line, offline) }
            if (dates.size > 1) item(span = full) { DateStrip(dates, selected, onSelectDate, onLatest) }
            if (updateLabel != null) item(span = full) { UpdateCard(updateLabel, updateError, onUpdate) }

            if (sideBySide) {
                // unfolded: the lead + market tape take the left, In short and the week ahead run down the right
                item(span = full) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 18.dp)) {
                        Column(Modifier.weight(1.62f)) {
                            Lead(feed, hero, wide, news, read)
                            if (tape.isNotEmpty()) {
                                Spacer(Modifier.height(20.dp))
                                Ticker(tape, sectionHue("Money"), edge = 0.dp, perRow = 3)
                            }
                        }
                        Box(Modifier.padding(horizontal = 24.dp).width(1.dp).fillMaxHeight().background(Line))
                        Column(Modifier.weight(1f)) {
                            CatchUp(digest, feed.title)
                            if (agenda != null) {
                                Spacer(Modifier.height(24.dp))
                                AgendaCard(agenda, feed.date) { onCategory(agenda.name) }
                            }
                        }
                    }
                }
            } else {
                item(span = full) { Lead(feed, hero, wide, news, read, Modifier.padding(top = 16.dp)) }
                if (tape.isNotEmpty()) item(span = full) { Ticker(tape, sectionHue("Money"), edge = 0.dp, modifier = Modifier.padding(top = 20.dp)) }
                if (digest.isNotEmpty()) item(span = full) { CatchUp(digest, feed.title, Modifier.padding(top = 26.dp)) }
            }

            item(span = full) { SectionHead("The sections", "${news.size} today", Modifier.padding(top = 30.dp)) }
            itemsIndexed(news, key = { _, it -> "n-" + it.name }) { _, section ->
                IndexEntry(section, feed.date, read, exclude = hero) { onCategory(section.name) }
            }

            if (agenda != null && !sideBySide) {
                item(span = full) { AgendaCard(agenda, feed.date, Modifier.padding(top = 30.dp)) { onCategory(agenda.name) } }
            }
            if (sport.isNotEmpty()) {
                item(span = full) { SectionHead("Sport", null, Modifier.padding(top = 30.dp)) }
                val spans = rowSpans(sport.size, columns, 1)
                itemsIndexed(sport, key = { _, it -> "s-" + it.name }, span = { i, _ -> GridItemSpan(spans[i]) }) { _, section ->
                    if (isMotorsport(section)) IndexEntry(section, feed.date, read, exclude = hero) { onCategory(section.name) }
                    else SportCard(section) { onCategory(section.name) }
                }
            }
            if (longRead != null && readableStories(longRead).isNotEmpty()) {
                item(span = full) { LongReadCard(longRead, Modifier.padding(top = 30.dp)) { onCategory(longRead.name) } }
            }
            item(span = full) { Colophon() }
        }
      }
    }
}

internal fun heroPhoto(news: List<Section>): String? =
    news.asSequence().flatMap { readableStories(it).asSequence() }.mapNotNull(::photoOf).firstOrNull()

/** Span of the first card so the remaining ones fill whole rows: 9 cards in 2 columns -> 2 (a full-width lead). */
internal fun leadSpan(n: Int, columns: Int): Int {
    val r = n % columns
    return if (r == 0 || n == 0) 1 else columns - r + 1
}

/** Spans for [n] cards that prefer [preferred] columns each; the last row stretches to fill. */
internal fun rowSpans(n: Int, columns: Int, preferred: Int): List<Int> {
    val p = preferred.coerceIn(1, columns)
    val perRow = columns / p
    val full = n - n % perRow
    return List(n) { i ->
        if (i < full) p else {
            val r = n - full
            val base = columns / r
            if (i == n - 1) columns - base * (r - 1) else base
        }
    }
}

/** Under the nameplate: a broadsheet double rule, the date and the weather in small capitals, a hairline. */
@Composable
private fun Dateline(date: String, weather: String?, offline: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        DoubleRule()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            SmallCaps(longDate(date) + " · Warsaw", Ink, 10f, modifier = Modifier.weight(1f))
            when {
                offline -> SmallCaps("Offline copy", Amber, 9.5f)
                weather != null -> Text(weather, color = Dim, fontSize = 11.5.sp, fontFamily = Sans, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
        Hairline()
    }
}

/** Earlier editions as plain words under the dateline; the open one is underlined, an amber dot marks one never opened. */
@Composable
private fun DateStrip(dates: List<String>, selected: String, onSelect: (String) -> Unit, onLatest: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val seen = remember(dates, selected) { Seen.dates(context) }
    Column {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(top = 2.dp)) {
            items(dates, key = { it }) { date ->
                val (dow, day) = shortDay(date)
                val newest = date == dates.first()
                val active = date == selected
                Column(
                    Modifier.clickable { if (newest) onLatest() else onSelect(date) }.padding(top = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (newest) "Today" else "$dow $day",
                            color = if (active) Ink else Dim,
                            fontSize = 13.5.sp,
                            fontFamily = Sans,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                        if (!seen.contains(date)) {
                            Spacer(Modifier.width(4.dp))
                            Box(Modifier.size(5.dp).clip(CircleShape).background(Amber))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.width(if (active) 26.dp else 0.dp).height(2.dp).background(Accent))
                }
            }
        }
        Hairline()
    }
}

@Composable
private fun UpdateCard(label: String, error: String?, onUpdate: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .border(1.dp, Accent, RoundedCornerShape(4.dp))
            .clickable { onUpdate() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text("A new version of the app", color = Ink, fontSize = 15.sp, fontFamily = Serif, fontWeight = FontWeight.SemiBold)
            Text(error ?: "Tap to download and install $label", color = if (error != null) Amber else Body, fontSize = 12.5.sp)
        }
        Text("UPDATE", color = AccentInk, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Accent).padding(horizontal = 12.dp, vertical = 7.dp))
    }
}

/** The lead: a full-width photograph, then the edition's headline set large, then what's in the paper today. */
@Composable
private fun Lead(feed: Feed, hero: String?, wide: Boolean, news: List<Section>, read: Set<String>, modifier: Modifier = Modifier) {
    val total = remember(feed) { news.sumOf { readableStories(it).size } }
    val done = news.sumOf { s -> readableStories(s).count { read.contains(ReadStore.key(feed.date, it)) } }
    val long = (feed.title?.length ?: 0) > 110
    Column(modifier.fillMaxWidth()) {
        if (hero != null) {
            AsyncImage(
                model = hero,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment(0f, -0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (wide) 1.72f else 1.54f)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Panel2)
                    .border(1.dp, Ink.copy(alpha = 0.08f), RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.height(12.dp))
        }
        Kicker("The lead", Accent)
        Spacer(Modifier.height(8.dp))
        Text(
            feed.title ?: "Daily Briefing",
            color = Ink,
            // the edition title is a full sentence; a long one steps down a size instead of running to six lines
            fontSize = if (long) (if (wide) 27.sp else 24.sp) else if (wide) 32.sp else 29.sp,
            lineHeight = if (long) (if (wide) 32.sp else 29.sp) else if (wide) 37.sp else 34.sp,
            fontFamily = Display,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.25).sp
        )
        Spacer(Modifier.height(12.dp))
        val meta = listOfNotNull(
            feed.workout?.let(::compactWorkout),
            if (done == 0) "$total stories" else "$done of $total read",
            feed.readMinutes?.takeIf { done == 0 }?.let { "$it min" },
        ).joinToString("  ·  ")
        Text(meta, color = Dim, fontSize = 12.sp, fontFamily = Sans, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        ReadBar(if (total == 0) 0f else done / total.toFloat(), Accent)
    }
}

/** TL;DR, What changed and Following under one head, switched by clean underlined tabs. */
@Composable
private fun CatchUp(digest: List<Section>, title: String?, modifier: Modifier = Modifier) {
    var tab by remember(digest) { mutableIntStateOf(0) }
    val current = digest.getOrNull(tab) ?: digest.first()
    Column(modifier.fillMaxWidth()) {
        DoubleRule()
        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 10.dp)
        ) {
            digest.forEachIndexed { i, s ->
                val label = when {
                    "tl" in s.name.lowercase() -> "In short"
                    "changed" in s.name.lowercase() -> "What changed"
                    else -> cleanName(s.name)
                }
                val on = i == tab
                Column(
                    Modifier.clickable { tab = i },
                    horizontalAlignment = Alignment.Start
                ) {
                    Text(
                        label,
                        color = if (on) Ink else Dim,
                        fontSize = 14.sp,
                        fontFamily = Sans,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    Box(Modifier.width(if (on) 28.dp else 0.dp).height(2.dp).background(Accent))
                }
            }
        }
        Hairline()
        AnimatedContent(targetState = current, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            contentKey = { it.name }, label = "catchup") { s ->
            Column {
                // the first TL;DR line is usually the lead headline itself; don't print it twice
                s.items.filter { it.type == "story" && it.headline?.trimEnd('.') != title?.trimEnd('.') }.forEachIndexed { i, item ->
                    if (i > 0) Hairline()
                    Row(Modifier.padding(vertical = 12.dp)) {
                        Text(
                            "${i + 1}",
                            color = Accent,
                            fontSize = 26.sp,
                            lineHeight = 28.sp,
                            fontFamily = Display,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(26.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.headline.orEmpty(),
                                color = Ink,
                                fontSize = 16.5.sp,
                                lineHeight = 22.sp,
                                fontFamily = Serif,
                                fontWeight = FontWeight.Medium
                            )
                            item.summary?.let {
                                Spacer(Modifier.height(4.dp))
                                Text(it.replaceFirstChar { c -> c.uppercase() }, color = Body, fontSize = 14.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun pressScale(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, spring(dampingRatio = 0.6f, stiffness = 800f), label = "press")
    return scale
}

/**
 * One entry in the index of sections: its name after a colour tab, the lead headline in Fraunces,
 * the second story in a line below, a square thumbnail on the right and one pip per story read.
 */
@Composable
private fun IndexEntry(section: Section, date: String, read: Set<String>, exclude: String?, onClick: () -> Unit) {
    val hue = sectionHue(section.name)
    val stories = remember(section) { readableStories(section) }
    val photo = remember(section, exclude) { stories.mapNotNull(::photoOf).firstOrNull { it != exclude } }
    val done = stories.count { read.contains(ReadStore.key(date, it)) }
    val source = remember { MutableInteractionSource() }
    val scale = pressScale(source)
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple()) { onClick() }
    ) {
        Row(Modifier.padding(top = 14.dp, bottom = 15.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val allRead = done == stories.size && done > 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(12.dp).height(3.dp).background(hue))
                    Spacer(Modifier.width(7.dp))
                    SmallCaps(cleanName(section.name), if (allRead) Dim else Ink, 10f, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(10.dp))
                    if (allRead) SmallCaps("Done", hue, 9f) else ReadPips(stories.size, done, hue)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stories.firstOrNull()?.headline.orEmpty(),
                    color = if (allRead) Dim else Ink,
                    fontSize = 17.5.sp,
                    lineHeight = 22.sp,
                    fontFamily = Serif,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                stories.getOrNull(1)?.headline?.let {
                    Spacer(Modifier.height(5.dp))
                    Text(it, color = Dim, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (photo != null) {
                Spacer(Modifier.width(14.dp))
                AsyncImage(
                    photo, null, contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(0f, -0.45f),
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(hue.copy(alpha = 0.14f))
                        .border(1.dp, Ink.copy(alpha = 0.08f), RoundedCornerShape(2.dp))
                )
            }
        }
        Hairline()
    }
}

/** Sport preview: the first few results or fixtures, set like the results column of a paper. */
@Composable
private fun SportCard(section: Section, onClick: () -> Unit) {
    val hue = sectionHue(section.name)
    val source = remember { MutableInteractionSource() }
    val scale = pressScale(source)
    val scores = section.items.filter { it.type == "score" }
    val lines = section.items.filter { it.type == "fixture" || it.type == "note" }.mapNotNull { it.text }
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple()) { onClick() }
            .padding(top = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(14.dp).height(3.dp).background(hue))
            Spacer(Modifier.width(8.dp))
            SmallCaps(cleanName(section.name), Ink, 10.5f, modifier = Modifier.weight(1f))
            SmallCaps(if (scores.isNotEmpty()) "${scores.size} results" else "${lines.size} listed", Dim, 10f)
        }
        Spacer(Modifier.height(4.dp))
        // a card spanning the unfolded screen lays its results out two or three across
        BoxWithConstraints {
            val per = (maxWidth / 250.dp).toInt().coerceIn(1, 3)
            val rows = if (scores.isNotEmpty()) 3 else 4
            Column {
                val shown: Int
                if (scores.isNotEmpty()) {
                    scores.take(rows * per).chunked(per).forEachIndexed { r, chunk ->
                        if (r > 0) Hairline()
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            chunk.forEach { Box(Modifier.weight(1f)) { MiniScore(it) } }
                            repeat(per - chunk.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    shown = minOf(scores.size, rows * per)
                } else {
                    lines.take(rows * per).chunked(per).forEach { chunk ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            chunk.forEach { Box(Modifier.weight(1f)) { MiniFixture(it) } }
                            repeat(per - chunk.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    shown = minOf(lines.size, rows * per)
                }
                val more = (if (scores.isNotEmpty()) scores.size else lines.size) - shown
                Spacer(Modifier.height(6.dp))
                Text(
                    if (more > 0) "$more more  →" else "Open  →", color = Dim, fontSize = 12.sp,
                    fontFamily = Sans, fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Hairline()
    }
}

/** A result as two stacked rows, team then score, the winner in full ink: names never get cut to "Griz…". */
@Composable
private fun MiniScore(item: Item) {
    val hs = item.homeScore ?: 0
    val aws = item.awayScore ?: 0
    Column(Modifier.padding(vertical = 8.dp)) {
        TeamRow(item.home.orEmpty(), hs, hs > aws)
        Spacer(Modifier.height(3.dp))
        TeamRow(item.away.orEmpty(), aws, aws > hs)
    }
}

@Composable
private fun TeamRow(name: String, score: Int, won: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            name, color = if (won) Ink else Dim, fontSize = 14.5.sp,
            fontWeight = if (won) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "$score", color = if (won) Ink else Dim, fontSize = 16.sp, fontFamily = Display,
            fontWeight = if (won) FontWeight.Bold else FontWeight.Normal,
            style = TextStyle(fontFeatureSettings = "tnum, lnum")
        )
    }
}

/** "Champions League — Arsenal v Dortmund, Como v AEK, 21:00": the time, the competition, the first match. */
@Composable
private fun MiniFixture(text: String) {
    val f = remember(text) { parseFixture(text) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Text(
            f.time ?: "—", color = if (f.poland) Accent else Ink, fontSize = 17.sp, fontFamily = Display,
            fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum, lnum"),
            modifier = Modifier.width(56.dp)
        )
        Column(Modifier.weight(1f)) {
            val label = listOfNotNull(f.label, f.day).joinToString(" · ")
            if (label.isNotEmpty()) SmallCaps(label, Dim, 9.5f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    f.matches.firstOrNull().orEmpty(),
                    color = if (f.poland) Ink else Body, fontSize = 14.sp, lineHeight = 18.sp,
                    fontWeight = if (f.poland) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                )
                // the count of other matches at this kick-off survives the ellipsis
                if (f.matches.size > 1) {
                    Text(" +${f.matches.size - 1}", color = Dim, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

internal data class Fixture(val label: String?, val matches: List<String>, val time: String?, val day: String?, val poland: Boolean)

/** Splits a Tonight line into competition, one entry per match, the kick-off time and a "(Wednesday)" day note. */
internal fun parseFixture(text: String): Fixture {
    val label = text.substringBefore(" — ", "").trim().takeIf { it.isNotEmpty() && it.length < 40 }
    var body = if (label != null) text.substringAfter(" — ") else text
    val day = Regex("\\((Mon|Tue|Wed|Thu|Fri|Sat|Sun)[a-z]*\\)").find(body)?.groupValues?.get(1)
    body = body.replace(Regex("\\s*\\((Mon|Tue|Wed|Thu|Fri|Sat|Sun)[a-z]*\\)"), "")
    val time = Regex("\\b\\d{1,2}:\\d{2}\\b").find(body)?.value
    body = body.replace(Regex(",?\\s*\\b\\d{1,2}:\\d{2}\\b"), "").replace(Regex("\\s+"), " ").trim().trimEnd(',', ';')
    val parts = body.split(Regex(",\\s+|\\s+and\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
    val matches = if (parts.size > 1 && parts.all { " v " in it || " vs " in it }) parts else listOf(body)
    val poland = Regex("poland|polska", RegexOption.IGNORE_CASE).containsMatchIn(text)
    return Fixture(label, matches, time, day, poland)
}

@Composable
internal fun ScoreLine(item: Item, big: Boolean = false) {
    val hs = item.homeScore ?: 0
    val aws = item.awayScore ?: 0
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = if (big) 6.dp else 3.dp)) {
        Text(
            item.home.orEmpty(),
            color = if (hs > aws) Ink else Dim,
            fontWeight = if (hs > aws) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = if (big) 14.5.sp else 13.5.sp,
            lineHeight = if (big) 18.sp else 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
        Text(
            "$hs – $aws",
            maxLines = 1,
            softWrap = false,
            color = Ink,
            fontSize = if (big) 20.sp else 16.sp,
            fontFamily = Display,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum, lnum"),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .widthIn(min = if (big) 62.dp else 56.dp)
        )
        Text(
            item.away.orEmpty(),
            color = if (aws > hs) Ink else Dim,
            fontWeight = if (aws > hs) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = if (big) 14.5.sp else 13.5.sp,
            lineHeight = if (big) 18.sp else 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** The long read, reversed out of the page like a magazine insert. */
@Composable
private fun LongReadCard(section: Section, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val item = readableStories(section).first()
    val photo = photoOf(item)
    Column(
        modifier
            .fillMaxWidth()
            .background(Ink)
            .clickable { onClick() }
    ) {
        if (photo != null) {
            AsyncImage(photo, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(2.2f).background(Panel3))
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 22.dp)) {
            Kicker("The long read" + (item.source?.let { " · $it" } ?: ""), Bg.copy(alpha = 0.75f), dot = Accent)
            Spacer(Modifier.height(10.dp))
            Text(item.headline.orEmpty(), color = Bg, fontSize = 25.sp, lineHeight = 30.sp, fontFamily = Display,
                fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp)
            item.summary?.let {
                Spacer(Modifier.height(8.dp))
                Text(it.replaceFirstChar { c -> c.uppercase() }, color = Bg.copy(alpha = 0.78f), fontSize = 15.sp, lineHeight = 21.sp,
                    fontFamily = Serif, fontStyle = FontStyle.Italic, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(14.dp))
            SmallCaps("Read essay  →", Accent, 10f)
        }
    }
}

/** The foot of the page. */
@Composable
private fun Colophon() {
    Column(Modifier.fillMaxWidth().padding(top = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        HeavyRule()
        Spacer(Modifier.height(18.dp))
        SunriseMark(20.dp)
        Spacer(Modifier.height(10.dp))
        Text(
            "Written each morning by the briefing pipeline.", color = Dim, fontSize = 14.sp,
            fontFamily = Serif, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        SmallCaps("Pull down to refresh", Faint, 9.5f)
    }
}
