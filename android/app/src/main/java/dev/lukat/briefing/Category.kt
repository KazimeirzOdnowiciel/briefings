package dev.lukat.briefing

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * One category at a time, like turning to a section of the paper. A strip of section names
 * switches between them; news is a deck of story pages you swipe through, sport a results column.
 */
@Composable
internal fun CategoryScreen(
    feed: Feed,
    name: String,
    wide: Boolean,
    read: Set<String>,
    onSwitch: (String) -> Unit,
    onBack: () -> Unit,
    onOpen: (Item, String) -> Unit,
) {
    val browsable = remember(feed) { feed.sections.filter { kindOf(it) != Kind.Digest } }
    val section = browsable.firstOrNull { it.name == name } ?: browsable.firstOrNull() ?: return
    val index = browsable.indexOf(section)
    val hue = sectionHue(section.name)

    Column(Modifier.fillMaxSize()) {
        // header: back, the section's place in the paper, its name set large over a rule with its colour
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, end = 18.dp, top = 6.dp)) {
            RoundIcon(onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(4.dp))
            SmallCaps("Section ${index + 1} of ${browsable.size} · ${longDate(feed.date)}", Dim, 10f, modifier = Modifier.weight(1f))
        }
        Column(Modifier.padding(horizontal = 18.dp)) {
            AnimatedContent(
                targetState = section.name,
                transitionSpec = { (fadeIn(tween(200)) + slideInHorizontally { it / 10 }) togetherWith fadeOut(tween(120)) },
                label = "catTitle"
            ) { n ->
                Text(
                    cleanName(n),
                    color = Ink, fontSize = 36.sp, lineHeight = 42.sp, fontFamily = Display, fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.8).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                )
            }
            DoubleRule(tab = hue)
        }
        CategoryStrip(browsable, section.name, onSwitch)
        Hairline(Modifier.padding(horizontal = 18.dp))
        // sport sections carry standings and leaders: tabs beside the results
        val tabs = remember(section) {
            tabsOf(section, if (kindOf(section) == Kind.Sport) (if (section.kind == "fixtures") "Schedule" else "Results") else "News")
        }
        var tab by remember(section.name) { mutableIntStateOf(0) }
        Spacer(Modifier.height(12.dp))
        if (tabs.size > 1) {
            SectionTabs(tabs, tab, hue) { tab = it }
            Spacer(Modifier.height(10.dp))
        }

        AnimatedContent(
            targetState = section to tab,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
            contentKey = { (s, t) -> s.name + t },
            label = "catBody",
            modifier = Modifier.weight(1f)
        ) { (s, t) ->
            val shown = tabsOf(s, "").getOrNull(t)
            when {
                t > 0 && shown != null -> TablesBoard(s.tables.filter { it.tab == shown }, sectionHue(s.name))
                kindOf(s) == Kind.Sport -> SportBoard(s)
                kindOf(s) == Kind.Agenda -> AgendaBoard(s, feed.date)
                else -> StoryDeck(s, feed.date, wide, read, onOpen)
            }
        }
    }
}

/** The other sections as words along a line; the open one is in ink and underlined in its colour. */
@Composable
private fun CategoryStrip(sections: List<Section>, current: String, onSwitch: (String) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val state = rememberLazyListState()
    val at = sections.indexOfFirst { it.name == current }.coerceAtLeast(0)
    LaunchedEffect(current) { state.animateScrollToItem((at - 1).coerceAtLeast(0)) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        itemsIndexed(sections, key = { _, s -> s.name }) { _, s ->
            val on = s.name == current
            val hue = sectionHue(s.name)
            Column(
                Modifier.clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSwitch(s.name)
                },
                horizontalAlignment = Alignment.Start
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 10.dp)) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (on) hue else hue.copy(alpha = 0.45f))
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(cleanName(s.name), color = if (on) Ink else Dim, fontSize = 13.5.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
                Box(Modifier.fillMaxWidth().height(2.5.dp).background(if (on) hue else Color.Transparent))
            }
        }
    }
}

/* ---------------- news: a deck of pages ---------------- */

