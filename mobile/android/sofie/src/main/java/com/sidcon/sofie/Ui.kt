package com.sidcon.sofie

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidcon.sid.common.Card
import com.sidcon.sid.common.Dot
import com.sidcon.sid.common.Ink
import com.sidcon.sid.common.Lime
import com.sidcon.sid.common.LimeButton
import com.sidcon.sid.common.Navy
import com.sidcon.sid.common.Paper
import com.sidcon.sid.common.Royal
import com.sidcon.sid.common.SidTheme
import com.sidcon.sid.common.SidType
import com.sidcon.sid.common.motionOn

/** Sofie: a magenta pill on a royal one. She sleeps at bedtime and breathes slowly. */
@Composable
fun Sofie(asleep: Boolean, modifier: Modifier = Modifier) {
    val animate = motionOn()
    val drop = remember { Animatable(if (animate) 0f else 1f) }
    val breath = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        drop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 220f))
        while (true) {
            breath.animateTo(1f, tween(2200))
            breath.animateTo(0f, tween(2600))
        }
    }
    Canvas(modifier.semantics { contentDescription = "Sofie" }) {
        val k = size.width / 644f
        val top = (1f - drop.value) * -400f * k + breath.value * 14f * k
        drawRoundRect(
            Brush.linearGradient(listOf(Color(0xFF5A7DFF), Royal, Color(0xFF1D42DC)), Offset(0f, 262f * k), Offset(644f * k, 492f * k)),
            Offset(0f, 262f * k), Size(644f * k, 230f * k), CornerRadius(115f * k),
        )
        translate(top = top) {
            drawRoundRect(
                Brush.linearGradient(listOf(Color(0xFFE03A93), Dot, Color(0xFF93064F)), Offset.Zero, Offset(644f * k, 364f * k)),
                Offset.Zero, Size(644f * k, 364f * k), CornerRadius(150f * k),
            )
            for (x in listOf(222f, 422f)) {
                if (asleep) {
                    val lid = Path().apply { moveTo((x - 60) * k, 162f * k); quadraticTo(x * k, 218f * k, (x + 60) * k, 162f * k) }
                    drawPath(lid, Color.White, style = Stroke(26f * k, cap = StrokeCap.Round))
                } else {
                    drawCircle(Color.White, 62f * k, Offset(x * k, 170f * k))
                    drawCircle(Ink, 34f * k, Offset(x * k, 180f * k))
                    drawCircle(Color.White, 11f * k, Offset((x + 12f) * k, 166f * k))
                }
            }
            val smile = Path().apply { moveTo(282f * k, 266f * k); quadraticTo(322f * k, 300f * k, 362f * k, 266f * k) }
            drawPath(smile, Lime, style = Stroke(22f * k, cap = StrokeCap.Round))
        }
    }
}

/** The biggest size at which every word fits on a line and the whole title in the space. */
@Composable
private fun BigTitle(text: String, maxWidth: Int, maxHeight: Int) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = remember(text, maxWidth, maxHeight, density) {
        fun at(size: Int): TextStyle = with(density) {
            // In dp, so a phone set to large text doesn't push the message off the screen.
            SidType.display.copy(fontSize = size.dp.toSp(), lineHeight = (size * 1.02f).dp.toSp(), color = Color.White)
        }
        val words = text.split(Regex("\\s+"))
        val size = (120 downTo 26 step 2).firstOrNull { s ->
            val st = at(s)
            words.all { measurer.measure(it, st).size.width <= maxWidth } &&
                measurer.measure(text, st, constraints = Constraints(maxWidth = maxWidth)).size.height <= maxHeight
        } ?: 26
        at(size)
    }
    Text(text, style = style)
}

