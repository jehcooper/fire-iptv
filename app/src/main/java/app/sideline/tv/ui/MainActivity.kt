package app.sideline.tv.ui

import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.geometry.Offset

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsHockey
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.focusProperties
import app.sideline.tv.ui.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.sideline.tv.SidelineApp

enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Rounded.Home), Search("Search", Icons.Rounded.Search), Discover("Discover", Icons.Rounded.Explore),
    Sports("Sports", Icons.Rounded.SportsHockey), Live("Live TV", Icons.Rounded.LiveTv), Movies("Movies", Icons.Rounded.Movie),
    Series("Series", Icons.Rounded.Tv), Settings("Settings", Icons.Rounded.Settings),
}

/** Full-screen picture behind everything (Home's "For you" banner sets it). */
internal val LocalBackdrop = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableState<String?>> { error("Missing Home backdrop") }

/** This app's build number (the one in "Empire TV build N"). */
@Suppress("DEPRECATION")
fun buildNumber(ctx: android.content.Context): Int = try {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
} catch (e: Exception) { 0 }

/** Bumped each time the app comes to the front (for the renewal reminder). */
object AppOpens { val count = mutableStateOf(0) }

class MainActivity : ComponentActivity() {
    override fun dispatchKeyEvent(event:android.view.KeyEvent):Boolean =
        EventRemote.handle(this,event) || super.dispatchKeyEvent(event)
    override fun onStart() {
        super.onStart()
        AppOpens.count.value += 1
        try { SidelineApp.repo.checkAccounts(force = true) } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "checking accounts") }
        try { app.sideline.tv.data.Trakt.onAppOpen() } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "Trakt sync") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val launch = intent
        if (!isTaskRoot && launch.flags and android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK == 0 &&
            launch.action == android.content.Intent.ACTION_MAIN &&
            (launch.hasCategory(android.content.Intent.CATEGORY_LAUNCHER) ||
                launch.hasCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER))) {
            finish()
            return
        }
        setSafeContent { SidelineTheme { Root() } }
    }

    override fun onResume() {
        super.onResume()
        try {
            SidelineApp.scores.refreshNow()
            // Re-reads the full TV guide only if it's more than 12 hours old.
            if (SidelineApp.repo.channels.value.isNotEmpty()) app.sideline.tv.data.FullGuide.load()
        } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "refreshing scores / guide") }
    }
}

internal class TabEntry {
    var upFromHome = false
    var homeTop by mutableStateOf(0)
    val headers = Tab.entries.associateWith { FocusRequester() }
    var initialSports by mutableStateOf(false)
    var pending by mutableStateOf<Tab?>(null)
}
internal val LocalEntry = androidx.compose.runtime.staticCompositionLocalOf<TabEntry> { error("Missing entry host") }

@Composable
internal fun EnterTab(tab: Tab, target: FocusRequester, index: Int,
                      list: androidx.compose.foundation.lazy.LazyListState, key: Any? = null) {
    val entry = LocalEntry.current
    SafeEffect(entry.pending, index, key) {
        if (entry.pending != tab || index < 0) return@SafeEffect
        list.scrollToItem(index)
        while (entry.pending == tab) {
            androidx.compose.runtime.withFrameNanos { }
            if (entry.pending == tab && target.tryFocus()) entry.pending = null
        }
    }
}