@Composable
private fun StoryDeck(section: Section, date: String, wide: Boolean, read: Set<String>, onOpen: (Item, String) -> Unit) {
    val context = LocalContext.current
    val hue = sectionHue(section.name)
    val status = remember(section) { storiesOf(section).filter(::isStatusLine) }
    val stories = remember(section) { readableStories(section) }
    val pager = rememberPagerState { stories.size }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        if (status.isNotEmpty()) {
            Ticker(status.mapNotNull { it.headline }, hue, perRow = if (wide) 6 else 3)
            Spacer(Modifier.height(12.dp))
        }
        if (stories.isEmpty()) {
            Text("Nothing in this section today.", color = Dim, modifier = Modifier.padding(24.dp))
            return@Column
        }
        HorizontalPager(
            state = pager,
            pageSize = if (wide) PageSize.Fixed(430.dp) else PageSize.Fill,
            contentPadding = PaddingValues(horizontal = if (wide) 24.dp else 16.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.weight(1f)
        ) { page ->
            val item = stories[page]
            StoryCard(
                item = item,
                number = page + 1,
                hue = hue,
                section = section.name,
                isRead = read.contains(ReadStore.key(date, item)),
                next = stories.getOrNull(page + 1),
                onNext = { scope.launch { pager.animateScrollToPage(page + 1) } },
                onOpen = {
                    if (!item.body.isNullOrBlank()) onOpen(item, section.name)
                    else item.url?.let {
                        ReadStore.mark(context, date, item)
                        openUrl(context, it)
                    }
                },
                onOriginal = item.url?.let { url -> { ReadStore.mark(context, date, item); openUrl(context, url) } }
            )
        }
        // position: "02 / 05" and one segment per story, read ones in a paler colour
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp)
        ) {
            Text(
                buildAnnotatedString {
                    append("%02d".format(pager.currentPage + 1))
                    withStyle(SpanStyle(color = Faint)) { append(" / %02d".format(stories.size)) }
                },
                color = Ink, fontSize = 15.sp, fontFamily = Display, fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum, lnum")
            )
            Spacer(Modifier.width(14.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                stories.forEachIndexed { i, item ->
                    val active = i == pager.currentPage
                    val done = read.contains(ReadStore.key(date, item))
                    val h by animateDpAsState(if (active) 4.dp else 2.dp, spring(dampingRatio = 0.7f, stiffness = 700f), label = "seg")
                    Box(
                        Modifier
                            .weight(1f)
                            .height(h)
                            .background(if (active) hue else if (done) hue.copy(alpha = 0.4f) else Line)
                            .clickable { scope.launch { pager.animateScrollToPage(i) } }
                    )
                }
            }
        }
    }
}

/** Market tape or a version line, wrapped cleanly across rows so no figure is clipped mid-character.
 *  Uses plain Row/Column (no BoxWithConstraints) so it works inside IntrinsicSize.Min on unfolded home. */
@Composable
internal fun Ticker(lines: List<String>, hue: Color, edge: Dp = 18.dp, perRow: Int = 3, modifier: Modifier = Modifier) {
    val parts = remember(lines) { lines.flatMap { it.split(" · ") }.map { it.trim() }.filter { it.isNotEmpty() } }
    val cols = perRow.coerceIn(1, parts.size.coerceAtLeast(1))
    val rows = parts.chunked(cols)
    Column(modifier.fillMaxWidth().padding(horizontal = edge)) {
        Hairline(color = Ink.copy(alpha = 0.55f))
        rows.forEachIndexed { ri, chunk ->
            if (ri > 0) Hairline(color = Line.copy(alpha = 0.8f))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                chunk.forEachIndexed { ci, p ->
                    if (ci > 0) Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 8.dp).background(Line))
                    val m = Regex("^(.*?)\\s+(\\$?[\\d.,]+.*)$").find(p)
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(start = if (ci == 0) 0.dp else 10.dp, end = if (ci == chunk.lastIndex) 0.dp else 8.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        if (m != null) {
                            SmallCaps(m.groupValues[1], Dim, 9f)
                            Spacer(Modifier.height(1.dp))
                            val value = m.groupValues[2]
                            val change = Regex("\\(([+\\-−][\\d.]+%)\\)").find(value)?.groupValues?.get(1)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    value.substringBefore(" (").trim(),
                                    color = Ink, fontSize = 15.sp, fontFamily = Display, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum, lnum")
                                )
                                if (change != null) {
                                    val upward = change.startsWith("+")
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        (if (upward) "▲" else "▼") + change.trimStart('+', '-', '−'),
                                        color = if (upward) Up else Down, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum, lnum"),
                                        modifier = Modifier.padding(bottom = 1.dp)
                                    )
                                }
                            }
                        } else {
                            Text(p, color = Body, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                }
                repeat(cols - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Hairline(color = Ink.copy(alpha = 0.55f))
    }
}

