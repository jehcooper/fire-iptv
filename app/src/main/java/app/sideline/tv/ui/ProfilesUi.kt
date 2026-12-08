package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.data.Profiles
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** Built-in avatars: original designs (a colour pair and a symbol). */
private val AVATARS: List<Triple<Color, Color, ImageVector>> = listOf(
    Triple(Color(0xFFD4AF37), Color(0xFF8A6A12), Icons.Filled.Star),
    Triple(Color(0xFF31B9D9), Color(0xFF145A73), Icons.Filled.SportsHockey),
    Triple(Color(0xFFE5484D), Color(0xFF7A1E22), Icons.Filled.Movie),
    Triple(Color(0xFF46A758), Color(0xFF1D5A2A), Icons.Filled.SportsSoccer),
    Triple(Color(0xFF8E7CF0), Color(0xFF3F2F8F), Icons.Filled.MusicNote),
    Triple(Color(0xFFF76B15), Color(0xFF7D3207), Icons.Filled.SportsFootball),
    Triple(Color(0xFF12A594), Color(0xFF07524A), Icons.Filled.Pets),
    Triple(Color(0xFFD6409F), Color(0xFF6E1B50), Icons.Filled.Favorite),
    Triple(Color(0xFF3E63DD), Color(0xFF1A2E73), Icons.Filled.SportsBasketball),
    Triple(Color(0xFF8D8D86), Color(0xFF3B3B37), Icons.Filled.Coffee),
    Triple(Color(0xFFFFC53D), Color(0xFF8C5A00), Icons.Filled.WbSunny),
    Triple(Color(0xFF5BB98B), Color(0xFF235E43), Icons.Filled.SportsBaseball),
)

/** A person's picture: their photo, or a built-in avatar. */
@Composable
fun ProfileAvatar(p: Profiles.Profile, size: Dp, modifier: Modifier = Modifier) {
    val ver by Profiles.photoVersion.collectAsState()
    Box(modifier.size(size).clip(CircleShape), contentAlignment = Alignment.Center) {
        if (p.avatar == "photo" && Profiles.photoFile(p.id).exists()) {
            AsyncImage(model = coil.request.ImageRequest.Builder(LocalContext.current).data(Profiles.photoFile(p.id))
                .memoryCacheKey("${p.id}:$ver").diskCacheKey("${p.id}:$ver").build(),
                contentDescription = p.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else BuiltInAvatar(p.avatar.removePrefix("a:").toIntOrNull() ?: 0, size)
    }
}

@Composable
private fun BuiltInAvatar(i: Int, size: Dp) {
    val (a, b, icon) = AVATARS[i.mod(AVATARS.size)]
    Box(Modifier.size(size).background(Brush.linearGradient(listOf(a, b))), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(size * 0.52f))
    }
}

/** "Who's watching?" — switch person, add one, or edit one. */
@Composable
fun ProfilesDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val list by Profiles.all.collectAsState()
    var editing by remember { mutableStateOf<Profiles.Profile?>(null) }
    var adding by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    editing?.let { p -> ProfileEditor(list.firstOrNull { it.id == p.id } ?: p, onDone = { editing = null }); return }
    if (adding) {
        SearchDialog("", "Name for the new profile", onSearch = { n -> adding = false; editing = Profiles.add(n) }, onDismiss = { adding = false },
            placeholder = "Name", actionLabel = "Add")
        return
    }
    LaunchedEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Who's watching?", color = C.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(28.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(28.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)) {
                    items((list).distinctBy { it.id }, key = { it.id }) { p ->
                        val isCur = p.id == Profiles.currentId
                        var f by remember { mutableStateOf(false) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(140.dp)) {
                            FocusCard(onClick = { if (isCur) onDismiss() else Profiles.switchTo(ctx, p.id) }, onMenu = { editing = p },
                                shape = CircleShape, scaleOnFocus = 1.08f,
                                modifier = Modifier.size(120.dp).then(if (isCur) Modifier.focusRequester(first) else Modifier)
                                    .onFocusChanged { f = it.hasFocus }) { _ ->
                                ProfileAvatar(p, 120.dp)
                            }
                            Text(p.name, color = if (f) C.Text else C.Muted, fontSize = 17.sp, fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                            if (isCur) Text("watching now", color = C.Accent, fontSize = 12.sp)
                        }
                    }
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(140.dp)) {
                            FocusCard(onClick = { adding = true }, shape = CircleShape, scaleOnFocus = 1.08f, modifier = Modifier.size(120.dp)) { _ ->
                                Box(Modifier.fillMaxSize().background(C.Surface2), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Add, contentDescription = "Add", tint = C.Muted, modifier = Modifier.size(52.dp))
                                }
                            }
                            Text("Add profile", color = C.Muted, fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text("OK: switch · ≡ on a profile: name, picture or remove", color = C.Faint, fontSize = 14.sp)
            }
        }
    }
}

/** Name, picture (built-in or a photo sent from your phone) and remove. */
@Composable
private fun ProfileEditor(p: Profiles.Profile, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var renaming by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    if (renaming) {
        SearchDialog(p.name, "Profile name", onSearch = { Profiles.rename(p.id, it); renaming = false }, onDismiss = { renaming = false },
            placeholder = "Name", actionLabel = "Save")
        return
    }
    LaunchedEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(760.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(p, 72.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(p.name, color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Text("Pick a picture", color = C.Muted, fontSize = 14.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
                    items(Profiles.BUILT_IN) { i ->
                        val sel = p.avatar == "a:$i"
                        FocusCard(onClick = { Profiles.setAvatar(p.id, "a:$i") }, shape = CircleShape, scaleOnFocus = 1.1f,
                            modifier = Modifier.size(64.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                                .border(if (sel) 3.dp else 0.dp, if (sel) C.Accent else Color.Transparent, CircleShape)) { _ ->
                            BuiltInAvatar(i, 64.dp)
                        }
                    }
                }
                Text("Your own photo: open the phone remote (Settings → Phone remote) on your phone and choose a photo under \"Profile pictures\".",
                    color = C.Faint, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("✎ Rename", false, onClick = { renaming = true })
                    if (p.avatar == "photo") Chip("Use a built-in picture", false, onClick = { Profiles.setAvatar(p.id, "a:0") })
                    if (p.id != Profiles.MAIN && p.id != Profiles.currentId) Chip("Remove profile", false, onClick = {
                        Confirm.ask("Remove ${p.name}?", "Their watchlist, Continue watching and Trakt sign-in on this TV are deleted.", "Remove", destructive = true) {
                            Profiles.delete(ctx, p.id); onDone()
                        }
                    })
                    Chip("Done", true, onClick = onDone)
                }
            }
        }
    }
}
