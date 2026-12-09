package com.v2ray.ang.ui.mobile.main.component

import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.compose.SbsPalettes
import com.v2ray.ang.ui.mobile.compose.ThemeManager
import com.v2ray.ang.ui.mobile.main.MainAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val SbsGreen = Color(0xFF1FBF5B)
private val SbsRed = Color(0xFFE53935)

private fun dayKey(offsetDays: Int): String {
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_YEAR, -offsetDays)
    return "sbs_usage_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.time)
}

private fun addUsage(bytes: Long) {
    if (bytes <= 0L) return
    val key = dayKey(0)
    MmkvManager.encodeSettings(key, MmkvManager.decodeSettingsLong(key, 0L) + bytes)
}

private fun usageDays(days: Int): Long {
    var total = 0L
    for (i in 0 until days) total += MmkvManager.decodeSettingsLong(dayKey(i), 0L)
    return total
}

private fun usageMonth(): Long = usageDays(Calendar.getInstance().get(Calendar.DAY_OF_MONTH))

private object SbsSession {
    var startMs: Long
        get() = MmkvManager.decodeSettingsLong("sbs_session_start", 0L)
        set(v) { MmkvManager.encodeSettings("sbs_session_start", v) }
    var baseTx: Long
        get() = MmkvManager.decodeSettingsLong("sbs_session_tx", 0L)
        set(v) { MmkvManager.encodeSettings("sbs_session_tx", v) }
    var baseRx: Long
        get() = MmkvManager.decodeSettingsLong("sbs_session_rx", 0L)
        set(v) { MmkvManager.encodeSettings("sbs_session_rx", v) }
}

private fun fmt(v: Double): String = String.format(Locale.US, "%.1f", v).replace('.', ',')

private fun formatBytes(bytes: Long): String {
    val kb = bytes / 1024.0
    return when {
        kb >= 1024.0 * 1024.0 -> fmt(kb / (1024.0 * 1024.0)) + " Go"
        kb >= 1024.0 -> fmt(kb / 1024.0) + " Mo"
        else -> fmt(kb) + " Ko"
    }
}

private fun formatRate(bytesPerSec: Long): String = fmt(bytesPerSec / 1024.0) + " Ko/s"

private fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
}

private fun networkType(context: Context): String = try {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    var result = "Aucun"
    for (n in cm.allNetworks) {
        val caps = cm.getNetworkCapabilities(n) ?: continue
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) { result = "Wi-Fi"; break }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) { result = "Données mobiles"; break }
    }
    result
} catch (e: Exception) { "Inconnu" }

private fun operatorName(context: Context): String = try {
    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    tm.networkOperatorName.let { n ->
        if (n.isBlank()) "Inconnu" else if (n.contains("telecel", ignoreCase = true)) "ORANGE" else n
    }
} catch (e: Exception) { "Inconnu" }

private fun countryCode(context: Context): String = try {
    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    tm.networkCountryIso.uppercase().ifBlank { "--" }
} catch (e: Exception) { "--" }

private suspend fun tcpLatency(host: String, port: Int): Long = withContext(Dispatchers.IO) {
    try {
        val socket = Socket()
        val start = SystemClock.elapsedRealtime()
        socket.connect(InetSocketAddress(host, port), 3000)
        val elapsed = SystemClock.elapsedRealtime() - start
        socket.close()
        elapsed
    } catch (e: Exception) { -1L }
}

private fun expKey(guid: String?) = "sbs_exp_" + (guid ?: "all")