/**
 * One story as a page. The photograph runs to the edges; a story without one gets a poster:
 * its number set huge in the section's colour and the headline over it, so no page is dead space.
 * The foot previews the next story, one tap (or a swipe) away.
 */
@Composable
private fun StoryCard(
    item: Item,
    number: Int,
    hue: Color,
    section: String,
    isRead: Boolean,
    next: Item?,
    onNext: () -> Unit,
    onOpen: () -> Unit,
    onOriginal: (() -> Unit)?,
) {
    val photo = photoOf(item)
    val hasBody = !item.body.isNullOrBlank()
    val shape = RoundedCornerShape(6.dp)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tall = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(Panel)
                .border(1.dp, Line, shape)
                .clickable { onOpen() }
        ) {
            val scroll = rememberScrollState()
            Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                if (photo != null) {
                    val photoH = if (tall < 560.dp) (tall * 0.26f).coerceIn(115.dp, 150.dp) else (tall * 0.29f).coerceIn(140.dp, 260.dp)
                    AsyncImage(
                        photo, null, contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.45f),
                        modifier = Modifier.fillMaxWidth().height(photoH).background(Panel2)
                    )
                    Box(Modifier.fillMaxWidth().height(2.5.dp).background(hue))
                    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp)) {
                        CardKicker(item, hue, section, isRead)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            item.headline.orEmpty(),
                            color = Ink, fontSize = 23.sp, lineHeight = 28.sp, fontFamily = Display,
                            fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp
                        )
                    }
                } else {
                    Poster(item, number, hue, section, isRead, minHeight = (tall * 0.34f).coerceIn(180.dp, 310.dp))
                }
                Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp)) {
                    item.summary?.let {
                        // the standfirst: serif, balanced so headline + summary + matters fit above the fold
                        Text(sentenceCase(it), color = Body, fontSize = 15.5.sp, lineHeight = 22.sp, fontFamily = Serif)
                    }
                    item.matters?.let {
                        Spacer(Modifier.height(14.dp))
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            Box(Modifier.width(2.5.dp).fillMaxHeight().background(hue))
                            Column(Modifier.padding(start = 12.dp, top = 1.dp, bottom = 1.dp)) {
                                SmallCaps("Why it matters", hue, 9.5f)
                                Spacer(Modifier.height(4.dp))
                                Text(sentenceCase(it), color = Ink, fontSize = 14.sp, lineHeight = 19.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
            // more below: the text fades out instead of being sliced off mid-line
            if (scroll.canScrollForward) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(Brush.verticalGradient(listOf(Panel.copy(alpha = 0f), Panel)))
                )
            }
            }
            next?.let { UpNext(it, onNext) }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 10.dp)
            ) {
                if (hasBody) {
                    ActionPill("Read here", primary = true, modifier = Modifier.weight(1f)) { onOpen() }
                    onOriginal?.let { ActionPill("Original ↗", primary = false, modifier = Modifier.weight(1f)) { it() } }
                } else if (onOriginal != null) {
                    ActionPill("Open the article ↗", primary = true, modifier = Modifier.weight(1f)) { onOriginal() }
                }
            }
        }
    }
}

@Composable
private fun CardKicker(item: Item, hue: Color, section: String, isRead: Boolean, ink: Color = Dim) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Kicker(item.source ?: cleanName(section), ink, dot = hue) }
        if (item.day == 2) Badge("Day 2", hue)
        if (item.paywall) { Spacer(Modifier.width(6.dp)); Badge("Paywall", Amber) }
        if (isRead) { Spacer(Modifier.width(6.dp)); Badge("Read", Faint) }
    }
}

/** A story without a usable photograph: its number, huge and pale, is the picture, with the headline set over it. */
@Composable
private fun Poster(item: Item, number: Int, hue: Color, section: String, isRead: Boolean, minHeight: Dp) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .background(hue.copy(alpha = 0.13f))
    ) {
        Text(
            "%02d".format(number), color = hue.copy(alpha = 0.32f), fontSize = 150.sp, lineHeight = 150.sp,
            fontFamily = Display, fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-14).dp).padding(end = 12.dp)
        )
        Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp, top = 40.dp, bottom = 22.dp)) {
            CardKicker(item, hue, section, isRead, ink = Ink.copy(alpha = 0.75f))
            Spacer(Modifier.height(12.dp))
            Text(
                item.headline.orEmpty(),
                color = Ink, fontSize = 29.sp, lineHeight = 34.sp, fontFamily = Display,
                fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp
            )
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(hue))
    }
}

