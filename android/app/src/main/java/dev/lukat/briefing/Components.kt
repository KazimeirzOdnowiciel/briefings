package dev.lukat.briefing

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale

/* ---------- how a section is presented ---------- */

internal enum class Kind { Digest, News, Sport, LongRead, Agenda }

internal fun kindOf(section: Section): Kind {
    val n = section.name.lowercase()
    return when {
        section.kind == "scores" || section.kind == "fixtures" -> Kind.Sport
        section.kind == "agenda" -> Kind.Agenda
        "tl;dr" in n || "tldr" in n || "what changed" in n || "following" in n -> Kind.Digest
        "long read" in n -> Kind.LongRead
        else -> Kind.News
    }
}

/** Motor racing reads as a story deck but belongs with the sport on the home screen. */
internal fun isMotorsport(section: Section): Boolean =
    Regex("\\bf1\\b|formula|motogp", RegexOption.IGNORE_CASE).containsMatchIn(section.name)

/** "🇵🇱 Polska" -> "Polska" */
internal fun cleanName(name: String): String = name.replace(Regex("^[^\\p{L}\\p{N}]+"), "").trim()

/** "🇵🇱 Polska" -> "🇵🇱". The 📅 glyph prints a fixed "July 17" on most fonts, so Tonight gets a stadium. */
internal fun emojiOf(name: String): String =
    Regex("^([^\\p{L}\\p{N}]+)").find(name)?.value?.trim().orEmpty().let { if (it.startsWith("📅")) "🏟️" else it }

/** Extracted article text: tidy stray spaces before punctuation, and break it into paragraphs.
 *  Newer editions separate paragraphs with blank lines; older ones are one block, so those are
 *  split every few sentences to keep the reader from facing a wall of text. */
internal fun paragraphsOf(body: String): List<String> {
    val tidy = body
        .replace(Regex("[ \\t]+([,.;:!?)\\]])"), "$1")
        .replace(Regex("([(\\[])[ \\t]+"), "$1")
        .replace(Regex("[ \\t]{2,}"), " ")
    if ("\n" in tidy) return tidy.split(Regex("\\n\\s*\\n|\\n")).map { it.trim() }.filter { it.isNotEmpty() }
    val sentences = Regex("(?<=[.!?][\"”’']?)\\s+(?=[\"“‘A-ZĄĆĘŁŃÓŚŹŻ0-9])").split(tidy.trim())
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    sentences.forEach { s ->
        if (cur.isNotEmpty()) cur.append(' ')
        cur.append(s)
        if (cur.length > 380) { out.add(cur.toString()); cur.clear() }
    }
    if (cur.isNotBlank()) out.add(cur.toString())
    return out
}

/** "the general field…" -> "The general field…" */
internal fun sentenceCase(text: String) = text.trim().replaceFirstChar { it.uppercase() }

internal fun storiesOf(section: Section): List<Item> = section.items.filter { it.type == "story" }

/** One-line state rows (market tape, Dalamud version): no link, no summary. */
internal fun isStatusLine(item: Item) = item.type == "story" && item.url == null && item.summary == null && item.body == null

internal fun readableStories(section: Section): List<Item> = storiesOf(section).filterNot(::isStatusLine)

/** The first source picture that is a photograph rather than a generated social card. */
internal fun photoOf(item: Item): String? = item.image?.takeIf { url ->
    url.isNotBlank() && listOf("og-image", "og_image", "social", "-card", "card-", "twitter", "share-image")
        .none { url.lowercase().contains(it) }
}

internal fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/* ---------- read tracking: which stories this phone has opened ---------- */

internal object ReadStore {
    private const val KEY = "read_items"

    fun key(date: String, item: Item) = "$date|${(item.url ?: item.headline.orEmpty()).hashCode()}"

    fun all(context: Context): Set<String> =
        context.getSharedPreferences("briefing", Context.MODE_PRIVATE).getStringSet(KEY, emptySet())?.toSet()
            ?: emptySet()

    fun mark(context: Context, date: String, item: Item) {
        val prefs = context.getSharedPreferences("briefing", Context.MODE_PRIVATE)
        val set = all(context).toMutableSet()
        if (set.add(key(date, item))) {
            // keep roughly the last month of editions
            val trimmed = if (set.size > 1500) set.sortedDescending().take(1200).toSet() else set
            prefs.edit().putStringSet(KEY, trimmed).apply()
        }
    }
}

/* ---------- dates ---------- */

internal fun longDate(iso: String): String = runCatching {
    LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK))
}.getOrDefault(iso)

