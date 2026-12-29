package es.boya.movil

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Piezas de «Ver el PC», «Enseñar mi móvil» y «Pantalla y control», con el aspecto de la portada. */

@Composable
internal fun BoyaPage(title: String, sub: String, onBack: () -> Unit, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) BoyaDark else BoyaLight) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Compact {
                val bars = WindowInsets.systemBars.asPaddingValues()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = state,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = bars.calculateTopPadding() + 10.dp, bottom = bars.calculateBottomPadding() + 28.dp)
                    ) {
                        item(key = "p:head") {
                            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Volver", onClick = onBack), contentAlignment = Alignment.Center) {
                                    Text("‹", fontSize = 32.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.width(6.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                                    if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        content()
                    }
                    StatusScrim()
                }
            }
        }
    }
}

@Composable
internal fun Group(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp)) {
        GroupLabel(title)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
    }
}

@Composable
internal fun Rule() { Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) }

/** Elegir una de pocas opciones. */
@Composable
internal fun Seg(options: List<String>, selected: Int, enabled: Boolean = true, onPick: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(cs.surfaceVariant).padding(3.dp)) {
        for ((i, t) in options.withIndex()) {
            val on = i == selected
            Box(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(11.dp)).background(if (on) cs.primary else Color.Transparent).clickable(enabled = enabled) { onPick(i) }.padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(t, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) cs.onPrimary else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun Field(label: String, value: String = "", content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (value.isNotEmpty()) Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        content()
    }
}

/** Fila con icono. `end` es lo de la derecha: un interruptor, una flecha o nada. */
@Composable
internal fun Line2(title: String, sub: String, @DrawableRes icon: Int, color: Color, onClick: (() -> Unit)? = null, end: @Composable () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val m = if (onClick != null) Modifier.fillMaxWidth().clickable(onClick = onClick) else Modifier.fillMaxWidth()
    Row(m.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, lineHeight = 17.sp, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        end()
    }
}

@Composable
internal fun Arrow(open: Boolean = false) { Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f)) }

@Composable
internal fun SwitchLine(title: String, sub: String, @DrawableRes icon: Int, color: Color, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Line2(title, sub, icon, color, if (enabled) ({ onChange(!on) }) else null) { Switch(checked = on, onCheckedChange = onChange, enabled = enabled) }
}

/** Fila con icono y, debajo, el control que la cambia. */
@Composable
internal fun BlockLine(title: String, sub: String, @DrawableRes icon: Int, color: Color, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Line2(title, sub, icon, color)
        content()
    }
}

/** Calidad y fluidez: iguales en los dos sentidos. */
@Composable
internal fun QualityFields(q: String, fps: Int, enabled: Boolean, onQ: (String) -> Unit, onFps: (Int) -> Unit) {
    val keys = listOf("low", "mid", "high")
    val quick = listOf(30, 60, 120)
    var custom by remember { mutableStateOf(fps !in quick) }
    Field("Calidad") { Seg(listOf("Baja", "Media", "Alta"), keys.indexOf(q), enabled) { onQ(keys[it]) } }
    Field("Fluidez (FPS)") {
        Seg(listOf("30", "60", "120", "A medida"), if (custom) 3 else quick.indexOf(fps), enabled) { i -> custom = i == 3; if (i < 3) onFps(quick[i]) }
    }
    if (custom) Field("A medida", "$fps FPS") {
        Slider(value = fps.toFloat(), onValueChange = { onFps((Math.round(it / 5f) * 5).coerceIn(10, 120)) }, enabled = enabled, valueRange = 10f..120f, steps = 21)
    }
    if (fps > 60) Note("Por encima de 60, solo si el PC y el Wi-Fi aguantan.")
    Spacer(Modifier.height(8.dp))
}

/** Lo que no se puede quitar. */
@Composable
internal fun AlwaysOn(text: String) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).clip(RoundedCornerShape(24.dp)).background(okColor().copy(alpha = 0.14f)).padding(horizontal = 16.dp, vertical = 15.dp)) {
        Icon(painterResource(R.drawable.ic_h_shield), contentDescription = null, tint = okColor(), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text("Siempre activo", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Dibujo del PC en la cabecera de «Ver el PC». */
@Composable
internal fun PcPicture(label: String) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp).clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(cs.primaryContainer, cs.surface))).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.width(190.dp).height(108.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF0E0E15)).border(3.dp, cs.primary.copy(alpha = 0.4f), RoundedCornerShape(9.dp)).padding(horizontal = 14.dp, vertical = 14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.width(80.dp).height(54.dp).clip(RoundedCornerShape(5.dp)).background(cs.primary.copy(alpha = 0.4f)))
                Box(Modifier.width(66.dp).height(36.dp).clip(RoundedCornerShape(5.dp)).background(blueColor().copy(alpha = 0.4f)))
            }
        }
        if (label.isNotEmpty()) Text(label, fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
    }
}

/** Fila con icono que se despliega dentro de un grupo. */
@Composable
internal fun Fold(title: String, sub: String, @DrawableRes icon: Int, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Line2(title, sub, icon, MaterialTheme.colorScheme.primary, { open = !open }) { Arrow(open) }
        if (open) Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }
}
