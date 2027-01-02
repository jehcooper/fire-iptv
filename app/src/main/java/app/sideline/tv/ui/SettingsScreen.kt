package app.sideline.tv.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Account
import app.sideline.tv.data.AccountStatus
import app.sideline.tv.data.XtreamClient
import app.sideline.tv.sports.LeagueKind
import app.sideline.tv.sports.Team
import androidx.compose.foundation.lazy.grid.GridItemSpan
import app.sideline.tv.sports.Leagues
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.FocusRequester
import app.sideline.tv.ui.focusRequester
import java.util.UUID

@Composable
fun SettingsScreen() {
    val prefs = SidelineApp.prefs
    val accounts by prefs.accounts.collectAsState()
    val favLeagues by prefs.favLeagues.collectAsState()
    val autoFollow by prefs.autoFollowTeams.collectAsState()
    val spoilerFree by prefs.spoilerFree.collectAsState()
    val channels by SidelineApp.repo.channels.collectAsState()
    var editing by remember { mutableStateOf<Account?>(null) }
    var teamsFor by remember { mutableStateOf<String?>(null) }
    val confs by SidelineApp.scores.conferences.collectAsState()
    val favConfs by prefs.favConferences.collectAsState()
    SafeEffect(Unit) { SidelineApp.scores.loadConferences() }
    val subsOn by prefs.subsOn.collectAsState()
    val subsLang by prefs.subsLang.collectAsState()
    val osKey by prefs.osKey.collectAsState()
    val osUser by prefs.osUser.collectAsState()
    var editOs by remember { mutableStateOf(false) }
    var manageCats by remember { mutableStateOf<String?>(null) }
    var services by remember { mutableStateOf(false) }
    if (services) ServiceSettings { services = false }
    var editTmdb by remember { mutableStateOf(false) }
    var editTraktId by remember { mutableStateOf(false) }
    var editTraktSecret by remember { mutableStateOf(false) }
    var traktLogin by remember { mutableStateOf(false) }
    var editYoutube by remember { mutableStateOf(false) }
    var editOmdb by remember { mutableStateOf(false) }
    var editGuideUrl by remember { mutableStateOf(false) }
    var backupOpen by remember { mutableStateOf(false) }
    var phoneOpen by remember { mutableStateOf(false) }
    val status by SidelineApp.repo.accountStatus.collectAsState()
    SafeEffect(Unit) { SidelineApp.repo.checkAccounts() }
    var healthOpen by remember { mutableStateOf(false) }
    var diagnostics by remember { mutableStateOf(false) }
    var diagnosticLog by remember { mutableStateOf(false) }
    var speedTest by remember { mutableStateOf(false) }
    var leagueOptsFor by remember { mutableStateOf<String?>(null) }
    val omdbKey by prefs.omdbKey.collectAsState()
    val tmdbKey by prefs.tmdbKey.collectAsState()
    val hidden by prefs.hiddenCats.collectAsState()

    LazyColumn(
        contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 16.dp, bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        item {
            Column {
                SectionTitle("Set up from your phone")
                Text("Scan a QR code and change everything here (accounts, sports, channels, categories, keys, guide, display) " +
                    "with your phone's keyboard.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Chip("📱 Set up from phone", false, onClick = { phoneOpen = true })
            }
        }
        item {
            Column {
                SectionTitle("Phone remote")
                val addr = app.sideline.tv.data.PhoneRemote.address
                Text("Search your movies, series and channels from your phone — by voice too, with the microphone on your phone's keyboard — " +
                    "and press \"Play on TV\". Also where you upload profile pictures. The first time, the TV shows a 4-digit code to type on the phone.",
                    color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                if (addr == null) Text("The stick doesn't seem to be on a network.", color = C.Gold, fontSize = 14.sp)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    QrCode(addr, Modifier.size(140.dp))
                    Spacer(Modifier.width(18.dp))
                    Column {
                        Text("Scan, or open on a phone on the same Wi-Fi:", color = C.Muted, fontSize = 13.sp)
                        Text(addr, color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Tip: add it to your phone's home screen.", color = C.Faint, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        Chip("Forget paired phones", false, onClick = {
                            Confirm.ask("Forget paired phones?", "Each phone will need a new code to connect again.", "Forget", destructive = true) {
                                app.sideline.tv.data.PhoneRemote.forgetPhones()
                            }
                        })
                    }
                }
            }
        }
        item {
            Column {
                SectionTitle("IPTV accounts")
                Text("Add each subscription and choose what it supplies. Everything shows together.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items((accounts).distinctBy { it.id }, key = { it.id }) { a ->
                        val st = status[a.id]
                        FocusCard(onClick = { editing = a }, modifier = Modifier.width(300.dp).heightIn(min = 136.dp)) { _ ->
                            Column(Modifier.padding(16.dp)) {
                                Text(a.name, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(if (a.useLive) "Live channels" else null, if (a.useVod) "Movies & series" else null).joinToString(" + "),
                                    color = C.Accent, fontSize = 13.sp)
                                Text(a.server.removePrefix("http://").removePrefix("https://"), color = C.Faint, fontSize = 12.sp, maxLines = 1)
                                // Expiry from the provider: yellow within 7 days, red once expired.
                                val (line, col) = expiryLine(st)
                                Text(line, color = col, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                                if (st?.maxConnections != null) Text("${st.activeConnections ?: 0} of ${st.maxConnections} connections in use",
                                    color = C.Faint, fontSize = 12.sp)
                            }
                        }
                    }
                    item {
                        FocusCard(onClick = {
                            editing = Account(UUID.randomUUID().toString(), "Account ${accounts.size + 1}", "", "", "",
                                useLive = accounts.none { it.useLive }, useVod = accounts.none { it.useVod } || accounts.isEmpty())
                        }, modifier = Modifier.width(200.dp).height(110.dp)) { _ ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("＋ Add account", color = C.Accent, fontSize = 17.sp) }
                        }
                    }
                }
            }
        }

        item {
            Column {
                SectionTitle("Your leagues")
                Text("Scores for these show on the Sports and Home screens.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Leagues.all.groupBy { it.group }.forEach { (group, list) ->
                    Text(group, color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                        items((list).distinctBy { it.id }, key = { it.id }) { l -> Chip(l.name, l.id in favLeagues, onClick = { prefs.toggleLeague(l.id); SidelineApp.scores.refreshNow() }) }
                    }
                }
            }
        }

        item {
            Column {
                SectionTitle("Follow leagues")
                Text("For each league you've picked, choose what it shows, whether or not you follow a team in it.",
                    color = C.Muted, fontSize = 14.sp)
                val opts by prefs.leagueOpts.collectAsState()
                val picked = Leagues.all.filter { it.id in favLeagues } + confs.filter { it.id in favConfs }.map { Leagues.conferenceLeague(it) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items((picked).distinctBy { it.id }, key = { it.id }) { l ->
                        val on = listOf("standings" to "table", "live" to "live", "popups" to "pop-ups").filter { "${l.id}|${it.first}" in opts }.map { it.second }
                        Chip(if (on.isEmpty()) l.tag else "${l.tag}: ${on.joinToString(" · ")}", on.isNotEmpty(), onClick = { leagueOptsFor = l.id })
                    }
                }
            }
        }

        item {
            Column {
                SectionTitle("College football conferences")
                Text("Each conference you pick gets its own tab on the Sports screen with all its games.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items((confs).distinctBy { it.id }, key = { it.id }) { c ->
                        Chip(Leagues.conferenceName(c), c.id in favConfs, onClick = { prefs.toggleConference(c.id); SidelineApp.scores.refreshNow() })
                    }
                }
            }
        }

        item {
            Column {
                SectionTitle("Your teams")
                Text("Games involving these teams appear in My Teams.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                val teamLeagues = Leagues.all.filter { it.kind == LeagueKind.TEAM && (it.id in favLeagues || (it.id == "ncaaf" && favConfs.isNotEmpty())) }
                if (teamLeagues.isEmpty()) Text("Turn on a team league above first.", color = C.Faint)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items((teamLeagues).distinctBy { it.id }, key = { it.id }) { l -> Chip("Pick ${l.name} teams", false, onClick = { teamsFor = l.id }) }
                }
            }
        }

        item {
            Column {
                SectionTitle("Pop-ups & scores")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(if (autoFollow) "✓ Pop-ups for my teams' games" else "Pop-ups for my teams' games", autoFollow,
                        onClick = { prefs.setAutoFollowTeams(!autoFollow) })
                    Chip(if (spoilerFree) "✓ Spoiler-free (hide scores)" else "Spoiler-free (hide scores)", spoilerFree,
                        onClick = { prefs.setSpoilerFree(!spoilerFree) })
                }
                Text("You can also turn pop-ups on for any single game from the Sports screen.", color = C.Faint, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }

        item {
            Column {
                SectionTitle("Show or hide categories")
                Text("Hide categories you never watch. They also drop out of search and \"All\".", color = C.Muted, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    val hiddenCh by prefs.hiddenChannels.collectAsState()
                    Chip("Hidden channels (${hiddenCh.size})", false, onClick = { manageCats = "channels" })
                    listOf("live" to "Live TV", "vod" to "Movies", "series" to "Series").forEach { (k, label) ->
                        val n = hidden.count { it.startsWith("$k:") }
                        Chip(if (n > 0) "$label ($n hidden)" else label, false, onClick = { manageCats = k })
                    }
                }
            }
        }

        item {
            Column {
                SectionTitle("TV guide")
                val src by prefs.guideSource.collectAsState()
                val url by prefs.guideUrl.collectAsState()
                val status by app.sideline.tv.data.FullGuide.status.collectAsState()
                Text("The full guide covers about 2 days ahead and 12 hours back, and powers programme search. " +
                    "It downloads in the background, at most every 12 hours.", color = C.Muted, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Chip("Provider's full guide", src == "full", onClick = { prefs.setGuideSource("full"); app.sideline.tv.data.FullGuide.load(force = true) })
                    Chip("Custom guide address…", src == "custom", onClick = { editGuideUrl = true })
                    Chip("Basic (now & next only)", src == "basic", onClick = { prefs.setGuideSource("basic"); app.sideline.tv.data.FullGuide.clear() })
                }
                if (src == "custom" && url.isNotBlank()) Text("Address: $url", color = C.Faint, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Text(status, color = C.Faint, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (src != "basic") Chip("⟳ Refresh guide", false, onClick = { app.sideline.tv.data.FullGuide.load(force = true) })
                }
            }
        }

        item {
            Column {
                SectionTitle("Movie & series info")
                Chip("Where to Watch · region and subscriptions", false, onClick = { services = true })
                Text("Audience ratings (PG-13, TV-MA, 14A…) come from your provider when it has them. Otherwise they come from TMDB, " +
                    "which needs a free key. TMDB also fills in missing descriptions.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(if (tmdbKey.isBlank()) "Add TMDB key" else "TMDB: key saved", false, onClick = { editTmdb = true })
                    Chip(if (omdbKey.isBlank()) "Add OMDb key (IMDb ratings)" else "OMDb: key saved", false, onClick = { editOmdb = true })
                }
                Text("An OMDb key adds IMDb, Rotten Tomatoes and Metacritic scores to title pages when available.", color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }

        item {
            Column {
                SectionTitle("Your country (official highlights)")
                val country by prefs.country.collectAsState()
                val cur = country.ifBlank { "CA" }
                Text("Recaps and goal videos come from official sources first: the league's own channel, then the official " +
                    "broadcaster where you are (e.g. Sportsnet and TSN in Canada). Only videos allowed to play in your country are picked.",
                    color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
                    items(app.sideline.tv.data.Recaps.COUNTRIES.size) { i ->
                        val (code, name) = app.sideline.tv.data.Recaps.COUNTRIES[i]
                        Chip(name, cur == code, onClick = { prefs.setCountry(code) })
                    }
                }
                Text("Official broadcasters for ${app.sideline.tv.data.Recaps.COUNTRIES.firstOrNull { it.first == cur }?.second ?: cur}: " +
                    app.sideline.tv.data.Recaps.BROADCASTERS[cur].orEmpty().joinToString(", "), color = C.Faint, fontSize = 12.sp)
            }
        }

        item {
            Column {
                SectionTitle("YouTube (game recaps)")
                val yk by prefs.youtubeKey.collectAsState()
                Text("Finished games get a ▶ Recap button that finds the official highlight video and plays it here. " +
                    "It needs a free YouTube key (about 100 recap searches a day).", color = C.Muted, fontSize = 14.sp)
                Text("One-time setup, easiest from your phone: console.cloud.google.com → create a project → APIs & Services → Library → " +
                    "enable \"YouTube Data API v3\" → Credentials → Create credentials → API key. Paste it here or in \"Set up from phone\" → Keys.",
                    color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(8.dp))
                Chip(if (yk.isBlank()) "Add YouTube key" else "YouTube key ✓ (change)", yk.isNotBlank(), onClick = { editYoutube = true })
            }
        }

        item {
            Column {
                SectionTitle("Trakt")
                val token by prefs.traktToken.collectAsState()
                val user by prefs.traktUser.collectAsState()
                val cid by prefs.traktClientId.collectAsState()
                val secret by prefs.traktSecret.collectAsState()
                val syncAll by prefs.traktSyncAll.collectAsState()
                Text("Keep track of what you watch on trakt.tv: watching now, watched episodes and movies (from about 80% through), " +
                    "your ratings, your watchlist (both ways), where you stopped (carry on from any device), Up Next on Home, " +
                    "and a pop-up when a new episode of a show you follow reaches your library.",
                    color = C.Muted, fontSize = 14.sp)
                Text("This Trakt account belongs to the profile \"${app.sideline.tv.data.Profiles.current.name}\". Each profile can connect its own. " +
                    "Other people must first be invited to your Trakt app: developer.trakt.tv/apps → Empire TV → invite their Trakt username " +
                    "(a test app allows you plus 16 people).",
                    color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Text("One-time setup, on a phone or computer: sign in at developer.trakt.tv/apps (connect your GitHub account once when asked), " +
                    "create an app named Empire TV and copy its Client ID here (easiest with \"Set up from phone\"). New Trakt apps have no " +
                    "Client Secret — that's normal; only add one if your app is older and shows one.",
                    color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(if (cid.isBlank()) "Add Client ID" else "Client ID ✓", false, onClick = { editTraktId = true })
                    Chip(if (secret.isBlank()) "Client Secret (older apps only)" else "Client Secret ✓", false, onClick = { editTraktSecret = true })
                    if (token.isBlank()) Chip("Connect Trakt", cid.isNotBlank(), onClick = { traktLogin = true })
                    else Chip("Disconnect ${user.ifBlank { "Trakt" }}", false, onClick = {
                        Confirm.ask("Disconnect Trakt?", "Nothing is deleted on Trakt; Empire TV just stops syncing.", "Disconnect", destructive = true) { app.sideline.tv.data.Trakt.signOut() }
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Chip(if (syncAll) "Sync: every title" else "Sync: only titles I choose", syncAll, onClick = { prefs.setTraktSyncAll(!syncAll) })
                }
                if (token.isNotBlank()) {
                    val sync by app.sideline.tv.data.Trakt.syncState.collectAsState()
                    val last = if (sync.success == 0L) "Waiting for first sync" else
                        "Last sync " + java.text.SimpleDateFormat("MMM d, h:mm:ss a", java.util.Locale.getDefault())
                            .format(java.util.Date(sync.success))
                    val watchlist by prefs.watchlist.collectAsState()
                    val baseline = prefs.wlLastLocal
                    val edits = (watchlist.toSet() - baseline).size + (baseline - watchlist.toSet()).size
                    Text("$last  ·  ${sync.pending} playback updates pending  ·  $edits My List edits pending",color=C.Muted,fontSize=14.sp)
                    if (sync.missing > 0) Text("${sync.missing} next episodes unavailable in your library",color=C.Muted,fontSize=14.sp)
                    if (sync.error.isNotBlank()) Text(sync.error, color=C.Gold, fontSize=14.sp)
                    Chip(if (sync.running) "Syncing…" else "Sync Now", false, onClick = {
                        if (!sync.running) app.sideline.tv.data.Trakt.syncNow()
                    })
                }
                Text(if (syncAll) "Every movie and series syncs. To leave one out: ≡ on it → \"Trakt: leave this title out\"."
                    else "Only titles you switch on sync (≡ on a title → \"Trakt: sync this title\").",
                    color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                if (token.isNotBlank()) Text("Connected" + (if (user.isNotBlank()) " as $user" else "") +
                    (if (syncAll) " · ${prefs.traktExclude.collectAsState().value.size} titles left out" else " · ${prefs.traktSync.collectAsState().value.size} titles syncing"),
                    color = C.Accent, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }

        item {
            Column {
                SectionTitle("Subtitles (movies & series)")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(if (subsOn) "✓ Subtitles on" else "Subtitles off", subsOn, onClick = { prefs.setSubsOn(!subsOn) })
                }
                val currentSize by prefs.subsSize.collectAsState()
                Text("Subtitle size", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    app.sideline.tv.data.subtitleSizes.keys.forEach { size ->
                        Chip(size, currentSize == size, onClick = { prefs.setSubsSize(size) })
                    }
                }
                Text("Language:", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items(listOf("en" to "English", "fr" to "French", "es" to "Spanish", "hi" to "Hindi", "de" to "German", "pt-br" to "Portuguese", "ar" to "Arabic")) { (code, name) ->
                        Chip(name, subsLang == code, onClick = { prefs.setSubsLang(code) })
                    }
                }
                Text(
                    "Subtitles built into the video are used first. If there are none, they're fetched from OpenSubtitles.com, " +
                        "which needs a free API key (5 downloads a day; 20 with a free account). " +
                        "While watching a movie or episode, press ▲ for now playing & subtitles.",
                    color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(8.dp))
                Chip(if (osKey.isBlank()) "Add OpenSubtitles key" else "OpenSubtitles: key saved${if (osUser.isNotBlank()) " · $osUser" else ""}", false,
                    onClick = { editOs = true })
            }
        }

        item {
            Column {
                SectionTitle("Diagnostics centre")
                Text("Check your last playback session or scan a summary to share from your phone.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Chip("Provider health", false, onClick = { healthOpen = true })
                Spacer(Modifier.height(6.dp))
                Chip("Playback report & QR code", false, onClick = { diagnostics = true })
                Spacer(Modifier.height(14.dp))
                SectionTitle("Speed test")
                Text("Checks your Wi-Fi, how quickly the internet and your provider respond, your download headroom, and how a live " +
                    "channel behaves, then suggests fixes. Takes about 30 seconds and briefly uses your live connection.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Chip("▶ Run speed test", false, onClick = { speedTest = true })
            }
        }

        item {
            Column {
                SectionTitle("Navigation motion")
                val glide by prefs.glide.collectAsState()
                val context = androidx.compose.ui.platform.LocalContext.current
                val scale = remember(context) {
                    runCatching { android.provider.Settings.Global.getFloat(context.contentResolver,
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrNull()
                }
                Text(when {
                    scale == 0f -> "System animations are off. Movement may appear instant."
                    glide -> "Glide moves the gold outline and scrolls shelves earlier. Try Movies → Featured."
                    else -> "Classic keeps the Beta 18 highlight and scrolls at the edge."
                }, color = C.Muted, fontSize = 14.sp)
                Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Chip("Glide", glide, { prefs.setGlide(true) })
                    Chip("Classic", !glide, { prefs.setGlide(false) })
                }
                Spacer(Modifier.height(10.dp))
                SectionTitle("Theme")
                val cur by prefs.theme.collectAsState()
                Text("Colour scheme for the whole app. Cinema Gold is the default.", color = C.Muted, fontSize = 14.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items((Themes.all).distinctBy { it.id }, key = { it.id }) { t -> ThemeCard(t, t.id == cur) { prefs.setTheme(t.id) } }
                }
            }
        }

        item {
            Column {
                SectionTitle("Font")
                val curF by prefs.font.collectAsState()
                Text("Text style for the whole app. Each one is sized so titles fit the same way.", color = C.Muted, fontSize = 14.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                    items((Fonts.all).distinctBy { it.id }, key = { it.id }) { f -> FontCard(f, f.id == curF) { prefs.setFont(f.id) } }
                }
            }
        }

        item {
            Column {
                SectionTitle("Player panels")
                val t by prefs.panelTransparency.collectAsState()
                Text("How see-through the channel list, games and subtitle panels are while something plays.", color = C.Muted, fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Chip("− 5%", false, onClick = { prefs.setPanelTransparency(t - 5) })
                    // Preview swatch: the panel colour at this level over a stand-in "picture".
                    Box(Modifier.width(150.dp).height(40.dp).clip(RoundedCornerShape(8.dp))
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFE85D3A), Color(0xFF3A8EE8), Color(0xFF3AE87A))))) {
                        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = (100 - t) / 100f)), contentAlignment = Alignment.Center) {
                            Text("$t% see-through", color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Chip("+ 5%", false, onClick = { prefs.setPanelTransparency(t + 5) })
                    Chip("Default (30%)", t == 30, onClick = { prefs.setPanelTransparency(30) })
                }
                Text("0% = solid · 100% = fully see-through (text can be hard to read over a busy picture).", color = C.Faint, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }

        item {
            Column {
                SectionTitle("Score pop-ups")
                val t by prefs.popupTransparency.collectAsState()
                Text("How see-through the score pop-ups are (goals, game starting…).", color = C.Muted, fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Chip("− 5%", false, onClick = { prefs.setPopupTransparency(t - 5) })
                    Box(Modifier.width(150.dp).height(40.dp).clip(RoundedCornerShape(8.dp))
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFE85D3A), Color(0xFF3A8EE8), Color(0xFF3AE87A))))) {
                        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = (100 - t) / 100f)), contentAlignment = Alignment.Center) {
                            Text("$t% see-through", color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Chip("+ 5%", false, onClick = { prefs.setPopupTransparency(t + 5) })
                    Chip("Default (10%)", t == 10, onClick = { prefs.setPopupTransparency(10) })
                    Chip("Show a test pop-up", false, onClick = { SidelineApp.scores.testAlert() })
                }
            }
        }

        item {
            Column {
                SectionTitle("Backup & restore")
                Text("Save everything you've set up (accounts, favourites, hidden and renamed channels, teams, reminders, progress, keys) " +
                    "to your phone or computer, or restore it after a reset.", color = C.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Chip("Open backup page", false, onClick = { backupOpen = true })
            }
        }

        item {
            Column {
                SectionTitle("About")
                val catchup = when {
                    channels.isEmpty() -> "Not checked yet (no channels loaded)"
                    SidelineApp.repo.catchupAvailable -> "Yes. ${channels.count { it.hasArchive }} channels support catch-up (look for the CATCH-UP tag)"
                    else -> "No. Your live provider doesn't offer catch-up"
                }
                Text("Empire TV build ${buildNumber(androidx.compose.ui.platform.LocalContext.current)}", color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Catch-up: $catchup", color = C.Muted, fontSize = 14.sp)
                Text("Memory the app may use: ${Runtime.getRuntime().maxMemory() / (1024 * 1024)} MB", color = C.Faint, fontSize = 13.sp)
                Text("Scores come from ESPN's public feed. It's unofficial and may change.", color = C.Faint, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Chip("⟳ Reload channels & movies", false, onClick = { SidelineApp.repo.refresh() })
                // Problem log: crashes and background problems, so they can be fixed.
                val problems by app.sideline.tv.data.CrashLog.entries.collectAsState()
                var showLog by remember { mutableStateOf(false) }
                Spacer(Modifier.height(14.dp))
                Text("Problem log", color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                val crashes = problems.count { it.kind.startsWith("Crash") }
                Text(if (problems.isEmpty()) "No problems recorded."
                    else "${problems.size} recorded (${crashes} crash" + (if (crashes == 1) "" else "es") + "). Latest: " +
                        java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(problems.first().time)) +
                        " · build ${problems.first().build}. Open it and send a photo, or open the phone remote page.",
                    color = if (crashes > 0) C.Gold else C.Muted, fontSize = 14.sp)
                if (problems.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Chip("View problem log", false, onClick = { showLog = true })
                    Chip("Clear", false, onClick = { app.sideline.tv.data.CrashLog.clear() })
                }
                if (showLog) ProblemLogDialog { showLog = false }
            }
        }
    }

    editing?.let { a -> AccountEditor(a, isNew = accounts.none { it.id == a.id }, onDone = { editing = null }) }
    teamsFor?.let { id -> TeamPicker(id) { teamsFor = null } }
    if (editOs) OpenSubtitlesEditor { editOs = false }
    manageCats?.let { k -> if (k == "channels") HiddenChannels { manageCats = null } else CategoryManager(k) { manageCats = null } }
    if (editTmdb) KeyEditor(
        "TMDB (The Movie Database)",
        "Free key: sign up at themoviedb.org, then Settings → API → create a key (personal use). Paste either the API Key or the API Read Access Token.",
        "TMDB API key or Read Access Token", prefs.tmdbKey.value, { prefs.setTmdbKey(it) },
    ) { editTmdb = false }
    if (backupOpen) BackupDialog { backupOpen = false }
    if (editTraktId) KeyEditor("Trakt Client ID", "From developer.trakt.tv/apps → Empire TV → Client ID.", "Client ID",
        prefs.traktClientId.value, { prefs.setTraktApp(it, prefs.traktSecret.value) }) { editTraktId = false }
    if (editTraktSecret) KeyEditor("Trakt Client Secret", "Only for Trakt apps made before October 2026 that show a Client Secret. Leave empty otherwise.", "Client Secret",
        prefs.traktSecret.value, { prefs.setTraktApp(prefs.traktClientId.value, it) }) { editTraktSecret = false }
    if (traktLogin) TraktLoginDialog { traktLogin = false }
    if (editYoutube) KeyEditor("YouTube key", "From console.cloud.google.com → Credentials (YouTube Data API v3 enabled).", "API key",
        prefs.youtubeKey.value, { prefs.setYoutubeKey(it) }) { editYoutube = false }
    if (phoneOpen) BackupDialog(setup = true) { phoneOpen = false }
    if (healthOpen) ProviderHealthDialog { healthOpen = false }
    if (diagnostics) DiagnosticsDialog(
        onDone = { diagnostics = false },
        speed = { diagnostics = false; speedTest = true },
        log = { diagnostics = false; diagnosticLog = true })
    if (diagnosticLog) ProblemLogDialog { diagnosticLog = false }
    if (speedTest) SpeedTestDialog { speedTest = false }
    leagueOptsFor?.let { LeagueOptionsDialog(it) { leagueOptsFor = null } }
    if (editGuideUrl) KeyEditor(
        "Custom TV guide (XMLTV)",
        "Paste the address of an XMLTV guide (.xml or .xml.gz). Channels are matched by their guide id, so it must use the same ids as your provider. Catch-up from this guide may be off by the time-zone difference.",
        "Guide address (http…)", prefs.guideUrl.value, { prefs.setGuideUrl(it); prefs.setGuideSource("custom"); app.sideline.tv.data.FullGuide.load(force = true) },
    ) { editGuideUrl = false }
    if (editOmdb) KeyEditor(
        "OMDb (IMDb ratings)",
        "Free key: go to omdbapi.com → API Key → choose FREE, enter your email, and click the activation link they send. Then paste the key here.",
        "OMDb API key", prefs.omdbKey.value, { prefs.setOmdbKey(it) },
    ) { editOmdb = false }
}

/**
 * A setting you type into. Moving onto it never opens the keyboard: it's a button showing the current value,
 * and OK opens a small window with the keyboard.
 */
@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, modifier: Modifier = Modifier) {
    var editing by remember { mutableStateOf(false) }
    FocusCard(onClick = { editing = true }, modifier = modifier.fillMaxWidth(), scaleOnFocus = 1.01f, shape = RoundedCornerShape(10.dp)) { f ->
        Column(
            Modifier.fillMaxWidth().border(1.5.dp, if (f) C.Accent else C.Surface2, RoundedCornerShape(10.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(label, color = if (f) C.Accent else C.Muted, fontSize = 12.sp)
            Text(
                when {
                    value.isBlank() -> "Not set · press OK to type"
                    secret -> "•".repeat(value.length.coerceAtMost(16))
                    else -> value
                },
                color = if (value.isBlank()) C.Faint else C.Text, fontSize = 16.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
    if (editing) SearchDialog(
        initial = value, title = label, placeholder = label, actionLabel = "Done", secret = secret,
        onSearch = { onChange(it); editing = false }, onDismiss = { editing = false },
    )
}

@Composable
private fun AccountEditor(start: Account, isNew: Boolean, onDone: () -> Unit) {
    val prefs = SidelineApp.prefs
    var a by remember { mutableStateOf(start) }
    var status by remember { mutableStateOf<AccountStatus?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberSafeScope()
    val firstField = remember { FocusRequester() }
    TvDialog(onDone) {
        val window = androidx.compose.ui.platform.LocalWindowInfo.current
        SafeEffect(window) {
            while (!window.isWindowFocused || !firstField.tryFocus()) androidx.compose.runtime.withFrameNanos { }
        }

    Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.96f)), contentAlignment = Alignment.Center) {
        LazyColumn(
            Modifier.width(720.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface),
            contentPadding = PaddingValues(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(if (isNew) "Add IPTV account" else "Edit ${start.name}", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
            item { Field("Nickname (e.g. Live TV, Movies)", a.name, { a = a.copy(name = it) }, modifier = Modifier.focusRequester(firstField)) }
            item { Field("Server address (e.g. http://example.com:8080)", a.server, { a = a.copy(server = it.trim()) }) }
            item { Field("Username", a.username, { a = a.copy(username = it.trim()) }) }
            item { Field("Password", a.password, { a = a.copy(password = it.trim()) }, secret = true) }
            item {
                Column {
                    Text("This account supplies:", color = C.Muted, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        Chip(if (a.useLive) "✓ Live channels" else "Live channels", a.useLive, onClick = { a = a.copy(useLive = !a.useLive) })
                        Chip(if (a.useVod) "✓ Movies & series" else "Movies & series", a.useVod, onClick = { a = a.copy(useVod = !a.useVod) })
                    }
                }
            }
            item {
                Column {
                    Text("Live stream format (try HLS if channels stutter):", color = C.Muted, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        Chip("MPEG-TS (default)", a.liveFormat == "ts", onClick = { a = a.copy(liveFormat = "ts") })
                        Chip("HLS (m3u8)", a.liveFormat == "m3u8", onClick = { a = a.copy(liveFormat = "m3u8") })
                    }
                }
            }
            item {
                status?.let { s ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Surface2).padding(14.dp)) {
                        Text(if (s.ok) "✓ Connected" else "✗ Problem", color = if (s.ok) C.Accent else C.Live, fontWeight = FontWeight.Bold)
                        Text(s.message, color = C.Text, fontSize = 14.sp)
                        s.expires?.let { Text("Expires: $it", color = C.Muted, fontSize = 13.sp) }
                        s.maxConnections?.let { Text("Devices allowed at once: $it", color = C.Muted, fontSize = 13.sp) }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(if (testing) "Testing…" else "Test & save", true, onClick = {
                        if (testing) return@Chip
                        testing = true
                        scope.launch {
                            val s = XtreamClient(a).login()
                            status = s
                            testing = false
                            if (s.ok) {
                                prefs.saveAccount(a)
                                SidelineApp.repo.refresh()
                                onDone()
                            }
                        }
                    })
                    Chip("Save without testing", false, onClick = { prefs.saveAccount(a); SidelineApp.repo.refresh(); onDone() })
                    if (!isNew) Chip("Delete", false, onClick = {
                        Confirm.ask("Delete the account \"${start.name}\"?", "Its channels, movies and series disappear from the app.", "Delete", destructive = true) {
                            prefs.deleteAccount(a.id); SidelineApp.repo.refresh(); onDone()
                        }
                    })
                    Chip("Cancel", false, onClick = onDone)
                }
            }
        }
    }
    }
}

@Composable
internal fun TeamPicker(leagueId: String, onDone: () -> Unit) {
    val prefs = SidelineApp.prefs
    val teamsMap by SidelineApp.scores.teams.collectAsState()
    val fav by prefs.favTeams.collectAsState()
    val league = Leagues.byId(leagueId)
    val confs by SidelineApp.scores.conferences.collectAsState()
    SafeEffect(leagueId) { SidelineApp.scores.loadTeams(leagueId) }
    TvDialog(onDone) {
    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 32.dp)) {
            Text("${league?.name ?: ""} teams", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Select to add or remove. Press Back when done.", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 12.dp))
            val teams = teamsMap[leagueId]
            if (teams == null) { Text("Loading teams…", color = C.Muted); return@Column }
            if (teams.isEmpty()) { Text("Couldn't load teams right now. Try again later.", color = C.Muted); return@Column }
            // College football: show teams under their conference headings.
            val sections: List<Pair<String, List<Team>>> =
                if (leagueId == "ncaaf" && confs.any { it.teams.isNotEmpty() }) confs.filter { it.teams.isNotEmpty() }.map { it.name to it.teams }
                else listOf("" to teams)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(200.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp),
            ) {
                sections.forEach { (title, list) ->
                    if (title.isNotBlank()) item(key = "h-$title", span = { GridItemSpan(maxLineSpan) }) {
                        Text(title, color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                    }
                    items((list).distinctBy { "$title-${it.id}" }, key = { "$title-${it.id}" }) { t ->
                        val on = "$leagueId|${t.id}" in fav
                        FocusCard(onClick = {
                            Confirm.ask(if (on) "Remove ${t.name} from your teams?" else "Add ${t.name} to your teams?",
                                yes = if (on) "Remove" else "Add", destructive = on) { prefs.toggleTeam(leagueId, t.id) }
                        }, modifier = Modifier.height(72.dp)) { _ ->
                            Row(
                                Modifier.fillMaxSize().background(if (on) C.hex(t.color).copy(alpha = 0.45f) else C.Surface).padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(model = t.logo, contentDescription = null, modifier = Modifier.size(44.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(t.name, color = C.Text, fontSize = 14.sp, maxLines = 2, modifier = Modifier.weight(1f))
                                if (on) Text("★", color = C.Gold, fontSize = 18.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun OpenSubtitlesEditor(onDone: () -> Unit) {
    val prefs = SidelineApp.prefs
    var key by remember { mutableStateOf(prefs.osKey.value) }
    var user by remember { mutableStateOf(prefs.osUser.value) }
    var pass by remember { mutableStateOf(prefs.osPass.value) }
    val firstField = remember { FocusRequester() }
    TvDialog(onDone) {
        val window = androidx.compose.ui.platform.LocalWindowInfo.current
        SafeEffect(window) {
            while (!window.isWindowFocused || !firstField.tryFocus()) androidx.compose.runtime.withFrameNanos { }
        }
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.96f)), contentAlignment = Alignment.Center) {
            LazyColumn(
                Modifier.width(720.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface),
                contentPadding = PaddingValues(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Text("OpenSubtitles", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                item {
                    Text("Get a free key: sign up at opensubtitles.com, then open your profile → API consumers → New consumer, and copy the API key.",
                        color = C.Muted, fontSize = 14.sp)
                }
                item { Field("API key (required)", key, { key = it.trim() }, modifier = Modifier.focusRequester(firstField)) }
                item { Field("Username (optional, raises the daily limit to 20)", user, { user = it.trim() }) }
                item { Field("Password (optional)", pass, { pass = it }, secret = true) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Chip("Save", true, onClick = { prefs.setOpenSubtitles(key, user, pass); onDone() })
                        Chip("Cancel", false, onClick = onDone)
                    }
                }
            }
        }
    }
}

/** Tick/untick categories to show or hide them. */
@Composable
private fun CategoryManager(kind: String, onDone: () -> Unit) {
    val prefs = SidelineApp.prefs
    val repo = SidelineApp.repo
    val hidden by prefs.hiddenCats.collectAsState()
    val cats by when (kind) {
        "live" -> repo.liveCategories
        "vod" -> repo.vodCategories
        else -> repo.seriesCategories
    }.collectAsState()
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f))) {
            Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 32.dp)) {
                Text(when (kind) { "live" -> "Live TV categories"; "vod" -> "Movie categories"; else -> "Series categories" },
                    color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("✓ = shown. Select to switch. Back when done.", color = C.Muted, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 10.dp)) {
                    Chip("Show all", false, onClick = { prefs.showAllCats("$kind:") }, modifier = Modifier.focusRequester(first))
                    Chip("Hide all", false, onClick = {
                        Confirm.ask("Hide every category here?", yes = "Hide all", destructive = true) {
                            cats.forEach { c -> val k = "$kind:${c.accountId}:${c.id}"; if (k !in hidden) prefs.toggleHidden(k) }
                        }
                    })
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(260.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp),
                ) {
                    items((cats).distinctBy { "${it.accountId}:${it.id}" }, key = { "${it.accountId}:${it.id}" }) { c ->
                        val k = "$kind:${c.accountId}:${c.id}"
                        val shown = k !in hidden
                        Chip(if (shown) "✓ ${c.name}" else c.name, shown, onClick = {
                            if (shown) Confirm.ask("Hide \"${c.name}\"?", yes = "Hide", destructive = true) { prefs.toggleHidden(k) }
                            else prefs.toggleHidden(k)
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyEditor(title: String, help: String, label: String, current: String, save: (String) -> Unit, onDone: () -> Unit) {
    var key by remember { mutableStateOf(current) }
    val firstField = remember { FocusRequester() }
    TvDialog(onDone) {
        val window = androidx.compose.ui.platform.LocalWindowInfo.current
        SafeEffect(window) {
            while (!window.isWindowFocused || !firstField.tryFocus()) androidx.compose.runtime.withFrameNanos { }
        }
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.96f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(720.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(help, color = C.Muted, fontSize = 14.sp)
                Field(label, key, { key = it.trim() }, modifier = Modifier.focusRequester(firstField))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("Save", true, onClick = { save(key); onDone() })
                    Chip("Cancel", false, onClick = onDone)
                }
            }
        }
    }
}

/** Channels hidden with Menu → Hide. Select one to show it again. */
@Composable
private fun HiddenChannels(onDone: () -> Unit) {
    val prefs = SidelineApp.prefs
    val hidden by prefs.hiddenChannels.collectAsState()
    val list = remember(hidden) { SidelineApp.repo.hiddenChannelList() }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f))) {
            Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 32.dp)) {
                Text("Hidden channels", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Select a channel to show it again. Back when done.", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp))
                if (list.isEmpty()) Text("No hidden channels.", color = C.Faint)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(260.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp),
                ) {
                    items((list).distinctBy { it.key }, key = { it.key }) { c -> Chip("↺ ${c.name}", false, onClick = { prefs.toggleHiddenChannel(c.key) }) }
                }
            }
        }
    }
}

/** Shows the web address to open on a phone/computer; the little web server runs only while this is open. */
@Composable
private fun BackupDialog(setup: Boolean = false, onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val status by app.sideline.tv.data.Backup.status.collectAsState()
    var address by remember { mutableStateOf<String?>(null) }
    val close = remember { FocusRequester() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        address = app.sideline.tv.data.Backup.start(ctx, setup)
        onDispose { app.sideline.tv.data.Backup.stop() }
    }
    SafeEffect(Unit) { delay(200); try { close.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(760.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (setup) "Set up from your phone" else "Backup & restore", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                val a = address
                if (a == null) {
                    Text(status.ifBlank { "Couldn't start the backup page." }, color = C.Live, fontSize = 15.sp)
                } else {
                    Text("On a phone or computer connected to the same Wi-Fi:", color = C.Muted, fontSize = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Scan with a phone camera to open the page directly.
                        QrCode(a, Modifier.size(170.dp))
                        Spacer(Modifier.width(24.dp))
                        Column {
                            Text("Scan with your phone's camera", color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("or type this address:", color = C.Muted, fontSize = 14.sp)
                            Text(a, color = C.Accent, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    Text(if (setup) "Each page there has its own Save button; changes show on the TV straight away. " +
                        "The page only works while this screen is open, and shows your logins, so only open it on your own phone."
                        else "There you can download a backup file, or upload one to restore (which restarts Empire TV). " +
                        "The page only works while this screen is open.", color = C.Muted, fontSize = 14.sp)
                    if (status.isNotBlank()) Text(status, color = C.Gold, fontSize = 15.sp)
                }
                Chip("Done", true, onClick = onDone, modifier = Modifier.focusRequester(close))
            }
        }
    }
}

@Composable
private fun SpeedTestDialog(onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val progress by app.sideline.tv.data.SpeedTest.progress.collectAsState()
    var result by remember { mutableStateOf<app.sideline.tv.data.SpeedTest.Result?>(null) }
    val close = remember { FocusRequester() }
    SafeEffect(Unit) {
        // Test the channel you watch most: most recent, else first favourite, else any.
        val repo = SidelineApp.repo
        val ch = SidelineApp.prefs.recentChannels.value.firstNotNullOfOrNull { repo.channel(it) }
            ?: SidelineApp.prefs.orderedFavs().firstNotNullOfOrNull { repo.channel(it) }
        result = app.sideline.tv.data.SpeedTest.run(ctx, ch)
    }
    SafeEffect(Unit) { delay(200); try { close.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(820.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Speed test", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Chip(if (result == null) "Cancel" else "Done", result != null, onClick = onDone, modifier = Modifier.focusRequester(close))
                }
                val r = result
                if (r == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(progress.ifBlank { "Starting…" }, color = C.Muted, fontSize = 15.sp)
                    }
                } else {
                    LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
                        items(r.lines) { l ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val (dot, col) = when (l.grade) {
                                    app.sideline.tv.data.SpeedTest.Grade.GOOD -> "●" to C.Accent
                                    app.sideline.tv.data.SpeedTest.Grade.OK -> "●" to C.Gold
                                    app.sideline.tv.data.SpeedTest.Grade.POOR -> "●" to C.Live
                                    app.sideline.tv.data.SpeedTest.Grade.INFO -> "○" to C.Muted
                                }
                                Text(dot, color = col, fontSize = 16.sp, modifier = Modifier.width(24.dp))
                                Text(l.title, color = C.Muted, fontSize = 15.sp, modifier = Modifier.width(230.dp))
                                Text(l.value, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(170.dp))
                                Text(l.note, color = C.Faint, fontSize = 13.sp, maxLines = 1)
                            }
                        }
                        item { Text("What to do", color = C.Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp)) }
                        items(r.advice) { a -> Text("• $a", color = C.Text, fontSize = 14.sp) }
                    }
                }
            }
        }
    }
}

/** Black-on-white QR code for [text] (with the quiet margin scanners need). */
@Composable
internal fun QrCode(text: String, modifier: Modifier = Modifier) {
    val bitmap = remember(text) {
        try {
            val hints = mapOf(com.google.zxing.EncodeHintType.MARGIN to 2,
                com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
            val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, hints)
            val size = m.width
            val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.RGB_565).asImageBitmap()
        } catch (e: Exception) { null }
    } ?: return
    androidx.compose.foundation.Image(
        bitmap = bitmap, contentDescription = "QR code for $text",
        // Crisp square modules: no smoothing when scaling the tiny bitmap up.
        filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
        modifier = modifier.clip(RoundedCornerShape(8.dp)),
    )
}

/** On/off choices for one followed league. */
@Composable
private fun LeagueOptionsDialog(leagueId: String, onDone: () -> Unit) {
    val prefs = SidelineApp.prefs
    val opts by prefs.leagueOpts.collectAsState()
    val l = Leagues.byId(leagueId)
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.96f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(620.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Follow ${l?.name ?: leagueId}", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                val choices = listOf(
                    Triple("standings", "League table on Home", "Live standings with 'if it ended now' moves"),
                    Triple("live", "Its live games on Home", "Shown in the My Teams & followed games row"),
                    Triple("popups", "Score pop-ups for all its games", "Start, score and final pop-ups (no score pop-ups for basketball)"),
                )
                choices.forEachIndexed { i, (key, label, help) ->
                    val on = "$leagueId|$key" in opts
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Chip(if (on) "✓ $label" else label, on, onClick = { prefs.toggleLeagueOpt(leagueId, key) },
                            modifier = if (i == 0) Modifier.focusRequester(first) else Modifier)
                        Spacer(Modifier.width(12.dp))
                        Text(help, color = C.Faint, fontSize = 12.sp)
                    }
                }
                Chip("Done", false, onClick = onDone)
            }
        }
    }
}

/** Trakt sign-in: shows a code to enter at trakt.tv/activate (QR opens the page), then waits. */
@Composable
private fun TraktLoginDialog(onDone: () -> Unit) {
    var code by remember { mutableStateOf<app.sideline.tv.data.Trakt.DeviceCode?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    val status by app.sideline.tv.data.Trakt.status.collectAsState()
    val close = remember { FocusRequester() }
    SafeEffect(Unit) {
        val dc = app.sideline.tv.data.Trakt.startSignIn()
        if (dc == null) { result = app.sideline.tv.data.Trakt.status.value.ifBlank { "Couldn't start sign-in. Check the Client ID." }; return@SafeEffect }
        code = dc
        result = if (app.sideline.tv.data.Trakt.waitForSignIn(dc)) "✓ Connected to Trakt. Your watchlist and progress will sync in a minute."
            else app.sideline.tv.data.Trakt.status.value.ifBlank { "The code expired or was refused. Try again." }
    }
    SafeEffect(Unit) { delay(200); try { close.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(760.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Connect Trakt", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                val c = code
                when {
                    result != null -> Text(result!!, color = if (result!!.startsWith("✓")) C.Accent else C.Gold, fontSize = 16.sp)
                    c == null -> Text("Asking Trakt for a code…", color = C.Muted, fontSize = 15.sp)
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        QrCode(c.url, Modifier.size(160.dp))
                        Spacer(Modifier.width(24.dp))
                        Column {
                            Text("On your phone, open", color = C.Muted, fontSize = 15.sp)
                            Text(c.url.removePrefix("https://"), color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("and enter this code:", color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                            Text(c.userCode, color = C.Text, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
                            Text("Waiting for you to approve…", color = C.Faint, fontSize = 13.sp)
                        }
                    }
                }
                Chip(if (result != null) "Done" else "Cancel", result != null, onClick = onDone, modifier = Modifier.focusRequester(close))
            }
        }
    }
}

/** A small preview of a theme: its background, a panel, and its accent colour on a button and outline. */
@Composable
private fun ThemeCard(t: Palette, selected: Boolean, onClick: () -> Unit) {
    FocusCard(onClick = onClick, modifier = Modifier.width(150.dp), shape = RoundedCornerShape(12.dp), scaleOnFocus = 1.05f) { _ ->
        Column(Modifier.background(Color(t.bg)).padding(10.dp)) {
            Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(8.dp)).background(Color(t.surface))
                .border(2.dp, Color(t.accent), RoundedCornerShape(8.dp)), contentAlignment = Alignment.BottomStart) {
                Text("Resume", color = Color(t.onAccent), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(50)).background(Color(t.accent)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text(t.name, color = Color(t.text), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                if (selected) Text("✓", color = Color(t.accent), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** "Expires 14 Dec 2026 · 20 days left" and its colour (normal / yellow within 7 days / red when expired). */
@Composable
fun expiryLine(st: app.sideline.tv.data.AccountStatus?): Pair<String, Color> {
    if (st == null) return "Checking expiry date…" to C.Faint
    if (!st.ok && st.expiresAt == null) return st.message to C.Live
    val at = st.expiresAt ?: return "No expiry date given" to C.Muted
    val days = Math.floorDiv(at - System.currentTimeMillis(), 86_400_000L)
    val date = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(at))
    return when {
        at < System.currentTimeMillis() -> "Expired $date" to C.Live
        days < 1 -> "Expires today ($date)" to C.Gold
        days <= 7 -> "Expires $date · $days day${if (days == 1L) "" else "s"} left" to C.Gold
        else -> "Expires $date · $days days left" to C.Muted
    }
}

/** Sample of a font: "Aa" and a title in that font, with its name. */
@Composable
private fun FontCard(f: FontChoice, selected: Boolean, onClick: () -> Unit) {
    FocusCard(onClick = onClick, modifier = Modifier.width(170.dp), shape = RoundedCornerShape(12.dp), scaleOnFocus = 1.05f) { _ ->
        Column(Modifier.padding(12.dp)) {
            Text("Aa", color = if (selected) C.Accent else C.Text, fontSize = (30 * f.scale).sp, fontFamily = f.family, fontWeight = FontWeight.Bold)
            Text("The Odyssey", color = C.Text, fontSize = (15 * f.scale).sp, fontFamily = f.family, fontWeight = FontWeight.Medium, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = C.Muted, fontSize = 12.sp, maxLines = 1)
                    Text(f.note, color = C.Faint, fontSize = 11.sp, maxLines = 1)
                }
                if (selected) Text("✓", color = C.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** The saved crashes / background problems, newest first. */
@Composable
private fun ProblemLogDialog(onDismiss: () -> Unit) {
    val entries by app.sideline.tv.data.CrashLog.entries.collectAsState()
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    SafeEffect(Unit) { kotlinx.coroutines.delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(980.dp).fillMaxHeight(0.92f).background(C.Surface, RoundedCornerShape(16.dp)).padding(22.dp)) {
                Text("Problem log", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(if (entries.isEmpty()) "No problems recorded. Press Back to close." else "Newest first · ▲▼ to scroll · Back to close", color = C.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                    entries.forEachIndexed { i, e ->
                        // Each entry in a few chunks, so ▼ steps through long ones.
                        val lines = e.text.lines()
                        lines.chunked(8).forEachIndexed { j, part ->
                            item(key = "e$i-$j") {
                                var f by remember { mutableStateOf(false) }
                                Column(Modifier.fillMaxWidth().then(if (i == 0 && j == 0) Modifier.focusRequester(first) else Modifier)
                                    .onFocusChanged { f = it.isFocused }.focusable()
                                    .background(if (f) C.Surface2 else Color.Transparent, RoundedCornerShape(8.dp)).padding(10.dp)) {
                                    if (j == 0) Text(java.text.SimpleDateFormat("d MMM yyyy, h:mm:ss a", java.util.Locale.getDefault()).format(java.util.Date(e.time)) +
                                        " · build ${e.build} · ${e.label} · ${e.where}",
                                        color = if (e.kind.startsWith("Crash")) C.Gold else C.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(part.joinToString("\n"), color = C.Muted, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsDialog(onDone: () -> Unit, speed: () -> Unit, log: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var trends by remember { mutableStateOf(false) }
    val report = remember(trends) {
        if (trends) "Beta ${buildNumber(context)} • Since launch\n" + app.sideline.tv.data.Diagnostics.performance()
        else app.sideline.tv.data.Diagnostics.report(buildNumber(context))
    }
    val close = remember { FocusRequester() }
    SafeEffect(Unit) { delay(160); runCatching { close.requestFocus() } }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f)), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth(0.91f).clip(RoundedCornerShape(16.dp)).background(C.Surface).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Diagnostics centre", color = C.Gold, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(report.lines().chunked(3)) { group ->
                            var focused by remember { mutableStateOf(false) }
                            Text(group.joinToString("\n"), color = if (focused) C.Gold else C.Text,
                                fontSize = 14.sp, lineHeight = 18.sp,
                                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable())

                        }
                        item { Text(if (trends) "▲▼ Scroll • Last 20 native starts since launch. Seeks excluded from stalls."
                            else "Latest native player session since launch. Web trailers are excluded.",
                            color = C.Muted, fontSize = 12.sp) }
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.width(204.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        QrCode(report, Modifier.size(184.dp))
                        Text("Scan to copy this summary", color = C.Muted, fontSize = 12.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("Close", false, onClick = onDone, modifier = Modifier.focusRequester(close), compact = true)
                    Chip(if (trends) "Last playback" else "Performance", trends, onClick = { trends = !trends }, compact = true)
                    Chip("Speed test", false, onClick = speed, compact = true)
                    Chip("Problem log", false, onClick = log, compact = true)
                }
            }
        }
    }
}

@Composable
private fun ProviderHealthDialog(close: () -> Unit) {
    val accounts by SidelineApp.prefs.accounts.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val first = remember { FocusRequester() }
    var lines by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    SafeEffect(accounts) {
        while (true) {
            lines = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val runtime = Runtime.getRuntime()
                val mb = 1024 * 1024
                val heap = (runtime.totalMemory() - runtime.freeMemory()) / mb
                val storage = android.os.StatFs(ctx.filesDir.path).availableBytes / mb
                listOf("Fire TV  ·  Single-stream playback" to
                    "App heap  $heap / ${runtime.maxMemory() / mb} MB    ·    Free storage  $storage MB") +
                    accounts.map { a -> a.name to SidelineApp.repo.health(a).joinToString("\n") }
            }
            kotlinx.coroutines.delay(2000)
        }
    }
    SafeEffect(lines.isNotEmpty()) { if (lines.isNotEmpty()) { kotlinx.coroutines.delay(100); first.requestFocus() } }
    TvDialog(close) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth(0.88f).fillMaxHeight(0.88f)
                .background(C.Surface, RoundedCornerShape(18.dp)).padding(22.dp)) {
                Text("Provider health", color = C.Gold, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text("Last successful updates  ·  Rate limits since launch  ·  Back to close", color = C.Muted, fontSize = 13.sp)
                LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    lines.forEachIndexed { i, row ->
                        item {
                            var focus by remember { mutableStateOf(false) }
                            Column(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                                .onFocusChanged { focus = it.isFocused }.focusable()
                                .background(C.Surface2, RoundedCornerShape(10.dp))
                                .border(2.dp, if (focus) C.Gold else Color.Transparent, RoundedCornerShape(10.dp)).padding(12.dp)) {
                                Text(row.first, color = C.Gold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(row.second, color = C.Text, fontSize = 14.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