/** What covers the child's screen. */
@Composable
fun MessageScreen(m: Message, onClose: () -> Unit, onEmergency: () -> Unit) {
    val back = if (m.asleep) listOf(Color(0xFF060F42), Navy) else listOf(Color(0xFF1D42DC), Royal)
    SidTheme {
        BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(back)).padding(start = 28.dp, end = 28.dp, top = 48.dp, bottom = 72.dp)) {
            val wide = maxWidth > maxHeight
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val words: @Composable (Modifier, Int, Int) -> Unit = { mod, tw, th ->
                Column(mod, verticalArrangement = Arrangement.Center) {
                    BigTitle(m.title, tw, th)
                    if (m.text.isNotBlank()) {
                        Spacer(Modifier.height(16.dp))
                        Text(m.text, style = SidType.heading.copy(color = Color.White, fontSize = 24.sp, lineHeight = 31.sp))
                    }
                }
            }
            val buttons: @Composable () -> Unit = {
                if (m.closable) {
                    LimeButton("OK", onClose, Modifier.fillMaxWidth())
                } else {
                    Text("Daddy will close this.", style = SidType.lead.copy(color = Color.White))
                    TextButton(onClick = onEmergency) { Text("Emergency call", style = SidType.strong.copy(color = Lime)) }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    words(Modifier.weight(1.6f), (w * 0.58f).toInt(), (h * 0.62f).toInt())
                    Spacer(Modifier.size(28.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Sofie(m.asleep, Modifier.size(150.dp, 115.dp))
                        Spacer(Modifier.height(24.dp))
                        buttons()
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.height(24.dp))
                    Sofie(m.asleep, Modifier.size(168.dp, 128.dp))
                    words(Modifier.weight(1f), w, (h * 0.42f).toInt())
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { buttons() }
                }
            }
        }
    }
}

/** What the setup screen shows. */
data class Setup(
    val linked: Boolean = false,
    val overlay: Boolean = false,
    val battery: Boolean = false,
    val protectedBy: String? = null,
)

class SetupActions(
    val scan: ((String?) -> Unit) -> Unit,
    val link: (String) -> String?,
    val allowOverlay: () -> Unit,
    val allowBattery: () -> Unit,
)

@Composable
fun SetupScreen(s: Setup, a: SetupActions) {
    SidTheme {
        Box(Modifier.fillMaxSize().background(Paper).systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Sofie(asleep = false, Modifier.size(84.dp, 64.dp))
                    Text("sofie", style = SidType.brand)
                }
                when {
                    !s.linked -> LinkCard(a)
                    !s.overlay -> Step(
                        "Let Sofie cover the screen",
                        "In the next screen, turn on Sofie under Display over other apps. Without it, messages come as small notifications.",
                        "Open settings", a.allowOverlay,
                    )
                    !s.battery -> Step(
                        "Keep Sofie connected",
                        "Let Sofie run in the background, so a message arrives right away even if the phone was resting.",
                        "Allow", a.allowBattery,
                    )
                    else -> Card {
                        Text("Sofie is on", style = SidType.heading)
                        Text("Your parent can send a message to this phone from their Mac.", style = SidType.body)
                    }
                }
                if (s.linked && s.protectedBy == null) {
                    Card {
                        Text("This phone isn't protected", style = SidType.heading)
                        Text("Sofie can still be removed in Settings. To prevent that, SID has to manage this phone, or Sofie itself. Sofie's setup guide explains how.", style = SidType.body)
                    }
                }
            }
        }
    }
}

@Composable
private fun Step(title: String, text: String, button: String, onClick: () -> Unit) {
    Card {
        Text(title, style = SidType.heading)
        Text(text, style = SidType.body)
        Spacer(Modifier.height(4.dp))
        LimeButton(button, onClick, Modifier.fillMaxWidth())
    }
}

@Composable
private fun LinkCard(a: SetupActions) {
    var typing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    Card {
        Text("Connect to your Mac", style = SidType.heading)
        Text("On your Mac, open Sofie, choose Add a phone, and scan the code it shows.", style = SidType.body)
        Spacer(Modifier.height(4.dp))
        if (!typing) {
            LimeButton("Scan the code", {
                problem = null
                a.scan { raw ->
                    problem = when {
                        raw == null -> null
                        raw.isEmpty() -> "The camera couldn't open. Paste the link instead."
                        else -> a.link(raw)
                    }
                }
            }, Modifier.fillMaxWidth())
            TextButton(onClick = { typing = true; problem = null }) { Text("Paste the link instead", color = Royal) }
        } else {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Link from Sofie on your Mac") }, shape = RoundedCornerShape(18.dp))
            Spacer(Modifier.height(8.dp))
            LimeButton("Connect", { problem = a.link(text) }, Modifier.fillMaxWidth())
        }
        problem?.let { Text(it, style = SidType.strong.copy(color = Dot)) }
    }
}