@Composable
private fun Root() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val accounts by SidelineApp.prefs.accounts.collectAsState()
    var tab by rememberSaveable { mutableStateOf(if (accounts.isEmpty()) Tab.Settings else Tab.Home) }
    val loading by SidelineApp.repo.loading.collectAsState()
    val build = androidx.compose.runtime.remember { buildNumber(ctx) }
    val backdrop = remember { mutableStateOf<String?>(null) }
    val glide by SidelineApp.prefs.glide.collectAsState()

    BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        // Big background picture (Home banner), fading into the background colour.
        if (tab == Tab.Home) androidx.compose.animation.Crossfade(backdrop.value, label = "backdrop") { url ->
            if (url != null) Box(Modifier.fillMaxSize()) {
                coil.compose.AsyncImage(model = url, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to C.Bg.copy(alpha=.55f), .20f to Color.Transparent, .42f to C.Bg.copy(alpha=.24f), .66f to C.Bg.copy(alpha=.99f), 1f to C.Bg)))
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg.copy(alpha = 0.95f), .39f to C.Bg.copy(alpha=.81f), .57f to C.Bg.copy(alpha=.52f), .81f to Color.Transparent)))
            }
        }
        val entry = remember { TabEntry() }
        androidx.compose.runtime.CompositionLocalProvider(LocalEntry provides entry, LocalBackdrop provides backdrop) {
        Column(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            entry.upFromHome = false
            if (e.type == KeyEventType.KeyDown) {
                entry.initialSports = false
                if (e.nativeKeyEvent.repeatCount == 0) entry.pending = null
            }
            false
        }) {
            CinemaHeader(tab, loading, build) { tab = it }
            if (loading) Box(Modifier.padding(horizontal = 28.dp)) { LoadingStrip() }
            Box(Modifier.weight(1f).fillMaxWidth().arrive(tab, if (glide) 21f else 7f, if (glide) 235 else 175)) {
                GlideSurface(tab, glide && (tab == Tab.Home || tab == Tab.Discover || tab == Tab.Search || tab == Tab.Movies || tab == Tab.Series || tab == Tab.Sports)) {
                    when (tab) {
                        Tab.Home -> HomeScreen(goTo = { tab = it })
                        Tab.Search -> SearchScreen()
                        Tab.Discover -> DiscoverScreen(goTo = { tab = it })
                        Tab.Sports -> SportsScreen(goTo = { tab = it })
                        Tab.Live -> LiveScreen()
                        Tab.Movies -> MoviesScreen()
                        Tab.Series -> SeriesScreen()
                        Tab.Settings -> SettingsScreen()
                    }
                }
            }
            if (tab != Tab.Home) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HintBar(tab) }
        }
        }
        ScorePopupHost()
        ReminderHost()
        NewEpisodeHost()
        TeamCardHost()
        PairCodeHost()
        ChannelMenuHost()
        PagesHost()
        TitleOptionsHost()
        LoadingDialog()
        ConfirmHost()
        UpdateBanner(build)
        ExpiryReminder()
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun CinemaHeader(tab: Tab, loading: Boolean, build: Int, select: (Tab) -> Unit) {
    val entry = LocalEntry.current
    val focus = LocalFocusManager.current
    SafeEffect(entry.pending, loading) {
        val requested = entry.pending ?: return@SafeEffect
        if (loading) return@SafeEffect
        kotlinx.coroutines.delay(1000)
        if (entry.pending == requested) {
            entry.pending = null
            entry.initialSports = false
            focus.moveFocus(FocusDirection.Down)
        }
    }
    val scope = rememberSafeScope()
    val targets = entry.headers
    val order = remember { listOf(Tab.Home, Tab.Search, Tab.Live, Tab.Movies, Tab.Series, Tab.Sports, Tab.Discover, Tab.Settings) }
    var profile by remember { mutableStateOf(false) }
    if (profile) ProfilesDialog(onDismiss = { profile = false })
    Row(Modifier.fillMaxWidth().height(52.dp)
        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .88f), Color.Black.copy(alpha = .35f), Color.Transparent)))
        .padding(horizontal = 24.dp)
        .focusProperties { enter = { targets.getValue(tab).orDefault() } }.focusGroup(),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val gold = C.Gold
            androidx.compose.foundation.Canvas(Modifier.size(26.dp)) {
                for (n in -3..3) {
                    val x = size.width * (.5f + n * .14f)
                    val y = size.height * (.14f + kotlin.math.abs(n) * .19f)
                    drawLine(gold, Offset(x, y), Offset(x, size.height * .94f), 1.4.dp.toPx())
                    if (n != 0) drawLine(gold, Offset(x,y), Offset(x - kotlin.math.sign(n.toFloat()) * size.width * .14f,y), 1.4.dp.toPx())
                }
            }
            Text("EMPIRE TV", fontSize = 14.sp, letterSpacing = 2.5.sp, color = gold, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
        }
        order.forEach { t ->
            var active by remember { mutableStateOf(false) }
            val explicit = t in listOf(Tab.Home, Tab.Movies, Tab.Series, Tab.Live, Tab.Sports)
            fun enter() {
                select(t)
                entry.initialSports = t == Tab.Sports
                if (explicit) entry.pending = t
                else scope.launch {
                    androidx.compose.runtime.withFrameNanos { }
                    if (active) focus.moveFocus(FocusDirection.Down)
                }
            }
            Box(Modifier.focusRequester(targets.getValue(t)).onFocusChanged {
                active = it.isFocused
                if (active && t == Tab.Home && tab == Tab.Home && entry.upFromHome) {
                    entry.upFromHome = false
                    entry.homeTop++
                }
                if (!active && entry.pending == t) entry.pending = null
            }.onPreviewKeyEvent { e ->
                if (explicit && e.key == Key.DirectionDown) {
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) enter()
                    true
                } else false
            }
                .focusLift(active, 1.055f)
                .height(36.dp).background(if (active) C.Accent.copy(alpha = .14f) else Color.Transparent, RoundedCornerShape(7.dp))
                .border(1.dp, if (active) C.Accent else Color.Transparent, RoundedCornerShape(7.dp))
                .clickable { enter() }.padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                val tint = if (active) C.Accent else C.Text
                if (t == Tab.Settings || t == Tab.Discover) {
                    androidx.compose.material3.Icon(t.icon, t.label, Modifier.size(21.dp), tint = tint)
                } else Text(t.label, color = tint, fontSize = 15.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                if (t == tab && !active) Box(Modifier.align(Alignment.BottomCenter).width(22.dp).height(2.dp).background(C.Accent))
            }
        }
        FocusCard(onClick = { profile = true }, modifier = Modifier.size(32.dp), scaleOnFocus = 1f) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ProfileAvatar(app.sideline.tv.data.Profiles.current, 25.dp)
            }
        }
        if (loading) CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Clock()
            Text("B$build", color = C.Muted, fontSize = 10.sp)
        }
    }
}

