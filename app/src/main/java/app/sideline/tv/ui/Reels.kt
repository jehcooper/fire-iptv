package app.sideline.tv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.sideline.tv.SidelineApp
import app.sideline.tv.sports.*
import app.sideline.tv.sports.SportsDesk as Desk
import app.sideline.tv.player.Play
import coil.compose.AsyncImage
import kotlinx.coroutines.*

import app.sideline.tv.data.ClipVideo
import app.sideline.tv.player.ClipPlayerActivity

@Composable
private fun reportFocus(): Modifier {
    var active by remember { mutableStateOf(false) }
    return Modifier.fillMaxWidth().onFocusChanged { active = it.isFocused }.focusable()
        .then(if (active) Modifier.border(2.dp, C.Gold, RoundedCornerShape(6.dp)) else Modifier)
        .padding(6.dp)
}

private fun Reel.external()=league!="nhl" && !url.contains(".mp4",true) && !url.contains(".m3u8",true)
private fun Reel.duration()=if(length>0) "%d:%02d".format(length/60,length%60) else "▶"

internal suspend fun playReels(ctx:android.content.Context,items:List<Reel>) {
    val clip=items.firstOrNull() ?: return
    try {
        val streams=if(clip.league=="nhl") emptyList() else Desk.resolve(clip)
        val source=if(clip.league=="nhl") ClipVideo.nhl(ctx,clip.nhl,clip.url) else streams.firstOrNull()?.let { ClipVideo.espn(it) }
        if(source!=null) {
            ClipPlayerActivity.start(ctx,source.url,clip.headline,source.hls,items.map { it.key },streams.drop(1))
            return
        }
    } catch(e:CancellationException) { throw e } catch(_:Exception) {}
    android.widget.Toast.makeText(ctx,"Clip unavailable here. Try again later.",android.widget.Toast.LENGTH_LONG).show()
}

