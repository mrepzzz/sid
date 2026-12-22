package com.sidcon.sid.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF0B0F14)
val Navy = Color(0xFF0B1A5C)
val Royal = Color(0xFF2F5BFF)
val Lime = Color(0xFFD4F53C)
val Dot = Color(0xFFBE0A6E)
val Paper = Color(0xFFECEFFF)
val Muted = Color(0xFF4A5170)

@Composable
fun Wordmark() {
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics { contentDescription = "SID" }) {
        Text("sid", style = TextStyle(fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, color = Ink, letterSpacing = (-2.5).sp))
        Box(Modifier.padding(start = 2.dp, bottom = 11.dp).size(7.dp).background(Dot))
    }
}

@Composable
fun LimeButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Ink),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

/** The SID character: stacked pills with a face, as on the app icon. */
@Composable
fun Sid(modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = "Sid" }) {
        val k = size.minDimension / 840f
        fun o(x: Float, y: Float) = Offset((x - 92f) * k, (y - 140f) * k)
        fun pill(x: Float, y: Float, w: Float, h: Float, r: Float, c: Color) =
            drawRoundRect(c, o(x, y), Size(w * k, h * k), CornerRadius(r * k))
        pill(190f, 232f, 644f, 230f, 115f, Ink)
        pill(190f, 346f, 644f, 230f, 115f, Navy)
        pill(190f, 460f, 644f, 332f, 150f, Royal)
        for (x in listOf(412f, 612f)) drawCircle(Color.White, 62f * k, o(x, 612f))
        drawCircle(Ink, 34f * k, o(420f, 622f))
        drawCircle(Ink, 34f * k, o(604f, 622f))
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
