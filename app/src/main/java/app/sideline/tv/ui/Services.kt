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

import androidx.compose.ui.geometry.Offset

@Composable
internal fun Masthead() {
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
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

        Spacer(Modifier.weight(1f))
        Clock()
    }
}

@Composable
internal fun viewingStore() = LocalContext.current.getSharedPreferences(Profiles.store("viewing"),0)

@Composable
internal fun ServiceSettings(close: () -> Unit) {
    val sp = viewingStore()
    var v by remember { mutableStateOf(Viewing.read(sp)) }
    fun change(next: Viewing) { next.save(sp); v = next }
    val regions by produceSafe(emptyList<Pair<String,String>>(),Unit) { value = Listings.regions() }
    var choose by remember { mutableStateOf(false) }
    val target = remember { FocusRequester() }
    TvDialog(close) {
        SafeEffect(Unit) { delay(100); target.tryFocus() }
        Column(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(C.Bg,Color(0xff10141d),C.Bg)))
            .padding(horizontal=42.dp,vertical=20.dp)) {
            Masthead()
            Text("SETTINGS",color=C.Gold,letterSpacing=2.sp,fontSize=12.sp,modifier=Modifier.padding(top=14.dp))
            Text("Where to Watch",color=C.Text,fontSize=31.sp,fontWeight=FontWeight.Bold)
            Row(Modifier.weight(1f).padding(vertical=18.dp),horizontalArrangement=Arrangement.spacedBy(36.dp)) {
                Column(Modifier.weight(.38f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    SectionTitle("Region")
                    val country = regions.find { it.first == v.country }?.second ?: java.util.Locale("",v.country).getDisplayCountry(java.util.Locale.ENGLISH)
                    DetailAction("$country   ▾",false,{ choose = true },Modifier.focusRequester(target))
                    if (choose && regions.isNotEmpty()) PickDialog("Region",regions,v.country,{
                        change(Viewing.read(sp,it));choose=false
                    },{choose=false})
                    SectionTitle("Results")
                    fun mark(on:Boolean) = if(on) "✓   " else "○   "
                    DetailAction(mark(v.libraryFirst)+"My library first",v.libraryFirst,{change(v.copy(libraryFirst=!v.libraryFirst))})
                    DetailAction(mark(v.onlyMine)+"My subscriptions only",v.onlyMine,{change(v.copy(onlyMine=!v.onlyMine))})
                    DetailAction(mark(v.free)+"Free and ad-supported",v.free,{change(v.copy(free=!v.free))})
                    DetailAction(mark(v.paid)+"Rentals and purchases",v.paid,{change(v.copy(paid=!v.paid))})
                }
                Column(Modifier.weight(.62f)) {
                    SectionTitle("My subscriptions   ·   "+v.ids.size+" selected")
                    key(v.country) {
                        val providers by produceSafe<List<Service>?>(null,v.country) { value=Listings.providers(v.country) }
                        when {
                            providers==null -> Text("Loading services…",color=C.Muted)
                            providers.isNullOrEmpty() -> Text("Services unavailable. Check your TMDB key and connection.",color=C.Muted)
                            else -> LazyVerticalGrid(GridCells.Fixed(2),contentPadding=PaddingValues(8.dp),
                                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                items(providers.orEmpty(),key={it.id}) { p ->
                                    val on=p.id in v.ids
                                    FocusCard({ change(v.copy(ids=if(on) v.ids-p.id else v.ids+p.id)) },
                                        Modifier.fillMaxWidth().height(56.dp),scaleOnFocus=1.02f) {
                                        Row(Modifier.fillMaxSize().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                                            AsyncImage(p.logo,null,Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)))
                                            Text(p.name,Modifier.weight(1f).padding(horizontal=8.dp),color=C.Text,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                                            Text(if(on) "✓" else "○",color=if(on) C.Gold else C.Muted,fontSize=19.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Text("✓  Saved to this profile     ·     Availability via JustWatch     ·     Back to return",color=C.Muted,fontSize=13.sp)
        }
    }
}

// Only launch known installed apps. Catalog offers do not imply a title deep link.
private fun launchService(ctx: android.content.Context, id:String) {
    val pkg=when(id) {
        "8","1796" -> "com.netflix.ninja"
        "337" -> "com.disney.disneyplus"
        "9","119" -> "com.amazon.avod"
        "350" -> "com.apple.atve.amazon.appletv"
        "230" -> "ca.bellmedia.cravetv"
        else -> return
    }
    val opened=runCatching {
        val pm=ctx.packageManager
        val intent=pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if(intent!=null) ctx.startActivity(intent)
        intent!=null
    }.getOrDefault(false)
    if(!opened) android.widget.Toast.makeText(ctx,"Streaming app unavailable on this device",android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
internal fun WatchSheet(id:String,tv:Boolean,title:String,play:(()->Unit)?,close:()->Unit) {
    val sp=viewingStore()
    val ctx=LocalContext.current
    var settings by remember { mutableStateOf(false) }
    val v=remember(settings) { Viewing.read(sp) }
    val target=remember { FocusRequester() }
    TvDialog(close,dim=false) {
        SafeEffect(settings) { if(!settings) { delay(100);target.tryFocus() } }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.48f)),contentAlignment=Alignment.CenterEnd) {
            Column(Modifier.fillMaxWidth(.48f).fillMaxHeight().background(Color(0xff0d1119)).padding(28.dp)) {
                Text("Where to Watch",fontSize=27.sp,fontWeight=FontWeight.Bold,color=C.Text)
                Text(title+"   ·   "+v.country,color=C.Muted,fontSize=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                DetailAction("Region & subscriptions",false,{settings=true},Modifier.focusRequester(target),true)
                key(v) {
                    val offers by produceSafe<List<Offer>?>(null,v) { value=Listings.offers(id,tv,v).orEmpty() }
                    LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(6.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                        fun library() { if(play!=null) item { DetailAction("▶  Play from library",true,{close();play()}) } }
                        if(v.libraryFirst) library()
                        if(offers.isNullOrEmpty()) item {
                            Text(if(offers==null) "Checking availability…" else "No matching listings available. Check region, services or connection.",color=C.Muted,fontSize=14.sp)
                        }
                        for((label,rows) in offers.orEmpty().groupBy { it.kind }) {
                            item { Text(label.uppercase(),letterSpacing=1.4.sp,color=C.Gold,fontSize=12.sp) }
                            items(rows) { offer ->
                                val p=offer.service
                                val canOpen=p.id in setOf("8","1796","337","9","119","350","230")
                                val body: @Composable ()->Unit = {
                                    Row(Modifier.fillMaxWidth().padding(9.dp),verticalAlignment=Alignment.CenterVertically) {
                                        AsyncImage(p.logo,null,Modifier.size(32.dp).clip(RoundedCornerShape(5.dp)))
                                        Text(p.name,Modifier.weight(1f).padding(start=10.dp),color=C.Text,fontSize=15.sp)
                                        if(canOpen) Text("Open app ›",color=C.Gold,fontSize=12.sp)
                                    }
                                }
                                if(canOpen) FocusCard({launchService(ctx,p.id)},Modifier.fillMaxWidth(),scaleOnFocus=1.02f) { body() }
                                else body()
                            }
                        }
                        if(!v.libraryFirst) library()
                        item { DetailAction("Back to title",false,close) }
                    }
                }
                Text("Availability via JustWatch   ·   Plans may vary",color=C.Faint,fontSize=12.sp)
            }
        }
        if(settings) ServiceSettings {settings=false}
    }
}
