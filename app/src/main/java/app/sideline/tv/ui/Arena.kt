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
import androidx.compose.ui.focus.FocusRequester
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

internal val Night=Color(0xFF040B14)
internal val Glass=Color(0xDD0B192A)
internal val Ice=Color(0xFF56E6E6)

@Composable internal fun ArenaText(s:String,size:Int=15,color:Color=C.Text,m:Modifier=Modifier,lines:Int=1) {
    Text(s,modifier=m,color=color,fontSize=size.sp,fontWeight=if(size>=15) FontWeight.Bold else FontWeight.Medium,
        maxLines=lines,overflow=TextOverflow.Ellipsis)
}

@Composable internal fun Stadium(m:Modifier=Modifier,leagueId:String?=null) {
    val league=leagueId?.let { Leagues.byId(it) }
    val art=when(league?.baseId) {
        "ncaaf" -> app.sideline.tv.R.drawable.venue_college
        "nfl" -> app.sideline.tv.R.drawable.venue_nfl
        "nba","wnba","ncaab" -> app.sideline.tv.R.drawable.venue_hoops
        "nhl" -> app.sideline.tv.R.drawable.venue_rink
        "mlb" -> app.sideline.tv.R.drawable.venue_diamond
        "atp","wta" -> app.sideline.tv.R.drawable.venue_tennis
        "pga" -> app.sideline.tv.R.drawable.venue_golf
        "f1" -> app.sideline.tv.R.drawable.venue_track
        "cricket" -> app.sideline.tv.R.drawable.venue_cricket
        else -> if(league==null || league.path.startsWith("soccer/")) app.sideline.tv.R.drawable.arena else null
    }
    Box(m.background(Night)) {
        if(art!=null) AsyncImage(art,null,Modifier.matchParentSize(),contentScale=ContentScale.Crop,alignment=Alignment.BottomCenter)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Night, Night.copy(.64f),Color.Transparent)))
            .background(Brush.verticalGradient(listOf(Color.Transparent,Night.copy(.12f),Night))))
    }
}

@Composable internal fun ArenaScore(g:Game,hidden:Boolean=false) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
        if(g.isTeamGame) {
            val a=g.away!!; val b=g.home!!
            AsyncImage(a.logo,null,Modifier.size(40.dp))
            ArenaText(a.shortName,17,m=Modifier.weight(1f).padding(start=7.dp))
            ArenaText(if(hidden || g.state=="pre") "vs" else a.score+" – "+b.score,27,C.Text,Modifier.padding(horizontal=10.dp))
            Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd) { ArenaText(b.shortName,17,m=Modifier.padding(end=7.dp)) }
            AsyncImage(b.logo,null,Modifier.size(40.dp))
        } else ArenaText(g.title,20)
    }
}

@Composable internal fun Spotlight(game:Game,mine:Boolean,hidden:Boolean,open:()->Unit,clips:()->Unit,
    matches:List<app.sideline.tv.sports.ChannelMatch>?, watchModifier:Modifier) {
    val ctx=LocalContext.current
    val centre = remember(game.id) { FocusRequester() }
    var onBroadcast by remember(game.id) { mutableStateOf(false) }
    val moveToCentre = onBroadcast && matches.isNullOrEmpty()
    SafeEffect(game.id, matches.isNullOrEmpty()) {
        if (moveToCentre) centre.tryFocus()
    }
    var feeds by remember(game.id) { mutableStateOf(false) }
    val inbox by Desk.clips.collectAsState()
    val n=inbox.count { it.game==game.id }
    Box(Modifier.fillMaxWidth().height(174.dp)) {
        Stadium(Modifier.matchParentSize(),game.leagueId)
        Column(Modifier.padding(start=12.dp,top=6.dp).width(540.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                if(game.isLive) Pill("LIVE",C.Live,Color.White)
                ArenaText(Leagues.byId(game.leagueId)?.name.orEmpty(),14,C.Gold)
                ArenaText(if(game.state=="pre") dayTimeOf(game.startMillis) else if(hidden) "" else game.detail,14)
            }
            if(game.isTeamGame) listOfNotNull(game.away,game.home).forEach { team ->
                Row(Modifier.width(400.dp).height(42.dp),verticalAlignment=Alignment.CenterVertically) {
                    AsyncImage(team.logo,null,Modifier.size(37.dp))
                    ArenaText(team.name,22,m=Modifier.weight(1f).padding(start=10.dp))
                    if(mine && Leagues.teamKey(game.leagueId,team.id) in SidelineApp.prefs.favTeams.value) ArenaText("★  ",19,C.Gold)
                    if(!hidden && game.state!="pre") ArenaText(team.score,24)
                }
            } else ArenaText(game.title,23,m=Modifier.height(88.dp),lines=2)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(game.isLive && !matches.isNullOrEmpty()) Box(watchModifier.onFocusChanged { onBroadcast = it.hasFocus }.focusGroup()) { CinemaAction("▶  Watch live",true) {
                    Play.channel(ctx,matches.first().channel,matches.map { it.channel },game)
                } }
                if(!matches.isNullOrEmpty()) CinemaAction("${matches.size} feeds ▾", modifier = Modifier.onFocusChanged { onBroadcast = it.hasFocus }) { feeds=true }
                CinemaAction("Game Centre", !game.isLive || matches.isNullOrEmpty(), Modifier.focusRequester(centre)) { open() }
                if(n>0) CinemaAction("▶  $n clips",action=clips)
            }
        }
    }
    if(feeds) PickDialog("Broadcasts",matches.orEmpty().map { it.channel.key to it.channel.name+" · "+it.reason },"",{ id ->
        feeds=false
        matches?.find { it.channel.key==id }?.let { Play.channel(ctx,it.channel,matches.map { m->m.channel },game) }
    },{feeds=false})
}