/** The next story in the deck, one line, above the buttons. */
@Composable
private fun UpNext(item: Item, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }) {
        Hairline(Modifier.padding(horizontal = 20.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            SmallCaps("Next", Dim, 9.5f)
            Spacer(Modifier.width(10.dp))
            Text(
                item.headline.orEmpty(), color = Body, fontSize = 14.5.sp, fontFamily = Serif, fontStyle = FontStyle.Italic,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text("→", color = Dim, fontSize = 15.sp)
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text.uppercase(), color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 2.dp)
    )
}

/** Primary is solid ink, secondary an outline: squared-off, like a stamp. */
@Composable
private fun ActionPill(label: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier
            .height(46.dp)
            .clip(shape)
            .background(if (primary) Ink else Color.Transparent)
            .border(1.dp, if (primary) Ink else Line, shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (primary) Bg else Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/* ---------------- sport: a results column ---------------- */

@Composable
private fun SportBoard(section: Section) {
    val hue = sectionHue(section.name)
    val isFixtures = section.kind == "fixtures"
    // group consecutive items under their league / competition label
    val groups = remember(section) {
        val out = mutableListOf<Pair<String?, MutableList<Item>>>()
        section.items.forEach { item ->
            val label = when {
                item.type == "score" -> item.group
                isFixtures -> null // Tonight renders each slot cleanly with its own time & competition badge
                item.type == "fixture" -> item.text?.substringBefore(" — ", "")?.takeIf { it.isNotBlank() && it.length < 40 }
                else -> null
            }
            if (out.isEmpty() || out.last().first != label) out.add(label to mutableListOf())
            out.last().second.add(item)
        }
        out
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(groups) { gi, (label, items) ->
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(top = if (gi == 0) 0.dp else 18.dp)) {
                if (label != null) {
                    Kicker(label, Ink, dot = hue)
                    Spacer(Modifier.height(6.dp))
                }
                Hairline(color = Ink.copy(alpha = 0.5f))
                items.forEachIndexed { i, item ->
                    if (i > 0) Hairline()
                    Column(Modifier.padding(vertical = 8.dp)) {
                        when {
                            item.type == "score" -> {
                                val (homeClean, awayClean, extraNote) = splitScorerNote(item)
                                ScoreLine(item, big = true)
                                Scorers(homeClean, awayClean)
                                val note = listOfNotNull(item.flag, item.note, extraNote).filter { it.isNotBlank() }.joinToString(" · ")
                                if (note.isNotBlank()) {
                                    Text(
                                        note, color = Dim, fontSize = 12.5.sp, lineHeight = 17.5.sp,
                                        fontFamily = Serif, fontStyle = FontStyle.Italic,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp, start = 12.dp, end = 12.dp)
                                    )
                                }
                            }
                            isFixtures || item.type == "fixture" -> TonightRow(item.text.orEmpty(), hue)
                            else -> Text(item.text.orEmpty(), color = Body, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Pull any trailing "— note" trapped inside a scorer string so it renders full-width below both columns. */
private fun splitScorerNote(item: Item): Triple<List<String>, List<String>, String?> {
    val notes = mutableListOf<String>()
    fun clean(list: List<String>): List<String> = list.mapNotNull { raw ->
        val idx = raw.indexOf(" — ")
        if (idx >= 0) {
            raw.substring(idx + 3).trim().takeIf { it.isNotEmpty() }?.let(notes::add)
            raw.substring(0, idx).trim().takeIf { it.isNotEmpty() }
        } else {
            val idx2 = raw.indexOf(" – ")
            if (idx2 >= 0) {
                raw.substring(idx2 + 3).trim().takeIf { it.isNotEmpty() }?.let(notes::add)
                raw.substring(0, idx2).trim().takeIf { it.isNotEmpty() }
            } else raw.trim().takeIf { it.isNotEmpty() }
        }
    }
    val home = clean(item.homeScorers.orEmpty())
    val away = clean(item.awayScorers.orEmpty())
    return Triple(home, away, notes.joinToString(" · ").takeIf { it.isNotEmpty() })
}

/** Goal scorers under each side, lined up with that side's name. */
@Composable
private fun Scorers(home: List<String>, away: List<String>) {
    if (home.isEmpty() && away.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp)) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            home.forEach { Text(it, color = Dim, fontSize = 12.sp, lineHeight = 16.5.sp, textAlign = TextAlign.End) }
        }
        // aligned with the score numeral column (see ScoreLine)
        Spacer(Modifier.width(78.dp))
        Column(Modifier.weight(1f)) {
            away.forEach { Text(it, color = Dim, fontSize = 12.sp, lineHeight = 16.5.sp) }
        }
    }
}

/** A crisp structured broadcast slot for Tonight: kick-off time badge on left, competition & matchups on right. */
@Composable
private fun TonightRow(text: String, hue: Color) {
    // Handle multi-competition lines joined with "; " (e.g. "Premier League — A v B; Bundesliga — C v D, 17:30")
    val dayMatch = Regex("\\((Mon|Tue|Wed|Thu|Fri|Sat|Sun)[a-z]*\\)").find(text)?.groupValues?.get(1)?.uppercase()
    val timeMatch = Regex("\\b\\d{1,2}:\\d{2}\\b").find(text)?.value
    val poland = Regex("poland|polska|ekstraklasa", RegexOption.IGNORE_CASE).containsMatchIn(text)
    val stripped = text
        .replace(Regex("\\s*\\((Mon|Tue|Wed|Thu|Fri|Sat|Sun)[a-z]*\\)"), "")
        .replace(Regex(",?\\s*\\b\\d{1,2}:\\d{2}\\b"), "")
        .trim()
        .trimEnd(',', ';')
    val blocks = stripped.split(Regex(";\\s+")).filter { it.isNotBlank() }

    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.width(68.dp).padding(end = 12.dp), horizontalAlignment = Alignment.Start) {
            Text(
                timeMatch ?: "—",
                color = if (poland) Accent else Ink,
                fontSize = 19.sp,
                lineHeight = 21.sp,
                fontFamily = Display,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum, lnum")
            )
            if (dayMatch != null) {
                SmallCaps(dayMatch, if (poland) Accent else Faint, 9f)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { blk ->
                val comp = blk.substringBefore(" — ", "").trim().takeIf { " — " in blk && it.length < 36 }
                val rawMatches = if (comp != null) blk.substringAfter(" — ").trim() else blk.trim()
                val matches = rawMatches.split(Regex(",\\s+|\\s+and\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
                val isBlockPolish = comp?.let { Regex("poland|polska|ekstraklasa", RegexOption.IGNORE_CASE).containsMatchIn(it) } == true
                Column {
                    if (comp != null) {
                        val compColor = if (isBlockPolish) Accent else hue
                        SmallCaps(comp, compColor, 9.5f)
                        Spacer(Modifier.height(2.dp))
                    }
                    matches.forEach { match ->
                        val isMatchPolish = isBlockPolish || Regex("poland|polska", RegexOption.IGNORE_CASE).containsMatchIn(match)
                        Text(
                            match,
                            color = if (isMatchPolish) Ink else Body,
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            fontFamily = Serif,
                            fontWeight = if (isMatchPolish) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

/** "Nations League — Poland v Sweden, 20:45 (Wrocław)": the kick-off set as a numeral on the left. */
@Composable
internal fun FixtureLine(text: String, hue: Color, hasLabel: Boolean, compact: Boolean = false) {
    val body = if (hasLabel) text.substringAfter(" — ", text) else text
    val times = Regex("\\b\\d{1,2}:\\d{2}\\b").findAll(body).map { it.value }.toList().distinct()
    val parsed = parseFixture(body)
    // several matches at one kick-off read as a list, not one comma-separated sentence
    val clean = if (!compact && parsed.matches.size > 1) parsed.matches.joinToString("\n")
        else body.replace(Regex(",?\\s*\\b\\d{1,2}:\\d{2}\\b"), "").replace(Regex("\\s+"), " ").trim().trimEnd(',', ';')
    val poland = Regex("poland|polska", RegexOption.IGNORE_CASE).containsMatchIn(body)
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
        Text(
            times.joinToString("\n").ifEmpty { "—" }, color = if (poland) Accent else Ink,
            fontSize = if (compact) 15.sp else 18.sp, lineHeight = if (compact) 20.sp else 22.sp,
            fontFamily = Display, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum, lnum"),
            modifier = Modifier.width(if (compact) 52.dp else 62.dp)
        )
        Text(
            clean, color = if (poland) Ink else Body, fontSize = if (compact) 13.5.sp else 15.sp, lineHeight = if (compact) 20.sp else 22.sp,
            fontWeight = if (poland) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f),
            maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis
        )
    }
}