/** Thin bar along the bottom with the remote keys for the current screen. */
@Composable
private fun HintBar(tab: Tab) {
    val hints = when (tab) {
        Tab.Home -> listOf("←↑↓→" to "Move", "OK" to "Play / open", "≡" to "Options", "Back" to "Home")
        Tab.Search -> listOf("OK" to "Type / open", "←↑↓→" to "Move", "Back" to "Home")
        Tab.Live -> listOf("←↑↓→" to "Move", "OK" to "Play", "≡" to "Favourite / rename / hide", "Back" to "Home")
        Tab.Movies, Tab.Series -> listOf("←↑↓→" to "Move", "OK" to "Details", "≡" to "Options", "Back" to "Home")
        Tab.Sports -> listOf("←↑↓→" to "Move", "OK" to "Game details", "≡" to "Switch view", "Back" to "Home")
        Tab.Discover -> listOf("←↑↓→" to "Move", "OK" to "Open", "Back" to "Home")
        Tab.Settings -> listOf("←↑↓→" to "Move", "OK" to "Change", "Back" to "Home")
    }
    Row(
        Modifier.background(C.Bg.copy(alpha = 0.92f), RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        hints.forEach { (k, v) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k, color = C.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(C.Surface2, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                Spacer(Modifier.width(5.dp))
                Text(v, color = C.Muted, fontSize = 12.sp)
            }
        }
    }
}

/** "Updated to build N" for a few seconds after an update (and the first time this version opens). */
@Composable
private fun UpdateBanner(build: Int) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var show by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    app.sideline.tv.ui.SafeEffect(build) {
        val sp = ctx.getSharedPreferences("sideline", android.content.Context.MODE_PRIVATE)
        val last = sp.getInt("lastBuild", 0)
        if (build > 0 && build != last) {
            sp.edit().putInt("lastBuild", build).apply()
            show = if (last == 0) "Empire TV build $build" else "Updated to build $build (was build $last)"
            kotlinx.coroutines.delay(8000)
            show = null
        }
    }
    val text = show ?: return
    Box(Modifier.fillMaxSize().padding(top = 54.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = C.OnAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.background(C.Accent, RoundedCornerShape(50)).padding(horizontal = 22.dp, vertical = 10.dp))
    }
}

/** Slim line under the tabs saying what's being updated in the background (lists stay usable). */
@Composable
private fun LoadingStrip() {
    val steps by SidelineApp.repo.steps.collectAsState()
    val guide by app.sideline.tv.data.FullGuide.status.collectAsState()
    val active = steps.firstOrNull { it.state == "working" }
    val doneCount = steps.count { it.done }
    val text = when {
        active != null -> "Updating · ${active.label}${active.detail.orEmpty().takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()}  ·  $doneCount of ${steps.size} done"
        guide.startsWith("Downloading") || guide.startsWith("Reading") -> guide
        else -> null
    } ?: return
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = C.Muted, fontSize = 13.sp, maxLines = 1)
    }
}

