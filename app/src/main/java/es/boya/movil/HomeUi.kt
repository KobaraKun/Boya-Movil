package es.boya.movil

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Piezas de la pantalla principal: cabecera, conexión, cuadros de funciones y lista de ajustes. */

/** Material separa las letras y las líneas de más para textos tan cortos. */
@Composable
internal fun Compact(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(letterSpacing = 0.sp, lineHeight = TextUnit.Unspecified), content = content)
}

@Composable
private fun dark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

// en claro hacen falta tonos más oscuros para que se lean sobre blanco
@Composable
internal fun okColor(): Color = if (dark()) Color(0xFF34D399) else Color(0xFF0B7A55)

@Composable
internal fun blueColor(): Color = if (dark()) Color(0xFF6AA8FF) else Color(0xFF1D4ED8)

@Composable
internal fun warnColor(): Color = if (dark()) Color(0xFFFBBF24) else Color(0xFF9A5B00)

/** Deja la hora y la batería sobre fondo liso: el contenido se desvanece antes de llegar a ellas. */
@Composable
internal fun StatusScrim() {
    val bg = MaterialTheme.colorScheme.background
    val top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(top).background(bg))
        Box(Modifier.fillMaxWidth().height(10.dp).background(Brush.verticalGradient(listOf(bg, bg.copy(alpha = 0f)))))
    }
}

@Composable
internal fun HomeHeader() {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(12.dp)
        Box(
            Modifier.size(44.dp).clip(shape).background(Color(0xFF12121C)).border(1.dp, Color(0xFF2A2A38), shape),
            contentAlignment = Alignment.Center
        ) {
            // el dibujo del icono trae un margen que Android recorta: aquí se recorta igual
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(66.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Boya Móvil", fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text("Tus avisos, en la isla de tu PC", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Chip(@DrawableRes icon: Int, color: Color, size: Int, bg: Color = color.copy(alpha = 0.16f)) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(21.dp))
    }
}

/** Estado de la conexión con el PC. `pill` es la etiqueta de la derecha (vacía = sin etiqueta). */
@Composable
internal fun ConnCard(color: Color, @DrawableRes icon: Int, title: String, sub: String, pill: String, actions: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(24.dp)).background(cs.surface).animateContentSize().padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(icon, color, 44)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, fontSize = 13.sp, lineHeight = 18.sp, color = cs.onSurfaceVariant)
            }
            if (pill.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    pill, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        actions()
    }
}

/** Una función de Boya. Sin conexión se ve apagada, pero se puede tocar: el estado puede haberse quedado viejo. */
@Composable
internal fun Tile(title: String, sub: String, @DrawableRes icon: Int, color: Color, main: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg = if (main) Brush.linearGradient(listOf(cs.primaryContainer, if (dark()) Color(0xFF1B1733) else Color(0xFFF7F3FF))) else Brush.linearGradient(listOf(cs.surface, cs.surface))
    Column(
        modifier.heightIn(min = 124.dp).clip(RoundedCornerShape(24.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        if (main) Chip(icon, cs.onPrimary, 38, cs.primary) else Chip(icon, color, 38)
        Column(Modifier.padding(top = 14.dp)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, fontSize = 12.sp, lineHeight = 16.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Tiles(online: Boolean, onView: () -> Unit, onShow: () -> Unit, onLive: () -> Unit, onTune: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).alpha(if (online) 1f else 0.5f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {   // los dos cuadros, igual de altos
            Tile("Ver el PC", "Verlo y controlarlo", R.drawable.ic_h_pc, MaterialTheme.colorScheme.primary, true, Modifier.weight(1f).fillMaxHeight(), onView)
            Tile("Enseñar mi móvil", "En una ventana del PC", R.drawable.ic_h_show, MaterialTheme.colorScheme.primary, false, Modifier.weight(1f).fillMaxHeight(), onShow)
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {   // los dos cuadros, igual de altos
            Tile("Equipo en vivo", "Procesador, memoria…", R.drawable.ic_h_live, okColor(), false, Modifier.weight(1f).fillMaxHeight(), onLive)
            Tile("Ajustes del PC", "Opciones de Boya", R.drawable.ic_h_tune, blueColor(), false, Modifier.weight(1f).fillMaxHeight(), onTune)
        }
    }
}

@Composable
internal fun GroupLabel(text: String) {
    Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 10.dp))
}

/** Fondo común de la lista de ajustes: cada fila es un trozo de la misma tarjeta. */
@Composable
private fun Modifier.group(first: Boolean, last: Boolean): Modifier {
    val t = if (first) 24.dp else 0.dp
    val b = if (last) 24.dp else 0.dp
    return this.fillMaxWidth().clip(RoundedCornerShape(topStart = t, topEnd = t, bottomEnd = b, bottomStart = b)).background(MaterialTheme.colorScheme.surface)
}

@Composable
private fun Line() {
    Box(Modifier.padding(start = 68.dp, end = 16.dp).fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)))
}

/** Fila de ajustes que se despliega. */
@Composable
internal fun SetRow(
    title: String, summary: String, @DrawableRes icon: Int, color: Color, first: Boolean = false, last: Boolean = false,
    startOpen: Boolean = false, onToggle: ((Boolean) -> Unit)? = null, content: @Composable () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Column(Modifier.group(first, last).animateContentSize()) {
        if (!first) Line()
        Row(
            Modifier.fillMaxWidth().clickable { open = !open; onToggle?.invoke(open) }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Chip(icon, color, 38, cs.surfaceVariant)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(summary, fontSize = 12.5.sp, color = cs.onSurfaceVariant)
            }
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f))
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

/** Fila de ajustes que lleva a otra pantalla. */
@Composable
internal fun NavRow(title: String, summary: String, @DrawableRes icon: Int, color: Color, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.group(first = false, last = false)) {
        Line()
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(icon, color, 38, cs.surfaceVariant)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(summary, fontSize = 12.5.sp, color = cs.onSurfaceVariant)
            }
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
}

/** Fila suelta dentro de la lista de ajustes (las apps del filtro). */
@Composable
internal fun GroupItem(content: @Composable () -> Unit) {
    Box(Modifier.group(first = false, last = false).padding(horizontal = 16.dp, vertical = 6.dp)) { content() }
}
