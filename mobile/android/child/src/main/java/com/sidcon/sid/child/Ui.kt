package com.sidcon.sid.child

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.sidcon.sid.common.Base32
import com.sidcon.sid.common.Dot
import com.sidcon.sid.common.Ink
import com.sidcon.sid.common.Lime
import com.sidcon.sid.common.LimeButton
import com.sidcon.sid.common.Muted
import com.sidcon.sid.common.Navy
import com.sidcon.sid.common.PairingCode
import com.sidcon.sid.common.Paper
import com.sidcon.sid.common.Royal
import com.sidcon.sid.common.Sid
import com.sidcon.sid.common.Card
import com.sidcon.sid.common.Logo
import com.sidcon.sid.common.Pill
import com.sidcon.sid.common.PillRow
import com.sidcon.sid.common.PillStack
import com.sidcon.sid.common.SidTheme
import com.sidcon.sid.common.SidType

class ChildActions(
    val key: (String) -> String?,
    val pair: (String) -> String?,
    val save: (Config) -> Unit,
    val lock: () -> Unit,
    val remove: (String) -> String?,
    val openUsage: () -> Unit,
    val touch: () -> Boolean,
    val makeRemote: (String) -> String?,
    val stopRemote: () -> Unit,
    val copy: (String) -> Unit,
)

private val title = SidType.display
private val body = SidType.body

@Composable
fun SidChild(v: View, version: String, a: ChildActions) {
    SidTheme {
        Box(Modifier.fillMaxSize().background(Paper).systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
            ) {
                Logo("Parental Control for Android")
                Spacer(Modifier.height(28.dp))
                when {
                    !v.owner -> Setup()
                    !v.paired -> Pair(v.pairing!!, a)
                    v.unlocked -> Parent(v, a)
                    else -> Child(v, a)
                }
                Spacer(Modifier.height(48.dp))
                Text("Version $version\nDeveloped by 2GS Development", style = SidType.small)
            }
        }
    }
}

@Composable
private fun Setup() {
    Text("Make SID this phone's manager", style = title)
    Spacer(Modifier.height(8.dp))
    Text(
        "SID has to manage the phone, so your child can't turn it off in Settings. Android allows that only on a phone that was just reset.",
        style = body,
    )
    Spacer(Modifier.height(16.dp))
    listOf(
        "Back up anything you want to keep, then reset the phone (Settings, System, Reset options, Erase all data).",
        "Set the phone up without adding a Google account. You can add one after step 4.",
        "Turn on USB debugging (Settings, About phone, tap Build number 7 times, then Developer options).",
        "Install SID, connect the phone to a computer and run:",
    ).forEachIndexed { i, s ->
        Row(Modifier.padding(bottom = 10.dp)) {
            Text("${i + 1}", style = SidType.strong.copy(color = Royal), modifier = Modifier.width(26.dp))
            Text(s, style = body.copy(color = Ink))
        }
    }
    SelectionContainer {
        Text(
            "adb shell dpm set-device-owner com.sidcon.sid.child/.Admin",
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = Color.White),
            modifier = Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(16.dp)).padding(16.dp),
        )
    }
    Spacer(Modifier.height(10.dp))
    Text("SID turns USB debugging off again once it's in charge.", style = body)
}

