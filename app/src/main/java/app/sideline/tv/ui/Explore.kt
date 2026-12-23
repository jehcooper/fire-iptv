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

import androidx.compose.ui.focus.onFocusChanged

@Composable
internal fun TagRow(tags:List<TmdbApi.Keyword>) {
    GlideRow(Arrangement.spacedBy(9.dp),PaddingValues(6.dp)) {
        items(tags,key={it.id}) { tag ->
            DetailAction(tag.name,false,{ Pages.open(Page.Tags(listOf(tag))) },compact=true)
        }
    }
}

@Composable
internal fun Explore(p:Page.Tags) {
    val sp=viewingStore()
    val index=rememberLibraryIndex()
    var services by remember { mutableStateOf(false) }
    val v=remember(services) { Viewing.read(sp) }
    var search by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var chooser by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Discover.Title?>(null) }
    val first=remember { FocusRequester() }
    SafeEffect(Unit) {delay(100);first.tryFocus()}
    val menus=mapOf("Type" to listOf("All","Movies","Series"),
        "Availability" to listOf("Any source","In library","My services","Available to me"),
        "Sort" to listOf("Popular","Newest","Top rated"),
        "Rating" to listOf("Any rating","6+","7+","8+"),
        "Year" to listOf("Any year","2020s","2010s","2000s","1990s","1980s","Earlier"))
    val mode=p.options["Availability"] ?: "Any source"
    val stream=mode=="My services" || mode=="Available to me"
    val type=p.options["Type"] ?: "All"
    val sort=p.options["Sort"] ?: "Popular"
    val filters=buildMap<String,String> {
        put("sort_by",when(sort) {"Newest"->"primary_release_date.desc";"Top rated"->"vote_average.desc";else->"popularity.desc"})
        p.options["Rating"]?.firstOrNull()?.takeIf { it.isDigit() }?.let { put("vote_average.gte",it.toString()) }
        p.options["Year"]?.let { y ->
            if(y=="Earlier") put("primary_release_date.lte","1979-12-31")
            y.take(4).toIntOrNull()?.let { put("primary_release_date.gte","$it-01-01");put("primary_release_date.lte",(it+9).toString()+"-12-31") }
        }
    }
    val tags=p.tags.joinToString(","){it.id}
    val results by produceSafe<Pair<List<Discover.Title>,List<Discover.Title>>?>(null,tags,filters,type,mode,v) {
        value=null
        suspend fun load(tv:Boolean,sub:Boolean):List<Discover.Title> {
            if((tv && type=="Movies") || (!tv && type=="Series") || (sub && v.ids.isEmpty())) return emptyList()
            val params=filters.map { (k,x) -> if(tv) k.replace("primary_release_date","first_air_date") to x.replace("primary_release_date","first_air_date") else k to x }.toMap().toMutableMap()
            if(sub) params+=mapOf("watch_region" to v.country,"with_watch_providers" to v.ids.joinToString("|"),"with_watch_monetization_types" to "flatrate")
            return TmdbApi.discover(tv,keywordId=tags,pages=2,filters=params)
        }
        kotlinx.coroutines.coroutineScope {
            val a=async { if(mode=="My services") emptyList() else load(false,false) }
            val b=async { if(mode=="My services") emptyList() else load(true,false) }
            val m=async { if(stream) load(false,true) else emptyList() }
            val t=async { if(stream) load(true,true) else emptyList() }
            value=(a.await()+b.await()) to (m.await()+t.await())
        }
    }
    val matches=remember(results,index,mode,sort,v) {
        fun own(t:Discover.Title)=if(t.isTv) index?.series(t)!=null else index?.movie(t)!=null
        val all=results?.first.orEmpty().filter {mode=="Any source" || own(it)} + results?.second.orEmpty()
        val distinct=all.distinctBy { it.isTv to it.tmdbId }
        val ordered=when(sort) {"Newest"->distinct.sortedByDescending {it.year};"Top rated"->distinct.sortedByDescending {it.score};else->distinct.sortedByDescending {it.popularity}}
        if(v.libraryFirst) ordered.sortedByDescending {own(it)} else ordered
    }
    val highlight=selected?.takeIf {it in matches} ?: matches.firstOrNull()
    Box(Modifier.fillMaxSize()) {
        AsyncImage(matches.firstOrNull()?.backdrop,null,Modifier.fillMaxWidth().height(200.dp),contentScale=ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.Bg.copy(alpha=.72f),C.Bg),endY=with(androidx.compose.ui.platform.LocalDensity.current){200.dp.toPx()})))
        Column(Modifier.fillMaxSize().padding(horizontal=34.dp,vertical=16.dp)) {
            Masthead()
            Text("EXPLORE KEYWORDS",color=C.Gold,fontSize=12.sp,letterSpacing=2.sp)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(p.tags.joinToString("  +  "){it.name},Modifier.weight(1f),color=C.Text,fontSize=28.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                DetailAction("Add keyword",false,{search=true},Modifier.focusRequester(first))
                Spacer(Modifier.width(8.dp))
                DetailAction("My services",false,{services=true})
            }
            Row(Modifier.padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                menus.forEach { (k,opts) -> DetailAction((p.options[k] ?: opts.first())+"  ▾",false,{chooser=k},compact=true) }
            }
            Box(Modifier.weight(1f)) {
                if(matches.isEmpty()) Text(when {
                    results==null -> "Searching…"
                    mode=="My services" && v.ids.isEmpty() -> "Choose subscriptions in My services."
                    else -> "No matches in these results. Try a wider filter."
                },color=C.Muted)
                else CompositionLocalProvider(LocalPosterFill provides true) {
                    LazyVerticalGrid(GridCells.Fixed(6),contentPadding=PaddingValues(8.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        items(matches,key={it.tmdbId+it.isTv}) { t ->
                            TitlePoster(t,index,Modifier.onFocusChanged { if(it.hasFocus) selected=t })
                        }
                    }
                }
            }
            Text(highlight?.let {it.title+"   ·   "+it.year+"   ·   "+(if(it.isTv) "Series" else "Movie")} ?: "",color=C.Text,fontSize=17.sp,fontWeight=FontWeight.Bold,maxLines=1)
            Text("First two pages per type and source   ·   "+v.country+"   ·   Availability via JustWatch",color=C.Faint,fontSize=12.sp)
        }
    }
    menus[chooser]?.let { options ->
        PickDialog(chooser,options.map { it to it },p.options[chooser] ?: options.first(),{p.options[chooser]=it;chooser=""},{chooser=""})
    }
    if(services) ServiceSettings { services=false }
    if(search) SearchDialog("","Add another keyword",{query=it.trim();search=false},{search=false})
    if(query.isNotEmpty()) key(query) {
        val options by produceSafe<List<TmdbApi.Keyword>?>(null,query) {value=TmdbApi.keywords(query)}
        PickDialog("Add keyword",options?.map {it.id to it.name}?.takeIf {it.isNotEmpty()} ?: listOf("" to if(options==null) "Searching…" else "No matches"),"",{ id ->
            options?.find {it.id==id}?.let {Pages.open(Page.Tags((p.tags+it).distinctBy {k->k.id}))}
            query=""
        },{query=""})
    }
}