internal fun shortDay(iso: String): Pair<String, String> = runCatching {
    val d = LocalDate.parse(iso)
    d.dayOfWeek.getDisplayName(JTextStyle.SHORT, Locale.UK) to d.dayOfMonth.toString()
}.getOrDefault(iso to "")

/* ---------- small pieces ---------- */

private val tnum = TextStyle(fontFeatureSettings = "tnum, lnum")

/** A label: neutral, or accented when [on]. Squared off, like a type slug. */
@Composable
internal fun Chip(label: String, on: Boolean = false, warn: Boolean = false, onClick: (() -> Unit)? = null) {
    Text(
        label,
        color = when { warn -> Amber; on -> AccentInk; else -> Body },
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = Sans,
        style = tnum,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (on) Accent else Panel2)
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

/** Small capitals with wide tracking: the paper's label voice. */
@Composable
internal fun SmallCaps(text: String, color: Color, size: Float = 10.5f, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Bold) {
    Text(
        text.uppercase(), color = color, fontSize = size.sp, fontFamily = Sans, fontWeight = weight,
        letterSpacing = (size * 0.12f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier
    )
}

/** Kicker above a headline: a short bar in the section colour, then small capitals. */
@Composable
internal fun Kicker(text: String, color: Color, dot: Color = color, size: Float = 10.5f) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(14.dp).height(3.dp).background(dot))
        Spacer(Modifier.width(8.dp))
        SmallCaps(text, color, size)
    }
}

/** A hairline. */
@Composable
internal fun Hairline(modifier: Modifier = Modifier, color: Color = Line) =
    Box(modifier.fillMaxWidth().height(1.dp).background(color))

/** Classic broadsheet double rule: heavy bar over hairline. */
@Composable
internal fun DoubleRule(modifier: Modifier = Modifier, tab: Color? = null) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(2.5.dp)) {
            if (tab != null) Box(Modifier.width(44.dp).fillMaxHeight().background(tab))
            Box(Modifier.weight(1f).fillMaxHeight().background(Ink))
        }
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().height(0.8.dp).background(Ink.copy(alpha = 0.45f)))
    }
}

/** Sleek editorial bookmark ribbon icon (outline or filled), replacing the blocky Material star. */
@Composable
internal fun BookmarkGlyph(filled: Boolean, tint: Color, size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.24f, h * 0.14f)
            lineTo(w * 0.76f, h * 0.14f)
            lineTo(w * 0.76f, h * 0.88f)
            lineTo(w * 0.50f, h * 0.70f)
            lineTo(w * 0.24f, h * 0.88f)
            close()
        }
        if (filled) {
            drawPath(path, color = tint)
        } else {
            drawPath(path, color = tint, style = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** The heavy rule that opens a part of the paper, optionally with a tab of colour at its start. */
@Composable
internal fun HeavyRule(modifier: Modifier = Modifier, tab: Color? = null) {
    Row(modifier.fillMaxWidth().height(2.5.dp)) {
        if (tab != null) Box(Modifier.width(44.dp).fillMaxHeight().background(tab))
        Box(Modifier.weight(1f).fillMaxHeight().background(Ink))
    }
}

/** A whole page's head (Saved, Search): back, a note in small capitals, the title set large over a heavy rule. */
@Composable
internal fun PageHead(title: String, note: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, end = 18.dp, top = 6.dp)) {
            RoundIcon(onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(4.dp))
            SmallCaps(note, Dim, 10f, modifier = Modifier.weight(1f))
        }
        Column(Modifier.padding(horizontal = 18.dp)) {
            Text(
                title, color = Ink, fontSize = 36.sp, lineHeight = 42.sp, fontFamily = Display, fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.8).sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
            )
            DoubleRule()
        }
    }
}

