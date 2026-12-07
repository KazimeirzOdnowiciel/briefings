package dev.lukat.briefing

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Hit(val date: String, val section: String, val item: Item)

/**
 * Search across every edition stored on the phone.
 *
 * Deliberately a linear scan over the cached JSON rather than SQLite: thirty editions
 * is under a megabyte of text, so the scan is instant, and it costs no query layer,
 * no schema and no migration path. Room becomes worth it when the archive runs to
 * hundreds of editions — the search function below is the only thing that would change.
 */
object SearchIndex {
    suspend fun find(context: Context, query: String, limit: Int = 120): List<Hit> =
        withContext(Dispatchers.IO) {
            val needle = query.trim().lowercase()
            if (needle.length < 2) return@withContext emptyList()
            val hits = mutableListOf<Hit>()
            for (date in EditionStore.dates(context)) {
                val raw = EditionStore.load(context, date) ?: continue
                val feed = runCatching { parseFeed(raw) }.getOrNull() ?: continue
                for (section in feed.sections) {
                    for (item in section.items) {
                        val hay = listOfNotNull(
                            item.headline, item.summary, item.matters, item.body, item.home, item.away
                        ).joinToString(" ").lowercase()
                        if (hay.contains(needle)) {
                            hits += Hit(date, section.name, item)
                            if (hits.size >= limit) return@withContext hits
                        }
                    }
                }
            }
            hits
        }
}

@Composable
fun SearchScreen(onClose: () -> Unit, onOpen: (Item) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Hit>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        busy = true
        hits = SearchIndex.find(context, query)
        busy = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        PageHead("Search", if (busy) "Searching…" else if (query.trim().length < 2) "Every stored edition" else "${hits.size} found", onClose)

        // a field ruled underneath, like a line on a form, with the glass at its start
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp)
        ) {
            Icon(Icons.Filled.Search, null, tint = Dim, modifier = Modifier.size(20.dp))
            TextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("A name, a place, a team", color = Faint, fontSize = 17.sp, fontFamily = Serif) },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, fontFamily = Serif),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedTextColor = Ink,
                    unfocusedTextColor = Ink,
                    cursorColor = Accent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).height(56.dp)
            )
        }
        Hairline(Modifier.padding(horizontal = 18.dp), color = Ink.copy(alpha = 0.5f))

        when {
            query.trim().length < 2 -> {
                SearchEmpty("Type at least two letters. The whole archive on this phone is searched, not just today.")
            }
            hits.isEmpty() && !busy -> {
                SearchEmpty("Nothing in the archive matches “${query.trim()}”.")
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 24.dp)
                ) {
                    itemsIndexed(hits, key = { index, hit -> "$index-${hit.date}" }) { _, hit ->
                        ListEntry(
                            meta = "${longDate(hit.date)} · ${hit.item.source ?: cleanName(hit.section)}",
                            headline = searchHighlight(hit.item.headline ?: hit.item.text ?: "", query),
                            sub = (hit.item.matters ?: hit.item.summary)?.let { searchHighlight(sentenceCase(it), query) },
                            onClick = { onOpen(hit.item) },
                        )
                    }
                }
            }
        }
    }
}

/** Matched runs get a warm highlight; everything else stays as it was. */
private fun searchHighlight(text: String, needle: String): AnnotatedString {
    val target = needle.trim()
    if (target.length < 2) return buildAnnotatedString { append(text) }
    val hay = text.lowercase()
    val find = target.lowercase()
    return buildAnnotatedString {
        var at = 0
        while (at < text.length) {
            val hit = hay.indexOf(find, at)
            if (hit < 0) {
                append(text.substring(at))
                break
            }
            if (hit > at) append(text.substring(at, hit))
            withStyle(SpanStyle(background = AccentSoft, color = Ink)) {
                append(text.substring(hit, hit + find.length))
            }
            at = hit + find.length
        }
    }
}

@Composable
private fun SearchEmpty(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 36.dp, vertical = 64.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            message,
            color = Dim,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            fontFamily = Serif,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
            textAlign = TextAlign.Center
        )
    }
}
