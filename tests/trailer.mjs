// Run the exact HTML script embedded in TrailerActivity with a fake YouTube player.
import fs from 'node:fs'
import vm from 'node:vm'
import assert from 'node:assert/strict'
const src = fs.readFileSync('app/src/main/java/app/sideline/tv/player/TrailerActivity.kt','utf8')
const script = src.split('<script>')[1].split('</script>')[0]
  .replace('${org.json.JSONObject.quote(keys[index])}', '"testid"')
  .replaceAll('$generation','7')
let events, state=-1, visibility
const calls=[]
const player={
  playVideo(){ calls.push('play'); state=1 },
  pauseVideo(){ calls.push('pause'); state=2 },
  getPlayerState(){return state}, getCurrentTime(){return 3},
  getDuration(){return 60},getPlaybackQuality(){return 'hd720'}
}
const ctx=vm.createContext({
 document:{hidden:false,addEventListener(_,cb){visibility=cb}},
 Cooper:{ended(id){calls.push(id)},error(id,code){calls.push([id,code])}},
 YT:{Player:function(_,opts){events=opts.events;return player}}
})
vm.runInContext(script,ctx)
ctx.onYouTubeIframeAPIReady()
events.onReady({target:player})
assert.equal(state,1)
assert.equal(JSON.parse(ctx.readPlayback()).id,7)
ctx.command('pause');ctx.command('pause');ctx.kick()
assert.equal(state,2)
ctx.command('play');ctx.command('play')
assert.equal(state,1)
ctx.command('toggle')
assert.equal(state,2)
ctx.document.hidden=true;visibility()
calls.length=0
ctx.kick();ctx.command('play');events.onReady({target:player})
events.onStateChange({data:0});events.onError({data:101})
assert.deepEqual(calls,[])
events.onStateChange({data:1,target:player})
assert.deepEqual(calls,['pause'])
ctx.document.hidden=false;visibility()
ctx.command('play')
events.onStateChange({data:0});events.onError({data:101})
assert.deepEqual(calls,['pause','play',7,[7,'101']])
console.log('Trailer controls, hidden playback and callback IDs passed')
