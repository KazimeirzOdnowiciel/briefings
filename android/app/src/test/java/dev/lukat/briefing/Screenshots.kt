package dev.lukat.briefing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real screens with a real edition to PNG, so the design can be checked
 * without a device:  gradle testDebugUnitTest --tests "*Screenshots*"
 * Output: app/build/screenshots/<name>.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class Screenshots {
    @get:Rule val compose = createComposeRule()

    private val feed: Feed by lazy {
        parseFeed(javaClass.classLoader!!.getResource("edition.json")!!.readText())
    }

    private fun shoot(name: String, light: Boolean, content: @Composable () -> Unit) {
        Palette.light = light
        compose.setContent {
            MaterialTheme(colorScheme = if (light) lightColorScheme(background = Bg, surface = Panel) else darkColorScheme(background = Bg, surface = Panel), typography = briefingTypography()) {
                Box(Modifier.fillMaxSize().background(Bg)) { content() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Composable
    private fun home(wide: Boolean) = HomeScreen(
        feed = feed, wide = wide, offline = false, dates = listOf(feed.date, "2026-11-16", "2026-11-15", "2026-11-14"),
        selected = feed.date, read = emptySet(), savedCount = 2, updateLabel = null, updateError = null,
        onUpdate = {}, onSelectDate = {}, onLatest = {}, onCategory = {}, onSearch = {}, onSaved = {},
        refreshing = false, onRefresh = {}
    )

    @Composable
    private fun category(name: String, wide: Boolean) = CategoryScreen(
        feed = feed, name = feed.sections.first { it.name.contains(name) }.name, wide = wide,
        read = emptySet(), onSwitch = {}, onBack = {}, onOpen = { _, _ -> }
    )

    @Test @Config(qualifiers = "w411dp-h4200dp-xxhdpi")
    fun homeDarkTall() = shoot("home-dark-tall", false) { home(false) }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun homeLight() = shoot("home-light", true) { home(false) }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun worldDark() = shoot("cat-world-dark", false) { category("World", false) }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun moneyLight() = shoot("cat-money-light", true) { category("Money", false) }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun footballDark() = shoot("cat-football-dark", false) { category("Football", false) }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun tonightDark() = shoot("cat-tonight-dark", false) { category("Tonight", false) }

    @Test @Config(qualifiers = "w841dp-h900dp-xhdpi")
    fun homeFold() = shoot("home-fold", false) { home(true) }

    @Test @Config(qualifiers = "w841dp-h900dp-xhdpi")
    fun worldFold() = shoot("cat-world-fold", false) { category("World", true) }

    // the OnePlus Open: inner 2440x2268 and cover 1116x2484 at 420dpi
    @Test @Config(qualifiers = "w929dp-h864dp-xhdpi")
    fun homeOpenInner() = shoot("home-open-inner", false) { home(true) }

    @Test @Config(qualifiers = "w425dp-h946dp-xxhdpi")
    fun homeOpenCover() = shoot("home-open-cover", false) { home(false) }

    @Test @Config(qualifiers = "w425dp-h946dp-xxhdpi")
    fun comingUpDark() = shoot("cat-comingup-dark", false) { category("Coming up", false) }

    @Test @Config(qualifiers = "w929dp-h864dp-xhdpi")
    fun comingUpInner() = shoot("cat-comingup-inner", false) { category("Coming up", true) }

    private fun bodied(): Pair<Item, String> {
        val s = feed.sections.first { sec -> sec.items.any { !it.body.isNullOrBlank() && it.image != null } }
        return s.items.first { !it.body.isNullOrBlank() && it.image != null } to s.name
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun readerDark() = shoot("reader-dark", false) {
        val (item, section) = bodied()
        Reader(item = item, edition = feed.date, section = section, siblings = listOf(item)) {}
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun readerLight() = shoot("reader-light", true) {
        val (item, section) = bodied()
        Reader(item = item, edition = feed.date, section = section, siblings = listOf(item)) {}
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun savedDark() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        feed.sections.filter { kindOf(it) == Kind.News }.take(3).forEach { s ->
            readableStories(s).firstOrNull()?.let { SavedStore.toggle(context, it, feed.date, s.name) }
        }
        shoot("saved-dark", false) { SavedScreen(onClose = {}, onOpen = {}) }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun searchDark() = shoot("search-dark", false) { SearchScreen(onClose = {}, onOpen = {}) }

    /** The home-screen widget, composed by Glance into RemoteViews and inflated like a launcher would. */
    @OptIn(androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi::class)
    private fun widget(name: String, light: Boolean, w: Int, h: Int) {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        BriefingWidget.clock = { java.time.LocalDateTime.of(2026, 12, 6, 17, 0) }
        val size = androidx.compose.ui.unit.DpSize(w.dp, h.dp)
        val views = kotlinx.coroutines.runBlocking {
            androidx.glance.appwidget.GlanceRemoteViews().compose(context, size) { WidgetFront(feed, true, context) }.remoteViews
        }
        shoot(name, light) {
            androidx.compose.foundation.layout.Box(Modifier.padding(24.dp)) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx -> views.apply(ctx, android.widget.FrameLayout(ctx)) },
                    modifier = Modifier.size(size)
                )
            }
        }
    }

    @Test @Config(qualifiers = "w425dp-h946dp-xxhdpi")
    fun widgetLight() = widget("widget-4x4-light", true, 360, 330)

    @Test @Config(qualifiers = "w425dp-h946dp-night-xxhdpi")
    fun widgetDark() = widget("widget-4x4-dark", false, 360, 330)

    @Test @Config(qualifiers = "w425dp-h946dp-xxhdpi")
    fun widgetWide() = widget("widget-4x2-light", true, 360, 160)

    @Test @Config(qualifiers = "w425dp-h946dp-night-xxhdpi")
    fun widgetSmall() = widget("widget-2x2-dark", false, 170, 160)
}
