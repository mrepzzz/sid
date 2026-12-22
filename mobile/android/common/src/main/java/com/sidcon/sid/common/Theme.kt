package com.sidcon.sid.common

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

val Ink = Color(0xFF0B0F14)
val Navy = Color(0xFF0B1A5C)
val Royal = Color(0xFF2F5BFF)
val Lime = Color(0xFFD4F53C)
val Dot = Color(0xFFBE0A6E)
val Paper = Color(0xFFECEFFF)
val Muted = Color(0xFF454D6E)

/**
 * Bricolage Grotesque (SIL Open Font License, see BRICOLAGE-OFL.txt) is a
 * variable font: each style picks its own weight, width and optical size.
 */
@OptIn(ExperimentalTextApi::class)
private fun bricolage(weight: Int, width: Float = 100f, opsz: Float = 14f) = FontFamily(
    Font(
        R.font.bricolage_grotesque,
        FontWeight(weight),
        variationSettings = FontVariation.Settings(
            FontVariation.weight(weight),
            FontVariation.Setting("wdth", width),
            FontVariation.Setting("opsz", opsz),
        ),
    ),
)

object SidType {
    private val text = bricolage(420)
    private val textStrong = bricolage(600)
    val brand = TextStyle(fontFamily = bricolage(800, 92f, 96f), fontSize = 52.sp, letterSpacing = (-0.055).em, color = Ink)
    val display = TextStyle(fontFamily = bricolage(720, 88f, 48f), fontSize = 34.sp, lineHeight = 36.sp, letterSpacing = (-0.03).em, color = Ink)
    val heading = TextStyle(fontFamily = bricolage(680, 94f, 24f), fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.015).em, color = Ink)
    val lead = TextStyle(fontFamily = bricolage(560, 100f, 18f), fontSize = 17.sp, lineHeight = 22.sp, color = Navy)
    val body = TextStyle(fontFamily = text, fontSize = 16.sp, lineHeight = 23.sp, color = Muted)
    val strong = TextStyle(fontFamily = textStrong, fontSize = 16.sp, lineHeight = 23.sp, color = Ink)
    val small = TextStyle(fontFamily = bricolage(460, 100f, 12f), fontSize = 13.5.sp, lineHeight = 19.sp, color = Muted)
    val button = TextStyle(fontFamily = bricolage(640, 96f, 18f), fontSize = 17.sp, letterSpacing = (-0.01).em)
    val pillName = TextStyle(fontFamily = bricolage(660, 94f, 24f), fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.015).em, color = Color.White)
    val pillStatus = TextStyle(fontFamily = bricolage(480, 100f, 14f), fontSize = 14.5.sp, color = Color.White.copy(alpha = 0.8f))
    val digits = TextStyle(fontFamily = bricolage(780, 75f, 72f), fontSize = 58.sp, lineHeight = 60.sp, letterSpacing = 0.01.em, fontFeatureSettings = "tnum", color = Color.White)
    val code = TextStyle(fontFamily = bricolage(560, 80f, 14f), fontSize = 15.sp, letterSpacing = 0.08.em, fontFeatureSettings = "tnum", color = Muted)

    val material = Typography().let { t ->
        Typography(
            headlineSmall = heading.copy(fontSize = 24.sp, lineHeight = 28.sp),
            titleLarge = heading,
            titleMedium = t.titleMedium.copy(fontFamily = textStrong),
            bodyLarge = t.bodyLarge.copy(fontFamily = text),
            bodyMedium = t.bodyMedium.copy(fontFamily = text, fontSize = 15.sp, lineHeight = 22.sp),
            bodySmall = t.bodySmall.copy(fontFamily = text),
            labelLarge = t.labelLarge.copy(fontFamily = textStrong, fontSize = 15.sp),
            labelMedium = t.labelMedium.copy(fontFamily = textStrong),
            labelSmall = t.labelSmall.copy(fontFamily = textStrong),
        )
    }
}

@Composable
fun SidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Royal, onPrimary = Color.White, background = Paper, surface = Color.White, error = Dot),
        typography = SidType.material,
        content = content,
    )
}

/** Respect "Remove animations" in Android's settings. */
@Composable
fun motionOn(): Boolean {
    val context = LocalContext.current
    return remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
}

/** The logo: Sid's pills drop into a stack, Sid opens its eyes, then the dot lands on the wordmark. */
@Composable
fun Logo(subtitle: String, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Sid(Modifier.size(66.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Wordmark(delayMs = 820)
            Text(subtitle, style = SidType.lead, modifier = Modifier.padding(top = 0.dp))
        }
    }
}

@Composable
fun Wordmark(delayMs: Int = 0) {
    val animate = motionOn()
    val drop = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (animate) {
            delay(delayMs.toLong())
            drop.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics { contentDescription = "SID" }) {
        Text("sid", style = SidType.brand, modifier = Modifier.padding(bottom = 0.dp))
        Box(
            Modifier
                .padding(start = 3.dp, bottom = 12.dp)
                .size(9.dp)
                .graphicsLayer {
                    translationY = (1f - drop.value) * -46.dp.toPx()
                    alpha = drop.value.coerceIn(0f, 1f)
                    rotationZ = (1f - drop.value) * 90f
                }
                .background(Dot),
        )
    }
}

