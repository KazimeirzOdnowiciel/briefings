package dev.lukat.briefing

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Everything kept for later, newest first. */
@Composable
fun SavedScreen(onClose: () -> Unit, onOpen: (Item) -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(SavedStore.all(context)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        PageHead("Saved", if (items.isEmpty()) "Nothing saved" else "${items.size} saved · readable offline", onClose)

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp, vertical = 72.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Tap the bookmark while reading a story and it lands here, kept on this phone.",
                    color = Dim,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    fontFamily = Serif,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 24.dp)
            ) {
                itemsIndexed(items, key = { index, saved -> saved.url.ifBlank { "saved-$index" } }) { _, saved ->
                    ListEntry(
                        meta = "${longDate(saved.edition)} · ${saved.source ?: cleanName(saved.section)}",
                        headline = AnnotatedString(saved.headline),
                        sub = saved.matters?.takeIf { it.isNotBlank() }?.let { AnnotatedString(sentenceCase(it)) },
                        onClick = { onOpen(SavedStore.asItem(saved)) },
                    ) {
                        RoundIcon({
                            SavedStore.remove(context, saved.url)
                            items = SavedStore.all(context)
                        }) { Icon(Icons.Filled.Close, "Remove", tint = Faint, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}