/** One story in a list (Saved, Search): its date and source, the headline, a line of context, an optional action. */
@Composable
internal fun ListEntry(
    meta: String,
    headline: androidx.compose.ui.text.AnnotatedString,
    sub: androidx.compose.ui.text.AnnotatedString?,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(Modifier.padding(top = 14.dp, bottom = 15.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                SmallCaps(meta, Dim, 9.5f)
                Spacer(Modifier.height(6.dp))
                Text(headline, color = Ink, fontFamily = Serif, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
                sub?.let {
                    Spacer(Modifier.height(5.dp))
                    Text(it, color = Body, fontSize = 13.5.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            trailing?.let { Spacer(Modifier.width(8.dp)); it() }
        }
        Hairline()
    }
}

/** "In short ———— 3": a part of the paper opens with a heavy rule, its name in Fraunces and a quiet count. */
@Composable
internal fun SectionHead(title: String, trailing: String? = null, modifier: Modifier = Modifier, tab: Color? = null) {
    Column(modifier.fillMaxWidth()) {
        HeavyRule(tab = tab)
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) {
            Text(
                title, color = Ink, fontSize = 22.sp, fontFamily = Display, fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp, modifier = Modifier.weight(1f)
            )
            if (trailing != null) SmallCaps(trailing, Dim, 10f, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

/** The sunrise mark from the launcher icon, drawn so it follows the theme. */
@Composable
internal fun SunriseMark(size: Dp = 30.dp) {
    val ink = Ink
    val accent = Accent
    Canvas(Modifier.size(size)) {
        val s = this.size.width
        drawRoundRect(ink, cornerRadius = CornerRadius(s * 0.22f, s * 0.22f))
        val r = s * 0.29f
        val cy = s * 0.62f
        drawArc(accent, 180f, 180f, true, topLeft = Offset(s / 2 - r, cy - r), size = Size(r * 2, r * 2))
        drawRoundRect(accent, topLeft = Offset(s * 0.16f, cy + s * 0.05f), size = Size(s * 0.68f, s * 0.06f),
            cornerRadius = CornerRadius(s * 0.03f))
        drawRoundRect(accent.copy(alpha = 0.55f), topLeft = Offset(s * 0.28f, cy + s * 0.15f),
            size = Size(s * 0.44f, s * 0.05f), cornerRadius = CornerRadius(s * 0.03f))
    }
}

/** A bare icon button: no disc behind it, the glyph is enough on paper. */
@Composable
internal fun RoundIcon(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { content() }
}

/** The nameplate: search on the left, "The Briefing" set large in the middle, saved and the menu on the right. */
@Composable
internal fun TopBar(
    savedCount: Int,
    onSearch: () -> Unit,
    onSaved: () -> Unit,
    onReload: () -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp)) {
        RoundIcon(onSearch) { Icon(Icons.Filled.Search, "Search", tint = Ink, modifier = Modifier.size(22.dp)) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.Center)) {
            SunriseMark(22.dp)
            Spacer(Modifier.width(9.dp))
            Text(
                "The Briefing",
                color = Ink,
                fontSize = 27.sp,
                fontFamily = Display,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            )
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            Box {
                RoundIcon(onSaved) { BookmarkGlyph(filled = savedCount > 0, tint = if (savedCount > 0) Accent else Ink, size = 20.dp) }
                if (savedCount > 0) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 4.dp)
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(Ink)
                    ) {
                        Text(
                            if (savedCount > 9) "9+" else "$savedCount",
                            color = Bg,
                            fontSize = 8.5.sp,
                            lineHeight = 9.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.Bold,
                            style = tnum
                        )
                    }
                }
            }
            Box {
                RoundIcon({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Ink, modifier = Modifier.size(22.dp)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Panel) {
                    DropdownMenuItem(
                        text = { Text(if (Palette.light) "Dark theme" else "Light theme", color = Ink) },
                        onClick = {
                            menu = false
                            Palette.light = !Palette.light
                            context.getSharedPreferences("briefing", Context.MODE_PRIVATE)
                                .edit().putBoolean("light_theme", Palette.light).apply()
                        }
                    )
                    if (canPinWidget(context)) {
                        DropdownMenuItem(text = { Text("Add home-screen widget", color = Ink) },
                            onClick = { menu = false; pinWidget(context) })
                    }
                    DropdownMenuItem(
                        text = { Text("Share the briefing", color = Ink) },
                        onClick = {
                            menu = false
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Today's briefing — $SITE_BASE")
                            }
                            runCatching { context.startActivity(Intent.createChooser(send, "Share the briefing")) }
                        }
                    )
                    DropdownMenuItem(text = { Text("Reload", color = Ink) }, onClick = { menu = false; onReload() })
                    DropdownMenuItem(text = { Text("Open the website", color = Ink) },
                        onClick = { menu = false; openUrl(context, SITE_BASE + "app/") })
                }
            }
        }
    }
}

/** A thin progress line in the section's colour. */
@Composable
internal fun ReadBar(fraction: Float, hue: Color, height: Dp = 2.dp) {
    Box(Modifier.fillMaxWidth().height(height).background(Line)) {
        if (fraction > 0f) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(hue))
        }
    }
}

/** Slim horizontal dash per story: filled once read. Crisp editorial index progress. */
@Composable
internal fun ReadPips(total: Int, done: Int, hue: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(total.coerceAtMost(7)) { i ->
            Box(
                Modifier
                    .width(9.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (i < done) hue else Line)
            )
        }
    }
}