/** The SID character: stacked pills with a face, as on the app icon. They drop in one by one and Sid blinks now and then. */
@Composable
fun Sid(modifier: Modifier = Modifier) {
    val animate = motionOn()
    val pills = remember { List(3) { Animatable(if (animate) 0f else 1f) } }
    val eyes = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        pills.forEachIndexed { i, p ->
            launch {
                delay(110L * i)
                p.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 260f))
            }
        }
        delay(560)
        eyes.animateTo(1f, tween(220))
        while (true) {
            delay(2600L + Random.nextLong(2600))
            eyes.animateTo(0.05f, tween(70))
            eyes.animateTo(1f, tween(120))
        }
    }
    Canvas(modifier.semantics { contentDescription = "Sid" }) {
        val k = size.minDimension / 840f
        fun o(x: Float, y: Float) = Offset((x - 92f) * k, (y - 140f) * k)
        fun DrawScope.pill(i: Int, x: Float, y: Float, w: Float, h: Float, r: Float, c: Brush) {
            val p = pills[i].value
            translate(top = (1f - p) * -520f * k) {
                drawRoundRect(c, o(x, y), Size(w * k, h * k), CornerRadius(r * k), alpha = p.coerceIn(0f, 1f))
            }
        }
        pill(0, 190f, 232f, 644f, 230f, 115f, Brush.linearGradient(listOf(Color(0xFF232B33), Ink), o(190f, 232f), o(834f, 462f)))
        pill(1, 190f, 346f, 644f, 230f, 115f, Brush.linearGradient(listOf(Color(0xFF21358A), Navy), o(190f, 346f), o(834f, 576f)))
        pill(2, 190f, 460f, 644f, 332f, 150f, Brush.linearGradient(listOf(Color(0xFF5A7DFF), Royal, Color(0xFF1D42DC)), o(190f, 460f), o(834f, 792f)))
        val face = pills[2].value
        translate(top = (1f - face) * -520f * k) {
            val open = eyes.value
            for ((x, px) in listOf(412f to 420f, 612f to 604f)) {
                val eye = Path().apply { addOval(androidx.compose.ui.geometry.Rect(o(x, 612f), 62f * k)) }
                clipPath(eye) {
                    drawCircle(Color.White, 62f * k, o(x, 612f))
                    drawCircle(Ink, 34f * k, o(px, 622f))
                    drawCircle(Color.White, 11f * k, o(px + 12f, 608f))
                    // The lid closes from the top.
                    drawRect(Color(0xFF4A70FF), o(x - 62f, 550f), Size(124f * k, 124f * (1f - open) * k))
                }
            }
            for (x in listOf(330f, 694f)) drawOval(Dot.copy(alpha = 0.35f), o(x - 30f, 680f), Size(60f * k, 36f * k))
            val smile = Path().apply {
                val a = o(472f, 706f)
                val c = o(512f, 740f)
                val b = o(552f, 706f)
                moveTo(a.x, a.y)
                quadraticTo(c.x, c.y, b.x, b.y)
            }
            drawPath(smile, Lime, style = Stroke(width = 22f * k, cap = StrokeCap.Round))
        }
    }
}

@Composable
fun LimeButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, spring(stiffness = Spring.StiffnessHigh), label = "press")
    Box(
        modifier
            .scale(s)
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(50))
            .background(Lime)
            .clickable(press, indication = androidx.compose.material3.ripple(color = Ink), role = Role.Button, onClick = onClick)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = SidType.button, color = Ink) }
}

private val pillRadius = 34.dp

/** A pill of the stack. A tucked pill sits under the next one, so it leaves room at the bottom. */
@Composable
fun Pill(
    color: Color,
    tucked: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(pillRadius)
    val brush = when (color) {
        Ink -> Brush.linearGradient(listOf(Color(0xFF232B33), Ink, Color(0xFF020406)))
        Navy -> Brush.linearGradient(listOf(Color(0xFF21358A), Navy, Color(0xFF060F42)))
        Royal -> Brush.linearGradient(listOf(Color(0xFF4A70FF), Royal, Color(0xFF1D42DC)))
        else -> Brush.linearGradient(listOf(color, color))
    }
    Column(
        modifier
            .fillMaxWidth()
            .shadow(18.dp, shape, ambientColor = Navy, spotColor = Navy)
            .clip(shape)
            .background(brush)
            .let { if (onClick != null) it.clickable(onClickLabel = onClickLabel, onClick = onClick) else it }
            .padding(start = 28.dp, end = 24.dp, top = 22.dp, bottom = if (tucked) 22.dp + StackOverlap else 22.dp),
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

val StackOverlap: Dp = 30.dp

/** Pills tucked under each other, as on the computer: each one sits on top of the one before. */
@Composable
fun <T> PillStack(items: List<T>, modifier: Modifier = Modifier, pill: @Composable (item: T, tucked: Boolean) -> Unit) {
    Layout(content = { items.forEachIndexed { i, item -> pill(item, i < items.lastIndex) } }, modifier = modifier) { ms, c ->
        val overlap = StackOverlap.roundToPx()
        val placed = ms.map { it.measure(c.copy(minHeight = 0)) }
        val height = (placed.sumOf { it.height } - overlap * (placed.size - 1)).coerceAtLeast(0)
        layout(c.maxWidth, height) {
            var y = 0
            placed.forEach {
                it.placeRelative(0, y)
                y += it.height - overlap
            }
        }
    }
}

/** A name on the left and a status on the right, the usual inside of a pill. */
@Composable
fun PillRow(name: String, status: String, trailing: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = SidType.pillName, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        if (trailing != null) trailing() else Text(status, style = SidType.pillStatus)
    }
}

/** A white card for things that aren't rules. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color.White).padding(20.dp),
        content = content,
    )
}
