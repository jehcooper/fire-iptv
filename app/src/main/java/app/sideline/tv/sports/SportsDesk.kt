package app.sideline.tv.sports

import app.sideline.tv.SidelineApp
import app.sideline.tv.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class Reel(val key:String, val game:String, val league:String, val matchup:String,
    val headline:String, val image:String?, val url:String, val nhl:String?=null,
    val teams:List<String> = emptyList(), val length:Int=0, val seen:Boolean=false, val saved:Boolean=false, val at:Long=System.currentTimeMillis(), val streams:List<String> = emptyList())

/** No IPTV calls. Poll for published media separately, with a bounded, fair retry queue. */
object SportsDesk {
    private val store by lazy { SidelineApp.ctx.getSharedPreferences(Profiles.store("sports27"),0) }
    val settings by lazy { MutableStateFlow(store.all.mapValues { it.value.toString() }.minus("clips")) }
    fun get(k:String, default:String="") = settings.value[k] ?: default
    private val offByDefault = setOf("all","board","watch","clipAlert","sound","left","basket","hideResults")
    internal fun defaultOn(k:String) = k !in offByDefault
    fun on(k:String) = settings.value[k]?.let { it == "1" } ?: defaultOn(k)
    fun set(k:String,v:String) {
        settings.value = settings.value + (k to v)
        store.edit().putString(k,v).apply()
    }
    fun toggle(k:String) = set(k,if(on(k)) "0" else "1")
    val rows = listOf("My teams","Live now","Starting soon","Highlights","League standings","Recent results")
    fun order() = (get("order").split("|")+rows).filter { it in rows }.distinct()
    fun keys(g:Game) = g.competitors.map { Leagues.teamKey(g.leagueId,it.id) }
    fun priority(g:Game) = keys(g).map { get("priority").split(",").indexOf(it) }.filter { it>=0 }.minOrNull() ?: Int.MAX_VALUE
    fun allowed(g:Game) = on("league:"+g.leagueId) && keys(g).none { !on("team:"+it) } && on("game:"+g.id)
    val clips by lazy { MutableStateFlow(runCatching { Json.decodeFromString<List<Reel>>(store.getString("clips","[]")!!) }.getOrDefault(emptyList())) }
    @Synchronized fun update(list:List<Reel>, replace:Boolean=false):List<Reel> {
        val old=clips.value
        val fresh=list.distinctBy { it.key }.filter { r -> old.none { it.key==r.key } }
        val merged=fresh+old.map { r ->
            val newer=list.find { it.key==r.key }
            when {
                newer==null -> r
                replace -> newer
                newer.streams.isNotEmpty() -> r.copy(url=newer.url,streams=newer.streams)
                else -> r
            }
        }
        if(merged==old) return emptyList()
        val keep=merged.filter { it.saved } + merged.filterNot { it.saved }.take(120)
        clips.value=keep.sortedByDescending { it.at }
        store.edit().putString("clips",Json.encodeToString(clips.value)).apply()
        return fresh
    }
    @Synchronized fun mark(key:String,save:Boolean=false) {
        val r=clips.value.find { it.key==key } ?: return
        update(listOf(if(save) r.copy(saved=!r.saved) else r.copy(seen=true)),true)
    }
    private val due=linkedMapOf<String,Pair<Game,Long>>()
    private val checked=mutableMapOf<String,Long>()
    @Synchronized fun queue(g:Game,urgent:Boolean=false) {
        if(!g.isTeamGame || g.state=="pre" || !on("collect")) return
        val now=System.currentTimeMillis()
        if(!urgent && now-(checked[g.id] ?: 0L)<(if(g.isLive) 150000L else 900000L)) return
        if(urgent || g.id !in due) due[g.id]=g to if(urgent) 0L else now
    }
    @Synchronized private fun take():Game? {
        val e=due.minByOrNull { it.value.second } ?: return null
        due.remove(e.key)
        checked[e.key]=System.currentTimeMillis()
        return e.value.first
    }
    suspend fun collectLoop(notify:(Game)->Unit) {
        while(currentCoroutineContext().isActive) {
            delay(3500)
            if(!SidelineApp.foreground || !on("collect")) continue
            val g=take() ?: continue
            if(g.leagueId !in SidelineApp.scores.board.value) continue
            try {
                val found=load(g).map { it.copy(teams=keys(g)) }
                if(update(found).isNotEmpty() && on("clipAlert")) notify(g)
            } catch (e:CancellationException) { throw e } catch (_:Exception) { /* next cycle retries */ }
        }
    }
    private suspend fun load(g:Game):List<Reel> {
        val path=Leagues.byId(g.leagueId)?.path ?: return emptyList()
        val matchup=g.competitors.joinToString(" v ") { it.shortName }
        if(g.leagueId=="nhl") return GameDetails.load(g)?.clips.orEmpty().flatMap { it.second }.mapNotNull { c ->
            val url=c.url ?: return@mapNotNull null
            Reel(g.id+":"+(c.nhlId ?: url),g.id,g.leagueId,matchup,c.line,g.home?.logo,url,c.nhlId)
        }
        return espn(path,g.id,g.leagueId,matchup,g.away?.logo)
    }

    suspend fun resolve(r:Reel):List<String> {
        val path=Leagues.byId(r.league)?.path ?: return emptyList()
        val current=clips.value.find { it.key==r.key } ?: r
        val cached=current.streams.ifEmpty { media(listOf(current.url)) }
        if(cached.isNotEmpty() && System.currentTimeMillis()-current.at < 1800000L) return cached
        return try {
            val rows=espn(path,r.game,r.league,r.matchup,r.image)
            val match=rows.find { it.key==r.key } ?: rows.singleOrNull { it.headline==r.headline }
            match?.streams.orEmpty().ifEmpty { cached }
        } catch(e:CancellationException){ throw e } catch(_:Exception){ cached }
    }

    internal fun media(urls:List<String?>) = urls.filterNotNull().filter {
        val file=it.substringBefore('?').substringBefore('#').lowercase()
        file.startsWith("https://") && (file.endsWith(".mp4") || file.endsWith(".m3u8"))
    }.distinct().take(3)

    private suspend fun espn(path:String,id:String,league:String,matchup:String,image:String?):List<Reel> {
        val root=Net.getJson("https://site.api.espn.com/apis/site/v2/sports/$path/summary?event="+id).obj()
        return root?.get("videos").arr()?.mapNotNull { it.obj() }?.mapNotNull { v ->
            val links=v["links"].obj()
            val src=links?.get("source").obj()
            val web=links?.get("web").obj()?.s("href")
            val streams=media(listOf(src?.get("HLS").obj()?.s("href"),src?.get("HD").obj()?.s("href"),
                src?.s("href"),src?.get("SD").obj()?.s("href"),src?.get("HLS").obj()?.get("HD").obj()?.s("href")))
            val url=streams.firstOrNull() ?: web?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            Reel(id+":"+(v.s("id") ?: web ?: url.substringBefore("?")),id,league,matchup,
                v.s("headline") ?: return@mapNotNull null,v.s("thumbnail") ?: image,url,length=v.s("duration")?.toIntOrNull() ?: 0,streams=streams)
        }.orEmpty()
    }
}