@Composable internal fun Highlights(game:String?=null,close:()->Unit) {
    val all by Desk.clips.collectAsState()
    val board by SidelineApp.scores.board.collectAsState()
    val fav by SidelineApp.prefs.favTeams.collectAsState()
    val games=remember(board) { board.values.flatten().associateBy { it.id } }
    var tab by remember { mutableStateOf("All clips") }
    var league by remember { mutableStateOf("") }
    var day by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("") }
    var centre by remember { mutableStateOf<Game?>(null) }
    val fmt=remember { java.text.SimpleDateFormat("EEE d MMM",java.util.Locale.getDefault()) }
    val list=remember(all,game,tab,league,fav,day,board) { all.filter { r ->
        (game==null || r.game==game) && (league=="" || r.league==league) && (day=="" || fmt.format(java.util.Date(r.at))==day) && when(tab) {
            "Unwatched" -> !r.seen
            "Saved" -> r.saved
            "★ My teams" -> games[r.game]?.let { g->Desk.keys(g).any { it in fav } }==true || r.teams.any { it in fav }
            else -> true
        }
    } }
    val current=list.find { it.key==selected } ?: list.firstOrNull()
    val ctx=LocalContext.current
    val scope=rememberSafeScope()
    var busy by remember { mutableStateOf(false) }
    fun play(items:List<Reel>) {
        if(busy) return
        busy=true
        scope.launch { try { playReels(ctx,items) } finally { busy=false } }
    }
    TvDialog(close) {
        Box(Modifier.fillMaxSize().background(Night)) {
            Stadium(Modifier.fillMaxWidth().height(165.dp),current?.league)
            Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    ArenaText("Highlights Inbox",27)
                    ArenaText("${list.count { !it.seen }} new",16,Ice)
                    Spacer(Modifier.weight(1f))
                    CinemaAction(day.ifBlank { "All dates" }+" ▾"){pick="date"}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    listOf("All clips","Unwatched","★ My teams","Saved").forEach { t-> CinemaAction(t,t==tab){tab=t} }
                    CinemaAction((Leagues.byId(league)?.tag ?: "All leagues")+" ▾"){pick="league"}
                    val queue=list.filter { !it.seen && !it.external() }
                    if(queue.isNotEmpty()) CinemaAction("▶ Play unwatched (${queue.size})"){play(queue)}
                }
                if(current==null) EmptyState("No clips here yet","Published clips appear here when available. Scores and final alerts arrive separately.")
                else Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
                    LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        items(list,key={it.key}) { r->
                            FocusCard(onClick={play(listOf(r))},onFocus={selected=r.key},scaleOnFocus=1f,
                                modifier=Modifier.fillMaxWidth().height(82.dp)) { focus ->
                                Row(Modifier.fillMaxSize().background(if(focus) Color(0x44292110) else Glass).padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                                    AsyncImage(r.image,null,Modifier.size(100.dp,61.dp).clip(RoundedCornerShape(6.dp)))
                                    ArenaText(if(r.seen) " ✓ " else " ● ",13,if(r.seen) C.Muted else Ice)
                                    Column(Modifier.weight(1f)) {
                                        ArenaText(r.headline,15,lines=2)
                                        ArenaText(r.matchup,12,C.Muted)
                                    }
                                    ArenaText(r.duration(),13)
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(9.dp)),contentAlignment=Alignment.Center) {
                            Stadium(Modifier.matchParentSize(),current.league)
                            AsyncImage(current.image,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                            ArenaText("▶",27,m=Modifier.background(Night.copy(.7f),RoundedCornerShape(36.dp)).padding(14.dp))
                        }
                        ArenaText(current.matchup,21)
                        ArenaText(Leagues.byId(current.league)?.name.orEmpty()+"  ·  "+current.headline,14,C.Muted,lines=2)
                        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            CinemaAction(if(busy) "Opening…" else "▶ Watch clip",true){play(listOf(current))}
                            CinemaAction(if(current.saved) "Unsave" else "Save"){Desk.mark(current.key,true)}
                            if(current.external() && !current.seen) CinemaAction("Mark seen"){Desk.mark(current.key)}
                            games[current.game]?.let { g->CinemaAction("Game Centre"){centre=g} }
                        }
                    }
                }
                ArenaText("OK  Open clip       Back  Return       Play unwatched includes in-app clips",12,C.Muted)
            }
        }
    }
    if(pick!="") {
        val options=if(pick=="date") listOf("" to "All dates")+all.map { fmt.format(java.util.Date(it.at)) }.distinct().map { it to it }
            else listOf("" to "All leagues")+all.map { it.league }.distinct().map { it to (Leagues.byId(it)?.name ?: it) }
        PickDialog("Filter highlights",options,if(pick=="date") day else league,{ if(pick=="date") day=it else league=it;pick="" },{pick=""})
    }
    centre?.let { GameSheet(it){centre=null} }
}

