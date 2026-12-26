package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.data.*
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.delay

import app.sideline.tv.SidelineApp
import app.sideline.tv.player.Play

@Composable
internal fun FilmInfo(d:TmdbApi.Details,copy:String?,close:()->Unit) {
    val scores by produceSafe<Omdb.Scores?>(null,d.imdbId) {value=d.imdbId?.let { Omdb.scores(it) }}
    var synopsis by remember { mutableStateOf(false) }
    val first=remember {FocusRequester()}
    TvDialog(close,dim=false) {
        SafeEffect(Unit) {delay(100);first.tryFocus()}
        Box(Modifier.fillMaxSize().background(C.Bg)) {
            AsyncImage(d.backdrop,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(C.Bg,C.Bg.copy(.82f),Color.Transparent)))
                .background(Brush.verticalGradient(0f to Color.Transparent,.58f to C.Bg.copy(.90f),1f to C.Bg)))
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(38.dp,16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                item {
                    Masthead()
                    Text(if(d.isTv) "SERIES DETAILS" else "MOVIE DETAILS",color=C.Gold,fontSize=12.sp,letterSpacing=2.sp)
                    Text(d.title,color=C.Text,fontSize=31.sp,fontWeight=FontWeight.Bold)
                    Text(listOf(d.year,d.certification,d.runtime?.let {"$it min"}.orEmpty(),d.genres.joinToString {it.second}).filter {it.isNotBlank()}.joinToString("    "),color=C.Text,fontSize=15.sp)
                    if (!d.isTv) MovieSynopsis(d.overview,Modifier.fillMaxWidth(.76f).padding(vertical=9.dp))
                    else Text(d.overview,Modifier.fillMaxWidth(.66f).padding(vertical=9.dp),color=C.Text,fontSize=15.sp,lineHeight=20.sp,maxLines=5,overflow=TextOverflow.Ellipsis)
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        DetailAction("Back",false,close,Modifier.focusRequester(first),true)
                        if(d.isTv && d.overview.isNotBlank()) DetailAction("Full synopsis",false,{synopsis=true},compact=true)
                    }
                }
                item {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(C.Gold.copy(.65f)))
                    Row(Modifier.padding(top=8.dp),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
                        Column(Modifier.weight(1f)) {
                            SectionTitle("Production")
                            listOf(d.studios,d.countries,d.network,d.status).filter {it.isNotBlank()}.forEach { Text(it,color=C.Text,fontSize=14.sp) }
                        }
                        Column(Modifier.weight(1f)) {
                            SectionTitle("Ratings & awards")
                            val sc=scores
                            Text(listOfNotNull(d.score?.let {"TMDB %.1f".format(it)},sc?.imdb?.let {"IMDb $it"},sc?.rottenTomatoes?.let {"RT $it"},sc?.metacritic?.let {"Metacritic $it"}).joinToString("   ").ifBlank {"Unavailable"},color=C.Text,fontSize=14.sp)
                            sc?.awards?.let {Text(it,color=C.Gold,fontSize=14.sp)}
                            copy?.let {Text("In library   ·   $it",color=C.Muted,fontSize=13.sp)}
                        }
                    }
                }
                items(d.makers.distinctBy {it.id}) { person ->
                    DetailAction(person.role+"   ·   "+person.name+"   ›",false,{
                        close();Pages.open(Page.Person(person.id,person.name,person.photo))
                    },compact=true)
                }
                if(d.tags.isNotEmpty()) item {Column {SectionTitle("Explore keywords");TagRow(d.tags)}}
            }
            if(synopsis) SynopsisDialog(d.title,d.overview) {synopsis=false}
        }
    }
}

@Composable
internal fun EpisodeTile(n:Int,info:TmdbApi.Ep?,pe:Episode?,s:Series?,watched:Boolean,modifier:Modifier=Modifier,inspect:()->Unit) {
    val ctx=LocalContext.current
    val entries by SidelineApp.progress.entries.collectAsState()
    val progress=if(watched) 1f else pe?.let { e -> entries.find {it.key==Play.episodeKey(e)}?.fraction } ?: 0f
    FocusCard(onClick={
        if(pe!=null && s!=null) Play.episode(ctx,pe,s.name,s.seriesId,s.cover) else inspect()
    },onMenu=inspect,modifier=modifier.width(260.dp).height(229.dp),travelling=true,scaleOnFocus=1.025f) {active->
        Column {
            Box(Modifier.fillMaxWidth().height(145.dp)) {
                AsyncImage(info?.still ?: pe?.image ?: s?.cover,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                if(active && pe!=null) Text("▶",Modifier.align(Alignment.Center).background(Color.Black.copy(.65f),RoundedCornerShape(30.dp)).padding(12.dp),color=C.Gold,fontSize=20.sp)
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(C.Faint.copy(.45f))) {
                    Box(Modifier.fillMaxWidth(progress).height(4.dp).background(C.Gold))
                }
            }
            Column(Modifier.padding(8.dp)) {
                Text((if(watched) "✓ " else "")+"$n. "+(info?.name?.ifBlank {null} ?: pe?.title ?: "Episode $n"),
                    color=if(active) C.Gold else C.Text,fontWeight=FontWeight.Bold,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(listOfNotNull(if(pe==null) "Outside library" else null,info?.runtime?.let {"$it min"},info?.air).joinToString("   ·   "),color=C.Muted,fontSize=12.sp,maxLines=1)
                Text(info?.overview?.ifBlank {null} ?: pe?.plot.orEmpty(),color=C.Text,fontSize=12.sp,lineHeight=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun CollectionStrip(parts:List<Discover.Title>,index:Discover.Index?,current:String?) {
    var pick by remember(parts) { mutableStateOf(parts.first()) }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.weight(1.65f)) {
            GlideRow(Arrangement.spacedBy(12.dp),PaddingValues(9.dp)) {
                items(parts.distinctBy {it.tmdbId},key={it.tmdbId}) { t ->
                    FocusCard({if(t.tmdbId!=current) Pages.title(t)},Modifier.size(228.dp,128.dp),onFocus={pick=t},travelling=true) {
                        AsyncImage(t.backdrop ?: t.poster,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                        val movie = index?.movie(t)
                        PosterRating(posterScore(t.score,movie?.rating), movie!=null, Modifier.align(Alignment.BottomEnd))
                        if(t.tmdbId==current) Text("Current film",
                            Modifier.align(Alignment.TopStart).padding(8.dp).background(Color.Black.copy(.8f),RoundedCornerShape(5.dp)).padding(5.dp),color=C.Text,fontSize=12.sp)
                    }
                }
            }
        }
        Column(Modifier.weight(1f).padding(start=15.dp)) {
            Text("SELECTED FILM",color=C.Gold,fontSize=11.sp,letterSpacing=2.sp)
            Text(pick.title+" ("+pick.year+")",color=C.Text,fontWeight=FontWeight.Bold,fontSize=17.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(pick.overview,color=C.Muted,fontSize=13.sp,maxLines=4,overflow=TextOverflow.Ellipsis)
        }
    }
}
