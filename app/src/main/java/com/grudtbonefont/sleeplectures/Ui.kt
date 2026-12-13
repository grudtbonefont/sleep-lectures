package com.grudtbonefont.sleeplectures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object C {
    val Bg = Color(0xFF1E1E1E)
    val Surface = Color(0xFF2A2A2A)
    val Surface2 = Color(0xFF333333)
    val Border = Color(0xFF444444)
    val Text = Color(0xFFE0E0E0)
    val TextDim = Color(0xFF9E9E9E)
    val TextRead = Color(0xFF7A7A7A)
    val Accent = Color(0xFFF2F2F2)
    val Highlight = Color(0xFF4A4A4A)
}

private val Sharp = RoundedCornerShape(0.dp)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Accent, onPrimary = C.Bg,
            secondary = C.TextDim, onSecondary = C.Bg,
            background = C.Bg, onBackground = C.Text,
            surface = C.Surface, onSurface = C.Text,
            surfaceVariant = C.Surface2, onSurfaceVariant = C.TextDim,
            surfaceContainer = C.Surface, surfaceContainerHigh = C.Surface, surfaceContainerHighest = C.Surface2,
            outline = C.Border,
        ),
        shapes = Shapes(Sharp, Sharp, Sharp, Sharp, Sharp),
        content = content,
    )
}

/** Прямоугольная кнопка с иконкой и подписью. */
@Composable
fun SharpButton(
    text: String?,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    enabled: Boolean = true,
    height: Int = 44,
) {
    val bg = if (filled) C.Accent else C.Surface
    val fg = if (!enabled) C.TextRead else if (filled) C.Bg else C.Text
    Row(
        modifier
            .heightIn(min = height.dp)
            .background(bg, RectangleShape)
            .border(1.dp, if (filled) C.Accent else C.Border, RectangleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) Icon(icon, contentDescription = text, tint = fg, modifier = Modifier.size(22.dp))
        if (icon != null && text != null) Spacer(Modifier.width(6.dp))
        if (text != null) Text(text, color = fg, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Квадратная иконка-кнопка без скруглений. */
@Composable
fun SharpIconButton(icon: ImageVector, desc: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                    size: Int = 44, tint: Color = C.Text, enabled: Boolean = true) {
    Box(
        modifier.size(size.dp).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = desc, tint = if (enabled) tint else C.TextRead, modifier = Modifier.size((size * 0.55f).dp)) }
}

/** Слайдер с прямоугольным бегунком. value 0..1 */
@Composable
fun SharpSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, onFinished: () -> Unit = {}) {
    var width by remember { mutableFloatStateOf(1f) }
    val cur by rememberUpdatedState(onChange)
    val fin by rememberUpdatedState(onFinished)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(Unit) {
                detectTapGestures { o -> cur((o.x / size.width).coerceIn(0f, 1f)); fin() }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = { fin() },
                    onDragCancel = { fin() },
                ) { change, _ ->
                    change.consume()
                    cur((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        width = size.width
        val v = value.coerceIn(0f, 1f)
        val trackH = 4.dp.toPx()
        val thumbW = 8.dp.toPx()
        val thumbH = 22.dp.toPx()
        val y = size.height / 2
        val usable = size.width - thumbW
        val x = thumbW / 2 + usable * v
        drawRect(C.Border, Offset(0f, y - trackH / 2), Size(size.width, trackH))
        drawRect(C.TextDim, Offset(0f, y - trackH / 2), Size(x, trackH))
        drawRect(C.Accent, Offset(x - thumbW / 2, y - thumbH / 2), Size(thumbW, thumbH))
    }
}

@Composable
fun SharpProgress(progress: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).background(C.Border)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(C.Accent))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = C.TextDim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = modifier)
}