/**
 * Shown while there's nothing to browse yet (first start, or no saved copy): a checklist of what's
 * downloading. It closes by itself when done; Back hides it (e.g. to fix a login in Settings).
 */
@Composable
private fun LoadingDialog() {
    val loading by SidelineApp.repo.loading.collectAsState()
    val steps by SidelineApp.repo.steps.collectAsState()
    val channels by SidelineApp.repo.channels.collectAsState()
    val movies by SidelineApp.repo.movies.collectAsState()
    val series by SidelineApp.repo.series.collectAsState()
    var hidden by androidx.compose.runtime.remember { mutableStateOf(false) }
    val nothing = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
    if (!loading || !nothing || hidden || steps.isEmpty()) return
    TvDialog({ hidden = true }) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.92f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(620.dp).background(C.Surface, androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).padding(30.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = C.Accent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("Getting Empire TV ready", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Text("Downloading your channels, movies and series. The first time can take a minute; after that the app opens instantly " +
                    "from a saved copy and updates in the background.", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp, bottom = 14.dp))
                steps.forEach { st ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 5.dp)) {
                        when (st.state) {
                            "done" -> Text("✓", color = C.Accent, fontSize = 18.sp, modifier = Modifier.width(28.dp))
                            "failed" -> Text("✗", color = C.Live, fontSize = 18.sp, modifier = Modifier.width(28.dp))
                            "working" -> Box(Modifier.width(28.dp)) { CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp)) }
                            else -> Text("•", color = C.Faint, fontSize = 18.sp, modifier = Modifier.width(28.dp))
                        }
                        Text(st.label, color = C.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(st.detail, color = if (st.state == "failed") C.Live else C.Muted, fontSize = 13.sp, maxLines = 1)
                    }
                }
                Text("Back hides this window.", color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp))
            }
        }
    }
}

/** Time in the top-right corner, as most TV interfaces show; updates once a minute. */
@Composable
internal fun Clock() {
    var now by androidx.compose.runtime.remember { mutableStateOf(System.currentTimeMillis()) }
    app.sideline.tv.ui.SafeEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000 - now % 60_000)
        }
    }
    Text(timeOf(now), color = C.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
}

/** Each time the app opens: a reminder if any IPTV account expires within 7 days (or already has). */
@Composable
private fun ExpiryReminder() {
    val opens by AppOpens.count
    val status by SidelineApp.repo.accountStatus.collectAsState()
    val accounts by SidelineApp.prefs.accounts.collectAsState()
    var shownFor by androidx.compose.runtime.remember { mutableStateOf(-1) }
    var open by androidx.compose.runtime.remember { mutableStateOf(false) }
    val soon = accounts.mapNotNull { a ->
        val at = status[a.id]?.expiresAt ?: return@mapNotNull null
        if (at - System.currentTimeMillis() <= 7 * 86_400_000L) a to at else null
    }
    app.sideline.tv.ui.SafeEffect(opens, soon.size) {
        if (soon.isNotEmpty() && shownFor != opens) { shownFor = opens; open = true }
    }
    if (!open || soon.isEmpty()) return
    val ok = androidx.compose.runtime.remember { FocusRequester() }
    app.sideline.tv.ui.SafeEffect(Unit) { kotlinx.coroutines.delay(250); try { ok.requestFocus() } catch (_: Exception) {} }
    TvDialog({ open = false }) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(620.dp).background(C.Surface, RoundedCornerShape(18.dp)).padding(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Time to renew", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                soon.forEach { (a, at) ->
                    val days = Math.floorDiv(at - System.currentTimeMillis(), 86_400_000L)
                    val date = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(java.util.Date(at))
                    val host = a.server.removePrefix("http://").removePrefix("https://").substringBefore('/')
                    Text(
                        "${a.name} ($host) " + when {
                            at < System.currentTimeMillis() -> "expired on $date."
                            days < 1 -> "expires today ($date)."
                            else -> "expires in $days day${if (days == 1L) "" else "s"}, on $date."
                        },
                        color = if (at < System.currentTimeMillis()) C.Live else C.Gold, fontSize = 17.sp,
                    )
                }
                Text("This reminder shows each time you open Empire TV until the date moves on. Dates are in Settings → IPTV accounts.",
                    color = C.Muted, fontSize = 13.sp)
                Chip("OK", true, onClick = { open = false }, modifier = Modifier.focusRequester(ok))
            }
        }
    }
}