private fun fmtDate(ms: Long): String =
    SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(java.util.Date(ms))

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) { content() }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text("$label :", color = scheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
        Text(value, color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Stat(title: String, value: String, sub: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainer)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(title, color = scheme.onSurfaceVariant, fontSize = 11.sp)
        Text(value, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(sub, color = SbsGreen, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun BigButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
}


private fun localIp(running: Boolean): String {
  return try {
    var best = ""
    val ifs = java.net.NetworkInterface.getNetworkInterfaces()
    while (ifs != null && ifs.hasMoreElements()) {
        val ni = ifs.nextElement()
        if (!ni.isUp || ni.isLoopback) continue
        val isTun = ni.name.startsWith("tun")
        if (running != isTun && running) continue
        val addrs = ni.inetAddresses
        while (addrs.hasMoreElements()) {
            val a = addrs.nextElement()
            if (a is java.net.Inet4Address && !a.isLoopbackAddress) {
                if (isTun == running) return a.hostAddress ?: ""
                if (best.isEmpty()) best = a.hostAddress ?: ""
            }
        }
    }
    best
  } catch (e: Exception) { "" }
}

private suspend fun publicIp(): String = withContext(Dispatchers.IO) {
    try {
        val c = java.net.URL("https://api.ipify.org").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 5000
        val r = c.inputStream.bufferedReader().readText().trim()
        c.disconnect()
        if (r.length in 7..45) r else ""
    } catch (e: Exception) { "" }
}

private fun formatRemaining(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val d = total / 86400
    val h = (total % 86400) / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    val hms = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    return if (d > 0) "${d}j $hms" else hms
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainer)
            .padding(end = 14.dp)
    ) {
        Box(Modifier.width(5.dp).height(76.dp).background(scheme.primary))
        Column(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp).weight(1f)) {
            Text(title, color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SbsSubscriptionDialog(
    name: String, expMs: Long, tick: Long, usageMonthBytes: Long,
    onAddTime: () -> Unit, onDismiss: () -> Unit
) {
    val rem = if (expMs > 0L) expMs + 86400000L - tick else 0L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Abonnement") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoRow("Compte", name)
                InfoRow("Expire le", if (expMs > 0L) fmtDate(expMs) else "non définie")
                InfoRow("Temps restant", if (expMs <= 0L) "—" else if (rem <= 0L) "expiré" else formatRemaining(rem))
                InfoRow("Consommé ce mois", formatBytes(usageMonthBytes))
            }
        },
        confirmButton = { Button(onClick = onAddTime) { Text("Ajouter du temps") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } }
    )
}

@Composable
private fun SbsResellerDialog(accountName: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var wa by remember { mutableStateOf(MmkvManager.decodeSettingsString("sbs_reseller_wa", "") ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Espace revendeur") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Numéro WhatsApp de ton revendeur (avec l'indicatif, ex. 22670000000) :", fontSize = 13.sp)
                OutlinedTextField(
                    value = wa, onValueChange = { wa = it.filter { c -> c.isDigit() } },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("22670000000") }
                )
                Text("Le message de renouvellement contient le nom de ton compte.", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = {
                MmkvManager.encodeSettings("sbs_reseller_wa", wa)
                if (wa.length >= 8) {
                    try {
                        val msg = "Bonjour, je veux renouveler mon compte SBS TUNNEL : $accountName"
                        val uri = android.net.Uri.parse("https://wa.me/$wa?text=" + android.net.Uri.encode(msg))
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) { }
                }
                onDismiss()
            }) { Text("Écrire au revendeur") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } }
    )
}

/**
 * SBS TUNEL home (cards layout): header, IP card, network card, round connect button,
 * status + speed + totals, remaining time card, usage, theme.
 */
