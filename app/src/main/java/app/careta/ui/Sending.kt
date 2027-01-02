package app.careta.ui

import android.content.ComponentName
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.careta.core.Identity
import app.careta.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The colours of whoever it goes as, which change little by little when that changes. */
@Composable
fun fading(to: Palette): Palette {
    @Composable fun one(c: Color) = animateColorAsState(c, tween(250), label = "palette").value
    return Palette(one(to.back), one(to.on), one(to.deep), one(to.lit))
}

/** The apps it can go to, the most used first, and keeping the copy on the phone, always in the same place. */
@Composable
fun Places(apps: List<ShareApp>, chosen: ShareApp, modifier: Modifier = Modifier, onChoose: (ShareApp) -> Unit) = LazyRow(modifier.fillMaxWidth().selectableGroup(), contentPadding = PaddingValues(horizontal = 12.dp)) {
    items(apps.take(4) + justCopy() + apps.drop(4), key = { it.app + it.activity }) { a -> PlaceOf(a, a.app == chosen.app && a.activity == chosen.activity) { onChoose(a) } }
}

@Composable
private fun PlaceOf(a: ShareApp, on: Boolean, onPick: () -> Unit) {
    val context = LocalContext.current; val p = LocalPalette.current
    val picture by produceState<ImageBitmap?>(null, a) { value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getActivityIcon(ComponentName(a.app, a.activity)).toBitmap(144, 144).asImageBitmap() }.getOrNull() } }
    Column(Modifier.width(78.dp).clip(RoundedCornerShape(16.dp)).selectable(on, role = Role.RadioButton, onClick = onPick).padding(horizontal = 3.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(58.dp).background(if (on) p.lit else p.rule, CircleShape), Alignment.Center) {
            val color = if (on) p.deep else Color.White
            if (a.saves) Icon(Glyph.PHOTOS, 24.dp, color) else picture?.let { Image(it, null, Modifier.size(46.dp).clip(CircleShape)) } ?: Title(a.label.take(1), 24.sp, color = color)
        }
        Text(a.label, color = if (on) Color.White else p.soft, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Who it goes as, or that it goes without any data. */
@Composable
fun GoesAs(who: Identity?, note: String?, modifier: Modifier = Modifier, title: String = who?.cityName ?: tr("No data"), mask: Dp = 92.dp) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
    val p = LocalPalette.current
    Box(Modifier.width(mask), Alignment.Center) { if (who == null) Bare(mask * .9f) else Mask(who.slot, mask, ground = p.deep) }
    Column(Modifier.weight(1f)) { Title(title, if (mask > 60.dp) 36.sp else 26.sp, color = if (who == null) Color.White else p.lit); if (note != null) Text(note, Modifier.padding(top = 4.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

/** One thing a file says about somebody. */
@Composable
fun Says(what: String, value: String, last: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
        Text(what, Modifier.width(84.dp).alignByBaseline(), color = p.soft, fontSize = 16.sp, lineHeight = 21.sp); Text(value, Modifier.weight(1f).alignByBaseline(), fontWeight = FontWeight.Bold)
    }
    if (!last) HorizontalDivider(color = p.rule)
}

/** "Gives away 3 things". */
fun givesAway(n: Int) = when (n) { 0 -> tr("It says nothing about you"); 1 -> tr("Gives away 1 thing"); else -> tr("Gives away {0} things", n) }

/** Before leaving something that would be lost. Closing the question stays. */
@Composable
fun Lose(title: String, text: String?, onStay: () -> Unit, onLeave: () -> Unit) = Confirm(title, text, tr("Stay here"), tr("Leave"), onLeave, onStay, onStay)
