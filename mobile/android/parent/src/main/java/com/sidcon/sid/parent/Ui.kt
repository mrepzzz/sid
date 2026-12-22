package com.sidcon.sid.parent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidcon.sid.common.Dot
import com.sidcon.sid.common.Ink
import com.sidcon.sid.common.LimeButton
import com.sidcon.sid.common.Lime
import com.sidcon.sid.common.Muted
import com.sidcon.sid.common.Navy
import com.sidcon.sid.common.Pairing
import com.sidcon.sid.common.PairingCode
import com.sidcon.sid.common.Paper
import com.sidcon.sid.common.Royal
import com.sidcon.sid.common.Sid
import com.sidcon.sid.common.Totp
import com.sidcon.sid.common.Wordmark
import kotlinx.coroutines.delay

data class Screen(
    val unlocked: Boolean = false,
    val noLock: Boolean = false,
    val computers: List<Computer> = emptyList(),
    val justAdded: Boolean = false,
    val problem: String? = null,
)

class Actions(
    val unlock: () -> Unit,
    val openSecurity: () -> Unit,
    val scan: ((String?) -> Unit) -> Unit,
    val add: (String, ByteArray) -> Unit,
    val remove: (Computer) -> Unit,
)

@Composable
fun SidApp(screen: Screen, version: String, actions: Actions) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Royal, onPrimary = Color.White, background = Paper, surface = Color.White)) {
        Box(Modifier.fillMaxSize().background(Paper).systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 520.dp).fillMaxSize()) {
                var adding by remember { mutableStateOf(false) }
                BackHandler(enabled = adding) { adding = false }
                when {
                    !screen.unlocked -> Locked(screen.noLock, actions)
                    adding -> Add(actions, done = { adding = false })
                    else -> Home(screen, version, actions, add = { adding = true })
                }
            }
        }
    }
}

private val pillShape = RoundedCornerShape(36.dp)
private val title = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Ink, letterSpacing = (-0.5).sp)
private val body = TextStyle(fontSize = 16.sp, color = Muted, lineHeight = 23.sp)

@Composable
private fun Locked(noLock: Boolean, actions: Actions) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Sid(Modifier.size(150.dp))
        Spacer(Modifier.height(20.dp))
        Wordmark()
        Text("Parent keys", style = body.copy(fontWeight = FontWeight.SemiBold, color = Navy))
        Spacer(Modifier.height(28.dp))
        if (noLock) {
            Text(
                "Set a screen lock on this phone first, so your children can't open this app.",
                style = body.copy(color = Ink),
            )
            Spacer(Modifier.height(20.dp))
            LimeButton("Open security settings", actions.openSecurity)
        } else {
            LimeButton("Unlock", actions.unlock)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Home(screen: Screen, version: String, actions: Actions, add: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }
    var removing by remember { mutableStateOf<Computer?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp)) {
        Wordmark()
        Text("Parent keys", style = body.copy(fontWeight = FontWeight.SemiBold, color = Navy))
        Spacer(Modifier.height(24.dp))
        screen.problem?.let {
            Text(it, style = body.copy(color = Dot))
            Spacer(Modifier.height(16.dp))
        }
        if (screen.computers.isEmpty()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Sid(Modifier.size(140.dp)) }
            Spacer(Modifier.height(16.dp))
            Text("Add your child's computer", style = title)
            Spacer(Modifier.height(6.dp))
            Text("This app shows the key SID asks for whenever something changes. It's a new key every 30 seconds.", style = body)
        } else {
            val colors = listOf(Royal, Navy, Ink)
            screen.computers.forEachIndexed { i, c ->
                val unix = now / 1000
                val left = Totp.secondsLeft(unix)
                val code = Totp.code(c.secret, unix)
                Surface(
                    shape = pillShape,
                    color = colors[i % colors.size],
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .combinedClickable(onClick = {}, onLongClick = { removing = c }, onLongClickLabel = "Remove"),
                ) {
                    Column(Modifier.padding(horizontal = 26.dp, vertical = 20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("${left}s", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
                        }
                        Text(
                            code.substring(0, 3) + " " + code.substring(3),
                            color = Color.White,
                            style = TextStyle(fontSize = 46.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = 1.sp),
                            modifier = Modifier.semantics { contentDescription = code.toList().joinToString(" ") },
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(2.dp))) {
                            Box(Modifier.fillMaxWidth(left / 30f).height(4.dp).background(Lime, RoundedCornerShape(2.dp)))
                        }
                    }
                }
            }
            if (screen.justAdded) {
                Text("Type this key into SID on the computer to finish setting up.", style = body.copy(color = Ink))
            } else {
                Text("Press and hold a computer to remove it.", style = body.copy(fontSize = 14.sp))
            }
        }
        Spacer(Modifier.height(24.dp))
        LimeButton("Add a computer", add)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(40.dp))
        Text("Version $version\nDeveloped by 2GS Development", style = body.copy(fontSize = 13.sp, lineHeight = 18.sp))
    }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${c.name}?") },
            text = { Text("Its key won't be on this phone anymore. To change SID on that computer, you'd have to reset its key there.") },
            confirmButton = { TextButton(onClick = { actions.remove(c); removing = null }) { Text("Remove", color = Dot) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Add(actions: Actions, done: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    fun use(text: String) {
        when (val p = PairingCode.parse(text)) {
            is Pairing.Key -> {
                actions.add(name.trim().ifEmpty { "Computer" }, p.secret)
                done()
            }
            is Pairing.Problem -> problem = p.message
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp)) {
        Text("Add a computer", style = title)
        Spacer(Modifier.height(8.dp))
        Text("On the computer, open SID and choose Set up. It shows a QR code.", style = body)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            label = { Text("Name") },
            placeholder = { Text("Kids' Mac") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
        if (!typing) {
            LimeButton("Scan the QR code", {
                problem = null
                actions.scan { raw ->
                    when {
                        raw == null -> Unit
                        raw.isEmpty() -> problem = "The camera couldn't open. Type the key instead."
                        else -> use(raw)
                    }
                }
            }, Modifier.fillMaxWidth())
            TextButton(onClick = { typing = true; problem = null }) { Text("Type the key instead", color = Royal) }
        } else {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text("Key") },
                supportingText = { Text("The letters and numbers under SID's QR code") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            LimeButton("Add", { use(key) }, Modifier.fillMaxWidth())
        }
        problem?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = body.copy(color = Dot))
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = done) { Text("Cancel", color = Muted) }
    }
}
