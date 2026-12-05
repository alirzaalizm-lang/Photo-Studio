package com.graphix.studio.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.graphix.studio.util.Fmt

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, unit: String = "", digits: Int = 0, onDone: (() -> Unit)? = null) {
    val context = LocalContext.current
    Column {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(Fmt.ltr(Fmt.dec(context, value.toDouble(), digits) + if (unit.isNotEmpty()) " $unit" else ""), style = MaterialTheme.typography.bodyMedium)
        }
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range, onValueChangeFinished = onDone)
    }
}

@Composable
fun BitmapView(bmp: Bitmap?, modifier: Modifier, placeholder: Brush? = null) {
    Box(modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        } else if (placeholder != null) {
            Box(Modifier.fillMaxSize().background(placeholder))
        }
    }
}

/** HSV colour picker: saturation/value square plus hue bar. */
@Composable
fun HsvPicker(color: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val init = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) } }
    var hue by remember { mutableFloatStateOf(init[0]) }
    var sat by remember { mutableFloatStateOf(init[1]) }
    var value by remember { mutableFloatStateOf(init[2]) }
    val emitTo by rememberUpdatedState(onChange)
    // Follow outside changes (another stop, a swatch) without fighting an ongoing drag: only
    // re-derive HSV when the colour differs from what the current HSV produces.
    LaunchedEffect(color) {
        if (android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)) != color) {
            val h = FloatArray(3)
            android.graphics.Color.colorToHSV(color, h)
            hue = h[0]; sat = h[1]; value = h[2]
        }
    }
    fun emit() = emitTo(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(6.dp))
                .pointerInput(Unit) {
                    detectTapGestures { o ->
                        sat = (o.x / size.width).coerceIn(0f, 1f)
                        value = 1f - (o.y / size.height).coerceIn(0f, 1f)
                        emit()
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures { ch, _ ->
                        sat = (ch.position.x / size.width).coerceIn(0f, 1f)
                        value = 1f - (ch.position.y / size.height).coerceIn(0f, 1f)
                        emit()
                    }
                },
        ) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val c = Offset(sat * size.width, (1 - value) * size.height)
            drawCircle(Color.Black, 9f, c, style = Stroke(3f))
            drawCircle(Color.White, 7f, c, style = Stroke(2f))
        }
        Spacer(Modifier.height(8.dp))
        Canvas(
            Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(6.dp))
                .pointerInput(Unit) { detectTapGestures { hue = (it.x / size.width * 360f).coerceIn(0f, 359.9f); emit() } }
                .pointerInput(Unit) { detectDragGestures { ch, _ -> hue = (ch.position.x / size.width * 360f).coerceIn(0f, 359.9f); emit() } },
        ) {
            drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }))
            val x = hue / 360f * size.width
            drawRect(Color.White, Offset(x - 2f, 0f), androidx.compose.ui.geometry.Size(4f, size.height))
        }
    }
}

@Composable
fun ColorDot(color: Int, selected: Boolean = false, size: Int = 28, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(color))
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
            .pointerInput(Unit) { detectTapGestures { onClick() } },
    )
}

val SWATCHES = listOf(
    0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFFE53935, 0xFFFF7043, 0xFFFFB300, 0xFFFDD835, 0xFF7CB342,
    0xFF00897B, 0xFF00ACC1, 0xFF1E88E5, 0xFF3949AB, 0xFF8E24AA, 0xFFD81B60, 0xFF6D4C41, 0xFF263238,
).map { it.toInt() }