@Composable internal fun DeskOptions(close:()->Unit) {
    val cfg by Desk.settings.collectAsState()
    val prefs=SidelineApp.prefs
    val leagues by prefs.favLeagues.collectAsState()
    val fav by prefs.favTeams.collectAsState()
    val teams by SidelineApp.scores.teams.collectAsState()
    val pages=listOf("★   Favourites","Dashboard order","Default view","Watchable only","Alerts & highlights","Betting lines","Companion")
    var page by remember { mutableStateOf(0) }
    var picker by remember { mutableStateOf("") }
    var team by remember { mutableStateOf("") }
    var move by remember { mutableStateOf("") }
    var order by remember { mutableStateOf(Desk.order()) }
    val known=teams.values.flatten().associateBy { Leagues.teamKey(it.leagueId,it.id) }
    SafeEffect(fav) { fav.map { it.substringBefore('|') }.distinct().forEach { SidelineApp.scores.loadTeams(it) } }
    fun toggle(k:String)=Desk.toggle(k)
    fun flag(k:String)=if(cfg[k]=="1" || cfg[k]==null && Desk.on(k)) "ON" else "OFF"
    fun name(k:String)=known[k]?.name ?: k
    fun cancel(){ order=Desk.order();move="" }
    TvDialog({ if(move!="") cancel() else close() }) {
        Box(Modifier.fillMaxSize().background(Night)) {
            Stadium(Modifier.fillMaxWidth().height(196.dp))
            Column(Modifier.fillMaxSize().padding(28.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    ArenaText("Customize My Sports",28,m=Modifier.weight(1f))
                    ArenaText(app.sideline.tv.data.Profiles.current.name+"    ·    ✓ Saved",15,C.Gold)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.weight(1f)) {
                    Column(Modifier.weight(.32f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        pages.forEachIndexed { i,s ->
                            Option(s,when(i){2->if(Desk.on("board")) "All Games" else "My Sports";3->flag("watch");5->flag("lines");else->""},i==page) {
                                page=i
                                when(i){2->toggle("board");3->toggle("watch");5->toggle("lines")}
                            }
                        }
                    }
                    Spacer(Modifier.width(24.dp))
                    Column(Modifier.weight(.68f)) {
                        when(page) {
                            0 -> {
                                ArenaText("My teams   ·   ${fav.size}",20)
                                GlideRow(Arrangement.spacedBy(8.dp),PaddingValues(6.dp)) {
                                    item { Tile("+ Add team",null) { picker="teams" } }
                                    items(fav.sortedBy { name(it) },key={it}) { k ->
                                        Tile(name(k),known[k]?.logo) { picker="fav:"+k }
                                    }
                                }
                                ArenaText("My leagues   ·   ${leagues.size}",20)
                                GlideRow(Arrangement.spacedBy(8.dp),PaddingValues(6.dp)) {
                                    item { Tile("+ Add league",null) { picker="leagues" } }
                                    items(Leagues.all.filter { it.id in leagues },key={it.id}) { l ->
                                        Tile(l.name,null) { picker="league:"+l.id }
                                    }
                                }
                                ArenaText("★  Select a team to set priority or change alerts.",13,C.Gold)
                            }
                            1 -> {
                                order.forEach { label -> key(label) {
                                    val index=order.indexOf(label)
                                    Option(label,if(move==label) "▲   ${index+1} / 6   ▼" else if(Desk.on("row:"+label)) "Visible" else "Hidden",
                                        move==label,Modifier.onPreviewKeyEvent { e ->
                                            if(move!=label || e.key !in listOf(Key.DirectionUp,Key.DirectionDown,Key.DirectionLeft,Key.DirectionRight,Key.Back)) false
                                            else {
                                                if(e.type==KeyEventType.KeyDown) {
                                                    if(e.key==Key.Back) cancel()
                                                    else if(e.key==Key.DirectionUp || e.key==Key.DirectionDown) order=order.toMutableList().apply {
                                                        removeAt(index);add((index+if(e.key==Key.DirectionUp) -1 else 1).coerceIn(0,size),label)
                                                    }
                                                };true
                                            }
                                        },{toggle("row:"+label)}) {
                                            if(move=="") move=label else { Desk.set("order",order.joinToString("|"));move="" }
                                        }
                                } }
                                Option("Sync team priority to Home",flag("sync")) {toggle("sync")}
                            }
                            4 -> LazyColumn(Modifier.fillMaxSize()) {
                                item { Option("Monitor",if(Desk.on("all")) "All selected leagues" else "My teams & chosen games") {toggle("all")} }
                                item { Option("League & team overrides","Favourites ›"){page=0} }
                                items(listOf("SCORE" to "Scoring & corrections","basket" to "Include basketball baskets","FINAL" to "Final scores",
                                    "PERIOD" to "Period breaks","STARTED" to "Game starts","STARTING_SOON" to "Starting soon",
                                    "menus" to "While browsing","live" to "During other live TV","vod" to "During movies & series",
                                    "collect" to "Collect highlights","clipAlert" to "Notify when clips arrive","sound" to "Alert sound",
                                    "top" to "Show at top","right" to "Show on right")) { (k,s)-> Option(s,flag(k)){toggle(k)} }
                                item { Option("Duration",Desk.get("seconds","8")+" seconds") {picker="duration"} }
                                item { Option("Preview alert","▶") {close();SidelineApp.scores.testAlert()} }
                            }
                            6 -> {
                                Option("Panel position",if(Desk.on("left")) "Left" else "Right"){toggle("left")}
                                Option("Panel opacity",Desk.get("opacity","84")+"%"){picker="opacity"}
                                ArenaText("Press Menu during a recognised game to open the panel.",14,C.Muted,lines=2)
                            }
                            else -> ArenaText(when(page){
                                2->"Press OK to switch your starting view. Use Menu in Sports to switch at any time."
                                3->"Show live and upcoming games with a matching channel. Broadcaster matches are estimates."
                                else->"Show provider betting lines on game cards when available."
                            },17,lines=5)
                        }
                    }
                }
                ArenaText(if(page==1) "OK  Pick up / place     ↑ ↓  Move     ≡  Show / hide     Back  Cancel" else "OK  Select      Back  My Sports",13,C.Muted)
            }
        }
    }
    if(team!="") TeamPicker(team){team=""}
    if(picker!="") {
        val k=picker.substringAfter(':')
        val opts=when {
            picker=="teams" -> Leagues.all.filter { it.id in leagues && it.kind==LeagueKind.TEAM }.map { it.id to it.name }
            picker=="leagues" -> Leagues.all.map { it.id to (if(it.id in leagues) "✓  " else "")+it.name }
            picker.startsWith("fav:") -> listOf("first" to "Make first priority","alert" to "Team alerts  ·  "+flag("team:"+k),"remove" to "Remove favourite")
            picker.startsWith("league:") -> listOf("teams" to "Choose teams","alert" to  "Allow alerts in league  ·  "+flag("league:"+k),"remove" to "Remove league")
            picker=="duration" -> listOf("5","8","12","15").map { it to "$it seconds" }
            else -> listOf("65","75","84","95").map { it to "$it%" }
        }
        PickDialog(if(opts.isEmpty()) "Add a league first" else "My Sports",opts.ifEmpty {listOf("back" to "Back")},"",{ v->
            when {
                v=="back" -> Unit
                picker=="teams" -> team=v
                picker=="leagues" -> prefs.toggleLeague(v)
                picker=="duration" -> Desk.set("seconds",v)
                picker=="opacity" -> Desk.set("opacity",v)
                v=="teams" -> team=k
                v=="first" -> Desk.set("priority",(listOf(k)+Desk.get("priority").split(",")).distinct().joinToString(","))
                picker.startsWith("fav:") -> if(v=="alert") toggle("team:"+k) else prefs.toggleTeam(k.substringBefore('|'),k.substringAfter('|'))
                else -> if(v=="alert") toggle("league:"+k) else prefs.toggleLeague(k)
            }
            if(picker=="leagues" || v=="remove") SidelineApp.scores.refreshNow()
            picker=""
        },{picker=""})
    }
}

@Composable internal fun Option(title:String,value:String="",active:Boolean=false,m:Modifier=Modifier,menu:(()->Unit)?=null,click:()->Unit) {
    FocusCard(onClick=click,onMenu=menu,modifier=m.fillMaxWidth().height(45.dp).padding(vertical=2.dp),scaleOnFocus=1f,shape=RoundedCornerShape(7.dp)) { focus ->
        Row(Modifier.fillMaxSize().background(if(active || focus) Color(0x663B321A) else Glass).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
            ArenaText(title,15,if(focus || active) C.Gold else C.Text,Modifier.weight(1f))
            ArenaText(value,12,if(value=="OFF" || value=="Hidden") C.Muted else C.Gold)
        }
    }
}

@Composable private fun Tile(label:String,logo:String?,select:()->Unit) {
    FocusCard(onClick=select,modifier=Modifier.size(132.dp,114.dp),travelling=true,scaleOnFocus=1.02f) {
        Column(Modifier.fillMaxSize().background(Glass).padding(7.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            if(logo!=null) AsyncImage(logo,null,Modifier.size(55.dp))
            ArenaText(label,14,if(label.startsWith("+")) C.Gold else C.Text,lines=2)
        }
    }
}