@Composable
private fun Pair(secret: ByteArray, a: ChildActions) {
    var code by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val qr = remember(secret) { qr(PairingCode.link(secret, "Phone")) }
    Text("Pair your phone", style = title)
    Spacer(Modifier.height(8.dp))
    Text("In SID Parent on your own phone, choose Add a computer and scan this code. Only you should see it.", style = body)
    Spacer(Modifier.height(16.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(qr.asImageBitmap(), contentDescription = "Pairing QR code", modifier = Modifier.size(248.dp).background(Color.White, RoundedCornerShape(28.dp)).padding(16.dp))
    }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        Text(
            Base32.encode(secret).chunked(4).joinToString(" "),
            style = SidType.code.copy(textAlign = TextAlign.Center),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(16.dp))
    KeyField(code, { code = it }, "Key from SID Parent")
    Spacer(Modifier.height(12.dp))
    LimeButton("Pair", { problem = a.pair(code); code = "" }, Modifier.fillMaxWidth())
    problem?.let { Problem(it) }
}

@Composable
private fun Child(v: View, a: ChildActions) {
    var asking by remember { mutableStateOf(false) }
    val closedByRules = v.config.rules.keys.filter { it in v.closed }
    if (closedByRules.isNotEmpty() || Rules.inBedtime(v.config.bedtime, nowMinute())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Some apps are closed for now", style = title)
                Spacer(Modifier.height(6.dp))
                Text("You need your parent's approval to use them.", style = body)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    Pills(v)
    if (!v.usage) {
        Spacer(Modifier.height(12.dp))
        Text("Apps with a time limit stay closed until your parent lets SID count screen time.", style = body)
    }
    Spacer(Modifier.height(24.dp))
    LimeButton("Unlock to change", { asking = true })
    if (asking) {
        KeyDialog("Enter the key from SID Parent", "Unlock", onDone = { asking = false }, check = a.key)
    }
}

private data class Item(val color: Color, val name: String, val status: String, val onClick: (() -> Unit)? = null)

@Composable
private fun Pills(v: View, items: List<Item> = rules(v)) {
    PillStack(items) { it, tucked ->
        Pill(it.color, tucked, onClick = it.onClick) { PillRow(it.name, it.status) }
    }
}

private fun rules(v: View): List<Item> {
    val b = v.config.bedtime
    val named = v.apps.associateBy { it.pkg }
    val apps = v.config.rules.entries.sortedBy { named[it.key]?.name?.lowercase() ?: it.key }.mapNotNull { (pkg, r) ->
        val name = named[pkg]?.name ?: pkg
        when (r.mode) {
            Mode.BLOCK -> Item(Ink, name, "Blocked")
            Mode.LIMIT -> {
                val left = Rules.leftMs(r, v.used[pkg] ?: 0) / 60_000
                Item(Royal, name, if (!v.usage) "Waiting for your parent" else if (left <= 0) "Time's up" else "${Rules.duration(left)} left")
            }
            Mode.ALLOW -> null
        }
    }
    // Blocked apps first, then limits, with bedtime on top like the computer's stack.
    return apps.sortedBy { it.color != Ink } + Item(Navy, "Bedtime", if (b.on) "${Rules.clock(b.from)} to ${Rules.clock(b.until)}" else "Off")
}

@Composable
private fun Parent(v: View, a: ChildActions) {
    var editing by remember { mutableStateOf<App?>(null) }
    var bedtime by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val c = v.config
    Text("Changing SID", style = title)
    Text("Locks again after 5 minutes, or when you leave SID.", style = body)
    Spacer(Modifier.height(16.dp))
    if (!v.usage) {
        Card {
            Text("Let SID count screen time", style = SidType.strong)
            Text("Turn on usage access for SID. Until then, apps with a time limit stay closed.", style = body)
            Spacer(Modifier.height(12.dp))
            LimeButton("Open usage access", a.openUsage)
        }
        Spacer(Modifier.height(16.dp))
    }
    val b = c.bedtime
    val open = System.currentTimeMillis() < c.installsUntil
    PillStack(listOf(0, 1)) { which, tucked ->
        if (which == 0) {
            Pill(Ink, tucked) {
                PillRow("Installing apps", "") {
                    Switch(
                        checked = !c.blockInstalls,
                        onCheckedChange = { a.save(c.copy(blockInstalls = !it)) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Lime, checkedThumbColor = Ink, uncheckedTrackColor = Color.White.copy(alpha = 0.15f)),
                    )
                }
                Text(
                    when {
                        open -> "Open for a few minutes, so you can install or update an app."
                        c.blockInstalls -> "Your child can't add apps."
                        else -> "Your child can add apps from Google Play."
                    },
                    style = SidType.pillStatus,
                )
                if (!open) {
                    TextButton(onClick = { a.save(c.copy(installsUntil = System.currentTimeMillis() + 10 * 60_000L)) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text("Allow any install for 10 minutes", color = Lime)
                    }
                }
            }
        } else {
            Pill(Navy, tucked, onClick = { if (a.touch()) bedtime = true }, onClickLabel = "Change bedtime") {
                PillRow("Bedtime", if (b.on) "${Rules.clock(b.from)} to ${Rules.clock(b.until)}" else "Off")
            }
        }
    }
    Spacer(Modifier.height(28.dp))
    Text("Apps", style = SidType.heading)
    Spacer(Modifier.height(8.dp))
    Card(Modifier.padding(0.dp)) {
    v.apps.forEach { app ->
        val r = c.rules[app.pkg]
        val status = when (r?.mode) {
            Mode.BLOCK -> "Blocked"
            Mode.LIMIT -> "${Rules.duration(r.minutes.toLong())} a day"
            else -> "Allowed"
        }
        Row(
            Modifier.fillMaxWidth().clickable { if (a.touch()) editing = app }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(app.name, style = SidType.strong.copy(fontFamily = SidType.body.fontFamily), modifier = Modifier.weight(1f))
            Text(status, style = SidType.small.copy(color = if (r == null || r.mode == Mode.ALLOW) Muted else Royal))
        }
    }
    }
    Spacer(Modifier.height(28.dp))
    Remote(v, a)
    Spacer(Modifier.height(20.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LimeButton("Lock", a.lock)
        TextButton(onClick = { removing = true }) { Text("Remove SID", color = Dot) }
    }

    editing?.let { app ->
        val choices = listOf(
            "Allowed" to null,
            "30 min a day" to Rule(Mode.LIMIT, 30),
            "1 hr a day" to Rule(Mode.LIMIT, 60),
            "1 hr 30 min a day" to Rule(Mode.LIMIT, 90),
            "2 hr a day" to Rule(Mode.LIMIT, 120),
            "3 hr a day" to Rule(Mode.LIMIT, 180),
            "Blocked" to Rule(Mode.BLOCK),
        )
        val current = c.rules[app.pkg]?.takeIf { it.mode != Mode.ALLOW }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = Paper,
            title = { Text(app.name) },
            text = {
                Column {
                    choices.forEach { (label, rule) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = rule == current, role = Role.RadioButton) {
                                val rules = if (rule == null) c.rules - app.pkg else c.rules + (app.pkg to rule)
                                a.save(c.copy(rules = rules))
                                editing = null
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = rule == current, onClick = null)
                            Spacer(Modifier.width(10.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editing = null }) { Text("Done") } },
        )
    }

    if (bedtime) {
        var on by remember { mutableStateOf(b.on) }
        var from by remember { mutableStateOf(b.from) }
        var until by remember { mutableStateOf(b.until) }
        AlertDialog(
            onDismissRequest = { bedtime = false },
            containerColor = Paper,
            title = { Text("Bedtime") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Every day", modifier = Modifier.weight(1f))
                        Switch(checked = on, onCheckedChange = { on = it })
                    }
                    Text("Only calls, messages and SID work at bedtime.", style = body.copy(fontSize = 14.sp))
                    Stepper("Starts", from) { from = it }
                    Stepper("Ends", until) { until = it }
                }
            },
            confirmButton = {
                TextButton(onClick = { a.save(c.copy(bedtime = Bedtime(on, from, until))); bedtime = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { bedtime = false }) { Text("Cancel") } },
        )
    }

    if (removing) {
        KeyDialog(
            "Remove SID from this phone? All its limits end. Enter a new key from SID Parent.",
            "Remove SID",
            onDone = { removing = false },
            check = a.remove,
        )
    }
}

@Composable
private fun Stepper(label: String, minutes: Int, set: (Int) -> Unit) {
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        TextButton(onClick = { set((minutes + 24 * 60 - 30) % (24 * 60)) }) { Text("−", fontSize = 20.sp) }
        Text(Rules.clock(minutes), modifier = Modifier.width(92.dp), style = SidType.strong.copy(fontFeatureSettings = "tnum", textAlign = TextAlign.Center))
        TextButton(onClick = { set((minutes + 30) % (24 * 60)) }) { Text("+", fontSize = 20.sp) }
    }
}

@Composable
private fun KeyField(value: String, set: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = { set(it.filter(Char::isDigit).take(6)) },
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedBorderColor = Royal,
            unfocusedBorderColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun KeyDialog(message: String, action: String, onDone: () -> Unit, check: (String) -> String?) {
    var code by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = Paper,
        text = {
            Column {
                Text(message)
                Spacer(Modifier.height(12.dp))
                KeyField(code, { code = it }, "Key")
                problem?.let { Problem(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                problem = check(code)
                code = ""
                if (problem == null) onDone()
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

@Composable
private fun Problem(text: String) {
    Spacer(Modifier.height(10.dp))
    Text(text, style = body.copy(color = Dot))
}

private fun nowMinute(): Int = java.time.LocalTime.now().let { it.hour * 60 + it.minute }

private fun qr(text: String): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 512, 512)
    val px = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) 0xFF0B0F14.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
}

/** Remote control from SID on the parent's computer, through a relay. */
@Composable
private fun Remote(v: View, a: ChildActions) {
    var relay by remember { mutableStateOf(v.relay) }
    var problem by remember { mutableStateOf<String?>(null) }
    var showing by remember { mutableStateOf(false) }
    Text("Control from a computer", style = SidType.heading)
    Spacer(Modifier.height(8.dp))
    Card {
        if (v.remote == null) {
            Text("Change this phone's rules from SID on your Mac or PC, from anywhere. Changes go through a relay, sealed so only your computer and this phone can read them.", style = body)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = relay,
                onValueChange = { relay = it.trim() },
                label = { Text("Relay address") },
                placeholder = { Text("https://sid-relay.example.workers.dev") },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            LimeButton("Turn on", { problem = a.makeRemote(relay) })
        } else {
            Text("On. In SID on your computer, unlock it, choose Phones, then Add a phone, and paste this link.", style = body)
            Spacer(Modifier.height(10.dp))
            if (showing) {
                SelectionContainer { Text(v.remote, style = SidType.code.copy(color = Ink)) }
            } else {
                Text("The link is hidden. It works like a key, so keep it private.", style = SidType.small)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (a.touch()) showing = !showing }) { Text(if (showing) "Hide link" else "Show link", color = Royal) }
                TextButton(onClick = { if (a.touch()) a.copy(v.remote) }) { Text("Copy", color = Royal) }
                TextButton(onClick = a.stopRemote) { Text("Turn off", color = Dot) }
            }
            Text(
                v.remoteProblem ?: if (v.remoteSent > 0) "Last checked in with the relay at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(v.remoteSent))}." else "Connecting to the relay…",
                style = SidType.small.copy(color = if (v.remoteProblem != null) Dot else Muted),
            )
        }
        problem?.let { Problem(it) }
    }
}
