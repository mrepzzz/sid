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
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.style.TextAlign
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
import com.sidcon.sid.common.Logo
import com.sidcon.sid.common.Pill
import com.sidcon.sid.common.PillRow
import com.sidcon.sid.common.PillStack
import com.sidcon.sid.common.SidTheme
import com.sidcon.sid.common.SidType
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
    SidTheme {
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

private val title = SidType.display
private val body = SidType.body

@Composable
private fun Locked(noLock: Boolean, actions: Actions) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Sid(Modifier.size(170.dp))
        Spacer(Modifier.height(18.dp))
        Wordmark(delayMs = 820)
        Text("Parent keys", style = SidType.lead)
        Spacer(Modifier.height(32.dp))
        if (noLock) {
            Text(
                "Set a screen lock on this phone first, so your children can't open this app.",
                style = SidType.strong,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            LimeButton("Open security settings", actions.openSecurity)
        } else {
            LimeButton("Unlock", actions.unlock, Modifier.widthIn(min = 200.dp))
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
        Logo("Parent keys")
        Spacer(Modifier.height(28.dp))
        screen.problem?.let {
            Text(it, style = body.copy(color = Dot))
            Spacer(Modifier.height(16.dp))
        }
        if (screen.computers.isEmpty()) {
            Text("Add your child's computer", style = title)
            Spacer(Modifier.height(8.dp))
            Text("This app shows the key SID asks for whenever something changes. It's a new key every 30 seconds.", style = body)
        } else {
            val colors = listOf(Ink, Navy, Royal)
            val n = screen.computers.size
            PillStack(screen.computers.withIndex().toList()) { (i, c), tucked ->
                val unix = now / 1000
                val left = Totp.secondsLeft(unix)
                val code = Totp.code(c.secret, unix)
                // The newest is the royal pill on top, as on the computer.
                Pill(
                    colors[(colors.size - n + i).mod(colors.size)],
                    tucked,
                    Modifier.combinedClickable(onClick = {}, onLongClick = { removing = c }, onLongClickLabel = "Remove"),
                ) {
                    PillRow(c.name, "${left}s")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        code.substring(0, 3) + " " + code.substring(3),
                        style = SidType.digits,
                        modifier = Modifier.semantics { contentDescription = code.toList().joinToString(" ") },
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(5.dp).background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth(left / 30f).height(5.dp).background(Lime, RoundedCornerShape(3.dp)))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            if (screen.justAdded) {
                Text("Type this key into SID on the computer to finish setting up.", style = SidType.strong)
            } else {
                Text("Press and hold a computer to remove it.", style = SidType.small)
            }
        }
        Spacer(Modifier.height(28.dp))
        LimeButton("Add a computer", add)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(48.dp))
        Text("Version $version\nDeveloped by 2GS Development", style = SidType.small)
    }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = Paper,
            title = { Text("Remove ${c.name}?") },
            text = { Text("Its key won't be on this phone anymore. To change SID on that computer, you'd have to reset its key there.") },
            confirmButton = { TextButton(onClick = { actions.remove(c); removing = null }) { Text("Remove", color = Dot) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep", color = Ink) } },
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
        Text("On the computer or phone, open SID and choose Set up. It shows a QR code.", style = body)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            label = { Text("Name") },
            placeholder = { Text("Kids' Mac") },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = fieldColors(),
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
                shape = RoundedCornerShape(18.dp),
                colors = fieldColors(),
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

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Color.White,
    unfocusedContainerColor = Color.White,
    focusedBorderColor = Royal,
    unfocusedBorderColor = Color.Transparent,
    focusedLabelColor = Royal,
)