@Composable internal fun GameCentre(g:Game,companionMode:Boolean=false,close:()->Unit) {
    val live=liveGame(g)
    val cast=rememberGamecast(live)
    val all by Desk.clips.collectAsState()
    val clips=all.filter { it.game==g.id }
    var tab by remember { mutableStateOf(if(companionMode) "Stats" else "Overview") }
    var more by remember { mutableStateOf(false) }
    var inbox by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val ctx=LocalContext.current
    val scope=rememberSafeScope()
    val matches=if(!companionMode && live.isLive) rememberMatches(live) else null
    val cfg by Desk.settings.collectAsState()
    val prefs=SidelineApp.prefs
    val pinned by prefs.pinnedGames.collectAsState()
    SafeEffect(g.id){withContext(Dispatchers.IO){Desk.queue(live,true)}}
    TvDialog(close,dim=!companionMode) {
        Box(Modifier.fillMaxSize(),contentAlignment=if(companionMode && Desk.on("left")) Alignment.CenterStart else Alignment.CenterEnd) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(if(companionMode) .39f else 1f)
                .background(Night.copy(if(companionMode) (cfg["opacity"]?.toFloatOrNull() ?: 84f)/100f else 1f))
                .onPreviewKeyEvent { e->if(companionMode && e.key==Key.Menu){if(e.type==KeyEventType.KeyUp) close();true} else false }) {
                if(!companionMode) Stadium(Modifier.fillMaxWidth().height(200.dp),g.leagueId)
                Column(Modifier.fillMaxSize().padding(if(companionMode) 15.dp else 24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    ArenaText(if(companionMode) "EMPIRE TV    /    Match Centre" else "Game Centre    ·    "+Leagues.byId(g.leagueId)?.name.orEmpty(),if(companionMode) 16 else 22,C.Gold)
                    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                        Box(Modifier.widthIn(max=560.dp)){ ArenaScore(live) }
                    }
                    ArenaText((if(live.isLive) "● LIVE   " else "")+ (if(live.state=="pre") dayTimeOf(live.startMillis) else live.detail)+"    "+live.venue,13)
                    if(!companionMode) LazyRow(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                        if(!matches.isNullOrEmpty()) item { CinemaAction("▶  Watch live",true){Play.channel(ctx,matches.first().channel,matches.map { it.channel },live)} }
                        item { CinemaAction(if(live.isFinal) "Report & recaps" else "Feeds (${matches?.size ?: 0}) & guide"){more=true} }
                        item { CinemaAction(if(alertsEnabled(live)) "Alerts on" else "Alerts off"){
                            SidelineApp.scores.toggleAlerts(live)
                        } }
                        item { CinemaAction(if(g.id in pinned) "Unpin" else "Pin"){prefs.togglePin(g.id)} }
                    }
                    val tabs=if(companionMode) listOf("Stats","Timeline","Clips") else listOf("Overview","Match stats","Lineups","Timeline","Highlights")
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        tabs.forEach { t-> CinemaAction(if(t==tabs.last()) "$t  ${clips.size}" else t,t==tab){tab=t} }
                    }
                    Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        if(tab!="Highlights" && tab!="Clips") key(tab) {
                            LazyColumn(Modifier.weight(1f).fillMaxHeight().background(Glass.copy(if(companionMode) .1f else .8f),RoundedCornerShape(10.dp)),
                                contentPadding=PaddingValues(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                when(tab) {
                                    "Lineups" -> {
                                        if(cast?.lineups.orEmpty().all { it.second.isEmpty() }) item {ArenaText("Lineups unavailable for this game.",14)}
                                        cast?.lineups?.forEach { (team,names)-> item { ArenaText(team,17,C.Gold) };items(names){ ArenaText(it,14,m=reportFocus()) } }
                                    }
                                    "Timeline" -> {
                                        if(cast?.timeline.isNullOrEmpty()) item {ArenaText("No plays reported yet.",14)}
                                        items(cast?.timeline.orEmpty()) { e-> FocusCard({},scaleOnFocus=1f){ArenaText(e.period+" "+e.clock+"  "+e.team+"  "+e.text,14,m=Modifier.padding(8.dp),lines=4)} }
                                    }
                                    "Match stats" -> gamecastItems(live,cast)
                                    else -> item {
                                        Column(reportFocus()) {
                                            if(cast!=null && cast.stats.isNotEmpty()) GcStats(live,cast,if(companionMode) 6 else 4)
                                            else { ArenaText(live.lastScoring.ifBlank { "Game information" },15,C.Gold,lines=2)
                                                live.brief(System.currentTimeMillis(),false).forEach { ArenaText(it,14,lines=2) }
                                                ArenaText(live.broadcasts.joinToString("  ·  "),14,lines=2)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if(tab=="Highlights" || tab=="Clips" || tab=="Overview") Column(Modifier.weight(1f).fillMaxHeight().background(Glass,RoundedCornerShape(10.dp)).padding(10.dp)) {
                            LazyColumn(Modifier.weight(1f)) {
                            item { ArenaText("Latest highlights",18) }
                            if(clips.isEmpty()) item { ArenaText("No clips published yet.",14,C.Muted) }
                            items(clips,key={it.key}) { r->Option(r.headline,r.duration()){scope.launch{playReels(ctx,listOf(r))}} }
                            }
                            if(clips.isNotEmpty()) CinemaAction("Highlights Inbox"){inbox=true}
                        }
                    }
                    CinemaAction(if(companionMode) "Open Game Centre" else "Full report  ·  Season ranks & channels"){if(companionMode) full=true else more=true}
                }
            }
        }
    }
    if(more) GameReport(live){more=false}
    if(full) GameCentre(live){full=false}
    if(inbox) Highlights(g.id){inbox=false}
}
