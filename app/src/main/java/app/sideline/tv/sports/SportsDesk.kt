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
    val teams:List<String> = emptyList(), val length:Int=0, val seen:Boolean=false, val saved:Boolean=false, val at:Long=System.currentTimeMillis())

/** No IPTV calls. Poll for published media separately, with a bounded, fair retry queue. */
object SportsDesk {
    private val store by lazy { SidelineApp.ctx.getSharedPreferences(Profiles.store("sports27"),0) }
    val settings by lazy { MutableStateFlow(store.all.mapValues { it.value.toString() }.minus("clips")) }
    fun get(k:String, default:String="") = settings.value[k] ?: default
    fun on(k:String) = get(k, if(k in listOf("board","watch","clipAlert","sound","left","basket","hideResults")) "0" else "1")=="1"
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
        if(fresh.isEmpty() && !replace) return emptyList()
        val merged=(fresh+old.map { r -> if(replace) list.find { it.key==r.key } ?: r else r })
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
        val root=Net.getJson("https://site.api.espn.com/apis/site/v2/sports/$path/summary?event="+g.id).obj()
        return root?.get("videos").arr()?.mapNotNull { it.obj() }?.mapNotNull { v ->
            val links=v["links"].obj()
            val src=links?.get("source").obj()
            val web=links?.get("web").obj()?.s("href")
            val media=src?.get("HLS").obj()?.s("href") ?: src?.get("HD").obj()?.s("href") ?: src?.s("href")
            val url=(if(Recaps.country()=="US") media ?: web else web)?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            Reel(g.id+":"+(v.s("id") ?: url.substringBefore("?")),g.id,g.leagueId,matchup,
                v.s("headline") ?: return@mapNotNull null,v.s("thumbnail") ?: g.away?.logo,url,length=v.s("duration")?.toIntOrNull() ?: 0)
        }.orEmpty()
    }
}