@Composable
fun SbsHome(
    isRunning: Boolean,
    selectedGuid: String?,
    onToggle: () -> Unit,
    onImport: () -> Unit,
    onAccounts: () -> Unit,
    onExpiry: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var upRate by remember { mutableLongStateOf(0L) }
    var downRate by remember { mutableLongStateOf(0L) }
    var sentTotal by remember { mutableLongStateOf(0L) }
    var recvTotal by remember { mutableLongStateOf(0L) }
    var netType by remember { mutableStateOf("") }
    var usageToday by remember { mutableLongStateOf(usageDays(1)) }
    var usageWeek by remember { mutableLongStateOf(usageDays(7)) }
    var usageMonthTotal by remember { mutableLongStateOf(usageMonth()) }
    var latency by remember { mutableLongStateOf(-2L) }
    var showMenu by remember { mutableStateOf(false) }
    var showSub by remember { mutableStateOf(false) }
    var showReseller by remember { mutableStateOf(false) }
    var ipLocal by remember { mutableStateOf("") }
    var ipVpn by remember { mutableStateOf("") }
    val paletteIndex by ThemeManager.sbsPalette.collectAsState()
    val profile = remember(selectedGuid) { selectedGuid?.let { MmkvManager.decodeServerConfig(it) } }

    LaunchedEffect(Unit) {
        while (true) { delay(1000); tick = System.currentTimeMillis() }
    }

    LaunchedEffect(isRunning) {
        netType = networkType(context)
        ipLocal = localIp(isRunning)
        ipVpn = ""
        if (isRunning) {
            delay(2500)
            ipLocal = localIp(true)
            var tries = 0
            while (ipVpn.isEmpty() && tries < 4) {
                ipVpn = publicIp()
                tries++
                if (ipVpn.isEmpty()) delay(2500)
            }
        }
    }

    LaunchedEffect(isRunning) {
        if (!isRunning) {
            delay(2500)
            SbsSession.startMs = 0L
            upRate = 0L; downRate = 0L; sentTotal = 0L; recvTotal = 0L
            now = System.currentTimeMillis()
            return@LaunchedEffect
        }
        val uid = Process.myUid()
        var lastTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
        var lastRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
        if (SbsSession.startMs == 0L) {
            SbsSession.startMs = System.currentTimeMillis()
            SbsSession.baseTx = lastTx
            SbsSession.baseRx = lastRx
        }
        while (true) {
            delay(1000)
            val tx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
            val rx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            upRate = (tx - lastTx).coerceAtLeast(0L)
            downRate = (rx - lastRx).coerceAtLeast(0L)
            addUsage(upRate + downRate)
            usageToday = usageDays(1)
            usageWeek = usageDays(7)
            usageMonthTotal = usageMonth()
            lastTx = tx
            lastRx = rx
            sentTotal = (tx - SbsSession.baseTx).coerceAtLeast(0L)
            recvTotal = (rx - SbsSession.baseRx).coerceAtLeast(0L)
            now = System.currentTimeMillis()
        }
    }

    LaunchedEffect(selectedGuid) {
        val host = profile?.server
        val port = profile?.serverPort?.toIntOrNull()
        if (host.isNullOrBlank() || port == null) { latency = -2L; return@LaunchedEffect }
        while (true) {
            latency = tcpLatency(host, port)
            delay(10000)
        }
    }

    val accent = if (isRunning) SbsGreen else SbsRed
    val sessionStart = SbsSession.startMs
    val duration = if (isRunning && sessionStart > 0L) now - sessionStart else 0L
    val accountName = profile?.remarks?.ifBlank { "(sans nom)" } ?: "Aucun compte"
    val expMs = MmkvManager.decodeSettingsLong(expKey(selectedGuid), 0L)
    val remaining = if (expMs > 0L) expMs + 86400000L - tick else 0L

    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text("Menu") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigButton("A · Importer / Coller", Modifier.fillMaxWidth()) { showMenu = false; onImport() }
                    BigButton("B · Mes comptes", Modifier.fillMaxWidth()) { showMenu = false; onAccounts() }
                    OutlinedButton(onClick = { showMenu = false; showSub = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Abonnement")
                    }
                    OutlinedButton(onClick = { showMenu = false; showReseller = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Espace revendeur")
                    }
                    OutlinedButton(onClick = { showMenu = false; onSettings() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Réglages de l'application")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMenu = false }) { Text("Fermer") } }
        )
    }
    if (showSub) {
        SbsSubscriptionDialog(accountName, expMs, tick, usageMonthTotal,
            onAddTime = { showSub = false; onExpiry() }, onDismiss = { showSub = false })
    }
    if (showReseller) SbsResellerDialog(accountName) { showReseller = false }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(com.v2ray.ang.R.drawable.sbs_logo),
                contentDescription = null,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
            )
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text("SBS TUNNEL", color = scheme.onSurface, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text("Rapide · Fiable · Sécurisé", color = scheme.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(scheme.primary).clickable { showMenu = true },
                contentAlignment = Alignment.Center
            ) { Text("☰", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        }

        Spacer(Modifier.height(12.dp))
        Section("IP LOCALE") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ipLocal.ifBlank { "—" }, color = if (isRunning) SbsGreen else scheme.onSurface,
                    fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f)
                )
                Text(if (isRunning) "🛡" else "⚠", fontSize = 22.sp)
            }
            Text(
                "IP du VPN : " + (if (!isRunning) "—" else ipVpn.ifBlank { "recherche…" }),
                color = scheme.onSurfaceVariant, fontSize = 12.sp
            )
        }

        Spacer(Modifier.height(10.dp))
        Section("RÉSEAU") {
            Text(operatorName(context), color = scheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                "$netType · ${countryCode(context)} · " + (profile?.configType?.name ?: "—"),
                color = scheme.onSurfaceVariant, fontSize = 12.sp
            )
            if (profile != null) {
                val latencyText = when {
                    latency >= 0 -> "$latency ms"
                    latency == -1L -> "injoignable"
                    else -> "—"
                }
                Text("Serveur : $accountName · $latencyText",
                    color = if (latency >= 0) SbsGreen else SbsRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(16.dp))
        Box(Modifier.size(176.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(176.dp).border(3.dp, accent.copy(alpha = 0.55f), CircleShape))
            Box(
                modifier = Modifier
                    .size(142.dp)
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(accent, accent.copy(alpha = 0.7f))))
                    .border(4.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                    .clickable {
                        if (isRunning) onToggle()
                        else scope.launch {
                            val h = profile?.server
                            val pt = profile?.serverPort?.toIntOrNull()
                            val ok = h.isNullOrBlank() || pt == null || tcpLatency(h, pt) >= 0L || tcpLatency(h, pt) >= 0L
                            if (ok) onToggle()
                            else android.widget.Toast.makeText(context, "Serveur injoignable : connexion annulée", android.widget.Toast.LENGTH_LONG).show()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(56.dp)) {
                    val s = size.minDimension
                    val stroke = s * 0.11f
                    drawArc(
                        color = Color.White, startAngle = -55f, sweepAngle = 290f, useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2), size = Size(s - stroke, s - stroke),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                    drawLine(
                        color = Color.White, start = Offset(s / 2, stroke / 2), end = Offset(s / 2, s * 0.45f),
                        strokeWidth = stroke, cap = StrokeCap.Round
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(scheme.surfaceContainer).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(if (isRunning) "CONNECTÉ" else "DÉCONNECTÉ", color = accent, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text("Temps de connexion : " + formatDuration(duration), color = scheme.onSurfaceVariant, fontSize = 13.sp)
        }
        if (isRunning) {
            Spacer(Modifier.height(8.dp))
            Text(
                "( que pour la qualité 💥🔥 )",
                color = accent, fontSize = 28.sp, lineHeight = 34.sp,
                fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(8.dp))
        Text("Débit : ↓ ${formatRate(downRate)}   ↑ ${formatRate(upRate)}", color = scheme.onSurfaceVariant, fontSize = 13.sp)
        Text("Total : ↑ ${formatBytes(sentTotal)}   ↓ ${formatBytes(recvTotal)}", color = scheme.onSurfaceVariant, fontSize = 13.sp)
        Text(
            if (isRunning) "Appuie sur le bouton pour te déconnecter." else "Appuie sur le bouton pour te connecter.",
            color = scheme.onSurfaceVariant, fontSize = 12.sp
        )

        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainer)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(5.dp).height(92.dp).background(scheme.primary))
            Box(
                Modifier.padding(start = 12.dp).size(54.dp).clip(CircleShape).background(scheme.primary),
                contentAlignment = Alignment.Center
            ) { Text("⏱", fontSize = 24.sp) }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("TEMPS RESTANT", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                val txt = when {
                    expMs <= 0L -> "Non défini"
                    remaining <= 0L -> "Expiré"
                    else -> formatRemaining(remaining)
                }
                val col = if (expMs > 0L && remaining < 2 * 86400000L) SbsRed else scheme.onSurface
                Text(txt, color = col, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text("Compte : $accountName", color = scheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
            }
            Box(
                Modifier.clip(RoundedCornerShape(20.dp)).background(scheme.primary).clickable(onClick = onExpiry)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) { Text("AJOUTER\nDU TEMPS", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
        }

        Spacer(Modifier.height(10.dp))
        Card {
            Text("Consommation", color = scheme.secondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            InfoRow("Aujourd'hui", formatBytes(usageToday))
            InfoRow("7 derniers jours", formatBytes(usageWeek))
            InfoRow("Ce mois", formatBytes(usageMonthTotal))
        }

        Spacer(Modifier.height(8.dp))
        Card {
            Text("Thème", color = scheme.secondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                SbsPalettes.forEachIndexed { index, p ->
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(p.preview)
                            .border(if (index == paletteIndex) 3.dp else 0.dp, Color.White, CircleShape)
                            .clickable { ThemeManager.setSbsPalette(index) }
                    )
                }
                Spacer(Modifier.width(2.dp))
                Text(SbsPalettes.getOrNull(paletteIndex)?.name ?: "", color = scheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** A: paste an account link and import it. */
@Composable
fun SbsImportDialog(onAction: (MainAction) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Importer un compte") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Colle ici le lien du compte") }, minLines = 3, maxLines = 6
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        } catch (e: Exception) { }
                    }, modifier = Modifier.weight(1f)) { Text("Coller", fontSize = 12.sp) }
                    OutlinedButton(onClick = { onAction(MainAction.ImportConfigLocal); onDismiss() }, modifier = Modifier.weight(1f)) {
                        Text("Fichier", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { onAction(MainAction.ImportQRcode); onDismiss() }, modifier = Modifier.weight(1f)) {
                        Text("QR", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (text.isNotBlank()) onAction(MainAction.ImportBatchConfig(text.trim()))
                onDismiss()
            }) { Text("Importer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}

/** Calendar for the expiry date of the selected account. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SbsExpiryDialog(guid: String?, onDismiss: () -> Unit) {
    val old = MmkvManager.decodeSettingsLong(expKey(guid), 0L)
    val state = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = if (old > 0L) old else null)
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { MmkvManager.encodeSettings(expKey(guid), it) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { MmkvManager.encodeSettings(expKey(guid), 0L); onDismiss() }) { Text("Effacer") }
                TextButton(onClick = onDismiss) { Text("Annuler") }
            }
        }
    ) { androidx.compose.material3.DatePicker(state = state) }
}
