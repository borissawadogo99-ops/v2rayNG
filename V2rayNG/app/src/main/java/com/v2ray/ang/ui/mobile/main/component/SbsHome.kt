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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.mutableIntStateOf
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

/** Adds to the daily consumption every byte counted since the last sync (no loss when the screen was off). */
/** Le trafic du tunnel traverse 3 fois le compteur de l'appli (réseau + boucle locale x2) : on divise pour obtenir la vraie consommation. */
private const val LOOP = 3L

private fun socksPort(): Int = try {
    (MmkvManager.decodeSettingsString("pref_socks_port", "10808") ?: "10808").toIntOrNull() ?: 10808
} catch (e: Exception) { 10808 }

/** Test réel : une requête passe par le tunnel (SOCKS local). Sert aussi de keep-alive. */
private fun tunnelAlive(): Boolean = try {
    val proxy = java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", socksPort()))
    val c = java.net.URL("https://www.gstatic.com/generate_204").openConnection(proxy) as java.net.HttpURLConnection
    c.connectTimeout = 8000
    c.readTimeout = 8000
    c.useCaches = false
    val code = c.responseCode
    c.disconnect()
    code in 200..399
} catch (e: Exception) { false }

private fun syncUsage() {
    val uid = Process.myUid()
    val total = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L) + TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
    val last = MmkvManager.decodeSettingsLong("sbs_last_total", -1L)
    if (last >= 0L) addUsage((if (total >= last) total - last else total) / LOOP)
    MmkvManager.encodeSettings("sbs_last_total", total)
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

/** Exact end instant of the subscription (0 = none). Old values (date only) end at the end of that day. */
private fun expEnd(guid: String?): Long {
    val v = MmkvManager.decodeSettingsLong(expKey(guid), 0L)
    if (v <= 0L) return 0L
    return if (MmkvManager.decodeSettingsBool("sbs_expx_" + (guid ?: "all"), false)) v else v + 86400000L
}

private fun setExpEnd(guid: String?, endMs: Long) {
    MmkvManager.encodeSettings(expKey(guid), endMs)
    MmkvManager.encodeSettings("sbs_expx_" + (guid ?: "all"), endMs > 0L)
}

private fun fmtDateTime(ms: Long): String =
    SimpleDateFormat("dd/MM/yyyy 'à' HH:mm", Locale.FRANCE).format(java.util.Date(ms))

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

// ============================================================================
//  SBS TUNNEL : ecrans (menu, journal, abonnement, code, IP Hunter, ...)
// ============================================================================

private var splashDone = false

private const val WA_NUMBER = "22658158984"
private const val PAGE_URL = "https://borissawadogo99-ops.github.io/sbs-tunnel/"
private const val SBS_SECRET = "87dfcec90ba874578015a53c553a9d11"
private const val ALPHA = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

private fun toast(c: Context, m: String) =
    android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show()

private fun openWa(c: Context, msg: String) {
    try {
        val uri = android.net.Uri.parse("https://wa.me/$WA_NUMBER?text=" + android.net.Uri.encode(msg))
        c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) { toast(c, "WhatsApp introuvable") }
}

private fun openUrl(c: Context, url: String) {
    try {
        c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) { }
}

private fun shareText(c: Context, text: String) {
    try {
        val i = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
        c.startActivity(android.content.Intent.createChooser(i, "Partager").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) { }
}

private fun copyText(c: Context, text: String) {
    try {
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("sbs", text))
        toast(c, "Copié")
    } catch (e: Exception) { }
}

private fun deviceId(): String {
    var id = MmkvManager.decodeSettingsString("sbs_device_id", "") ?: ""
    if (id.length != 17) {
        val r = java.security.SecureRandom()
        val raw = (1..15).map { ALPHA[r.nextInt(ALPHA.length)] }.joinToString("")
        id = raw.substring(0, 5) + "-" + raw.substring(5, 10) + "-" + raw.substring(10, 15)
        MmkvManager.encodeSettings("sbs_device_id", id)
    }
    return id
}

private fun appVersion(c: Context): String = try {
    c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
} catch (e: Exception) { "" }

// ---- journal ----------------------------------------------------------------
private fun logJournal(type: String, text: String) {
    val old = MmkvManager.decodeSettingsString("sbs_journal", "") ?: ""
    val line = "${System.currentTimeMillis()}|$type|${text.replace("|", "/").replace("\n", " ")}"
    val lines = (listOf(line) + old.split("\n").filter { it.isNotBlank() }).take(200)
    MmkvManager.encodeSettings("sbs_journal", lines.joinToString("\n"))
}

private fun readJournal(): List<Triple<Long, String, String>> {
    val s = MmkvManager.decodeSettingsString("sbs_journal", "") ?: ""
    return s.split("\n").mapNotNull {
        val p = it.split("|", limit = 3)
        if (p.size == 3) Triple(p[0].toLongOrNull() ?: 0L, p[1], p[2]) else null
    }
}

// ---- codes d'activation ------------------------------------------------------
private fun macBytes(dev: String, days: Int, nonce: Int): ByteArray {
    val mac = javax.crypto.Mac.getInstance("HmacSHA256")
    mac.init(javax.crypto.spec.SecretKeySpec(SBS_SECRET.toByteArray(), "HmacSHA256"))
    return mac.doFinal("$dev:$days:$nonce".toByteArray()).copyOf(5)
}

/** returns days, or -1 (invalid), or -2 (already used) */
private fun checkCode(raw: String): Int {
    var s = raw.uppercase().replace("-", "").replace(" ", "")
    if (s.startsWith("SB")) s = s.substring(2)
    if (s.length != 15 || s.any { ALPHA.indexOf(it) < 0 }) return -1
    var bits = java.math.BigInteger.ZERO
    for (ch in s) bits = bits.shiftLeft(5).or(java.math.BigInteger.valueOf(ALPHA.indexOf(ch).toLong()))
    bits = bits.shiftRight(3) // 72 bits
    val b = ByteArray(9)
    for (i in 0 until 9) b[8 - i] = bits.shiftRight(8 * i).toInt().toByte()
    val days = ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
    val nonce = ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
    if (days < 1 || days > 3650) return -1
    val expected = macBytes(deviceId(), days, nonce)
    for (i in 0 until 5) if (expected[i] != b[4 + i]) return -1
    val used = MmkvManager.decodeSettingsString("sbs_used_codes", "") ?: ""
    if (used.split(",").contains(s)) return -2
    MmkvManager.encodeSettings("sbs_used_codes", if (used.isEmpty()) s else "$used,$s")
    return days
}

private fun addDays(guid: String?, days: Int) {
    val now = System.currentTimeMillis()
    val base = maxOf(expEnd(guid), now)
    setExpEnd(guid, base + days * 86400000L)
}

// ---- fichier client (signe) ---------------------------------------------------
private fun signPayload(payload: String): String {
    val mac = javax.crypto.Mac.getInstance("HmacSHA256")
    mac.init(javax.crypto.spec.SecretKeySpec(SBS_SECRET.toByteArray(), "HmacSHA256"))
    return mac.doFinal(payload.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}

private const val B64 = android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING

private fun devKey(dev: String): ByteArray =
    java.security.MessageDigest.getInstance("SHA-256").digest((SBS_SECRET + ":" + dev.trim().uppercase()).toByteArray())

private fun encForDevice(plain: String, dev: String): String {
    val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
    val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
    c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(devKey(dev), "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
    return android.util.Base64.encodeToString(iv + c.doFinal(plain.toByteArray()), B64)
}

private fun decForDevice(data: String, dev: String): String? = try {
    val raw = android.util.Base64.decode(data, B64)
    val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
    c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(devKey(dev), "AES"), javax.crypto.spec.GCMParameterSpec(128, raw.copyOfRange(0, 12)))
    String(c.doFinal(raw, 12, raw.size - 12))
} catch (e: Exception) { null }

/** ID du telephone auquel le fichier est reserve ("" = libre, null = fichier invalide ou modifie). */
private fun packageDevice(text: String): String? {
    val t = text.trim()
    if (!t.startsWith("SBS1:")) return null
    val body = t.removePrefix("SBS1:")
    val dot = body.lastIndexOf('.')
    if (dot < 0) return null
    val b = body.substring(0, dot)
    if (signPayload(b) != body.substring(dot + 1)) return null
    return try { org.json.JSONObject(String(android.util.Base64.decode(b, B64))).optString("d", "") } catch (e: Exception) { null }
}

private fun hostOfLink(link: String): String = try {
    if (link.startsWith("vmess://")) org.json.JSONObject(String(android.util.Base64.decode(link.removePrefix("vmess://").substringBefore("#").trim(), android.util.Base64.DEFAULT))).optString("add")
    else java.net.URI(link.trim().substringBefore("#")).host ?: ""
} catch (e: Exception) { "" }

private fun addHiddenHost(host: String) {
    if (host.isBlank()) return
    val cur = (MmkvManager.decodeSettingsString("sbs_hidden_hosts", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()
    MmkvManager.encodeSettings("sbs_hidden_hosts", (cur + host).joinToString(","))
}

private fun isHiddenHost(host: String?): Boolean =
    !host.isNullOrBlank() && (MmkvManager.decodeSettingsString("sbs_hidden_hosts", "") ?: "").split(",").contains(host)

private fun packageHide(text: String): Boolean = try {
    val body = text.trim().removePrefix("SBS1:")
    org.json.JSONObject(String(android.util.Base64.decode(body.substring(0, body.lastIndexOf('.')), B64))).optInt("h", 0) == 1
} catch (e: Exception) { false }

private fun makePackage(name: String, link: String, endMs: Long, dev: String = "", hide: Boolean = false): String {
    val j = org.json.JSONObject().put("n", name).put("e", endMs)
    if (hide) j.put("h", 1)
    if (dev.isBlank()) j.put("l", link) else j.put("d", dev.trim().uppercase()).put("x", encForDevice(link, dev))
    val b = android.util.Base64.encodeToString(j.toString().toByteArray(), B64)
    return "SBS1:" + b + "." + signPayload(b)
}

/** name, link, endMs  (null = invalid / modified) */
private fun parsePackage(text: String): Triple<String, String, Long>? {
    val t = text.trim()
    if (!t.startsWith("SBS1:")) return null
    val body = t.removePrefix("SBS1:")
    val dot = body.lastIndexOf('.')
    if (dot < 0) return null
    val b = body.substring(0, dot)
    if (signPayload(b) != body.substring(dot + 1)) return null
    return try {
        val j = org.json.JSONObject(String(android.util.Base64.decode(b, B64)))
        val link = if (j.has("x")) (decForDevice(j.getString("x"), deviceId()) ?: return null) else j.getString("l")
        Triple(j.getString("n"), link, j.getLong("e"))
    } catch (e: Exception) { null }
}

private fun isLocked(guid: String?) = MmkvManager.decodeSettingsBool("sbs_lock_" + (guid ?: "all"), false)

/** Put the owner's chosen name into the account link (so the client sees that name). */
private fun withName(link: String, name: String): String {
    val l = link.trim()
    return try {
        if (l.startsWith("vmess://")) {
            val raw = l.removePrefix("vmess://").substringBefore("#")
            val json = org.json.JSONObject(String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT)))
            json.put("ps", name)
            "vmess://" + android.util.Base64.encodeToString(json.toString().toByteArray(), android.util.Base64.NO_WRAP)
        } else {
            l.substringBefore("#") + "#" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        }
    } catch (e: Exception) { l }
}

private fun applyPending() {
    val p = MmkvManager.decodeSettingsString("sbs_pending", "") ?: ""
    if (p.isEmpty()) return
    val parts = p.split("|", limit = 3)
    val ts = parts.getOrNull(0)?.toLongOrNull()
    val end = parts.getOrNull(1)?.toLongOrNull()
    if (parts.size < 3 || ts == null || end == null || System.currentTimeMillis() - ts > 1800000L) {
        MmkvManager.encodeSettings("sbs_pending", ""); return
    }
    val name = parts[2]
    val before = (MmkvManager.decodeSettingsString("sbs_pending_before", "") ?: "").split(",").toSet()
    val all = MmkvManager.decodeAllServerList()
    val guid = all.lastOrNull { it !in before }
        ?: all.lastOrNull { MmkvManager.decodeServerConfig(it)?.remarks == name }
        ?: return
    try {
        val cfg = MmkvManager.decodeServerConfig(guid)
        if (cfg != null && cfg.remarks != name) { cfg.remarks = name; MmkvManager.encodeServerConfig(guid, cfg) }
    } catch (e: Exception) { }
    setExpEnd(guid, end)
    MmkvManager.encodeSettings("sbs_lock_$guid", true)
    try { MmkvManager.setSelectServer(guid) } catch (e: Exception) { }
    MmkvManager.encodeSettings("sbs_pending", "")
    MmkvManager.encodeSettings("sbs_pending_before", "")
}

private fun pinHash(pin: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest((pin + SBS_SECRET).toByteArray()).joinToString("") { "%02x".format(it) }

// ---- IP Hunter ---------------------------------------------------------------
private fun mobileIp(): String = try {
    var r = ""
    val ifs = java.net.NetworkInterface.getNetworkInterfaces()
    while (ifs != null && ifs.hasMoreElements()) {
        val ni = ifs.nextElement()
        if (!ni.isUp || ni.isLoopback) continue
        val n = ni.name
        if (n.startsWith("tun") || n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("p2p")) continue
        val a = ni.inetAddresses
        while (a.hasMoreElements()) {
            val x = a.nextElement()
            if (x is java.net.Inet4Address && !x.isLoopbackAddress) r = x.hostAddress ?: ""
        }
    }
    r
} catch (e: Exception) { "" }

private fun ipMatches(ip: String, patterns: String): Boolean {
    if (ip.isBlank()) return false
    for (raw in patterns.split(",", "\n", ";")) {
        val p = raw.trim()
        if (p.isEmpty()) continue
        val ok = when {
            p.startsWith("^") -> ip.startsWith(p.substring(1))
            p.endsWith("$") -> ip.endsWith(p.dropLast(1))
            else -> ip.contains(p)
        }
        if (ok) return true
    }
    return false
}

private const val DEFAULT_PATTERNS = "^10.190.\n^10.191.\n^10.192.\n^10.193.\n^10.194.\n^10.195.\n^10.196.\n^10.197."

// ---- petits composants -----------------------------------------------------
@Composable
private fun PageScaffold(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                Text("‹", color = scheme.onSurface, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            Text(title, color = scheme.primary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            if (trailing != null) trailing() else Spacer(Modifier.width(44.dp))
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
            content()
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun GreenButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SbsGreen).clickable(onClick = onClick).padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp) }
}

@Composable
private fun SoftButton(label: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
}

@Composable
private fun OfferRow(title: String, button: String, onClick: () -> Unit) {
    Card {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(8.dp))
        GreenButton(button, onClick)
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun SbsInfoText(t: String) {
    Text(t, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp)
}

private fun deviceMsg(what: String, account: String) =
    "Bonjour, je veux $what pour SBS TUNNEL. Compte : $account. Identifiant du téléphone : ${deviceId()}"

@Composable
private fun PacksBlock(context: Context, account: String) {
    val scheme = MaterialTheme.colorScheme
    Text("PACKS REVENDEUR", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    SbsInfoText("Des codes à revendre vous-même. Vous recevez les codes de votre revendeur par WhatsApp.")
    Spacer(Modifier.height(6.dp))
    for (n in listOf(5, 10, 15, 20)) {
        OfferRow("$n codes", "COMMANDER SUR WHATSAPP") { openWa(context, deviceMsg("commander un pack de $n codes revendeur", account)) }
        Spacer(Modifier.height(8.dp))
    }
}

// ---- ecrans -----------------------------------------------------------------
@Composable
private fun SbsSubscriptionScreen(
    accountName: String, expMs: Long, tick: Long, onBack: () -> Unit, onCode: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val rem = if (expMs > 0L) expMs - tick else 0L
    val active = expMs > 0L && rem > 0L
    PageScaffold("ABONNEMENT", onBack) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .border(2.dp, if (active) SbsGreen else SbsRed, RoundedCornerShape(18.dp))
                .background(scheme.surfaceContainer).padding(14.dp)
        ) {
            Text(accountName.uppercase(), color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(if (active) "ACTIF" else if (expMs > 0L) "EXPIRÉ" else "AUCUN ABONNEMENT",
                color = if (active) SbsGreen else SbsRed, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Text(if (active) "Il reste " + formatRemaining(rem) else "Aucun temps restant",
                color = scheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            if (expMs > 0L) SbsInfoText("Expire le " + fmtDateTime(expMs))
        }
        Spacer(Modifier.height(10.dp))
        SoftButton("J'AI UN CODE : L'ACTIVER", onClick = onCode)
        Spacer(Modifier.height(10.dp))
        SbsInfoText("Choisissez une offre : WhatsApp s'ouvre avec le message déjà écrit. Le paiement se règle avec le vendeur ; l'application ne gère aucun paiement.")
        Spacer(Modifier.height(10.dp))
        for ((label, price) in listOf("1 semaine" to 750, "2 semaines" to 1250, "3 semaines" to 1500, "1 mois" to 2000)) {
            OfferRow("$label · $price FCFA", "RENOUVELER SUR WHATSAPP") { openWa(context, deviceMsg("renouveler mon abonnement ($label, $price FCFA)", accountName)) }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(6.dp))
        PacksBlock(context, accountName)
        SoftButton("CONTACTER LE SUPPORT") { openWa(context, "Bonjour, j'ai besoin d'aide avec SBS TUNNEL.") }
    }
}

@Composable
private fun SbsCodeScreen(selectedGuid: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var code by remember { mutableStateOf("") }
    var info by remember { mutableStateOf(false) }
    val id = remember { deviceId() }
    if (info) {
        AlertDialog(
            onDismissRequest = { info = false },
            title = { Text("Où trouver mon code ?") },
            text = { Text("Envoie l'identifiant de ce téléphone à ton vendeur sur WhatsApp. Il te donnera un code lié à ce téléphone. Colle-le ici puis touche ACTIVER.") },
            confirmButton = { TextButton(onClick = { info = false; openWa(context, deviceMsg("obtenir un code d'activation", "-")) }) { Text("Écrire au vendeur") } },
            dismissButton = { TextButton(onClick = { info = false }) { Text("Fermer") } }
        )
    }
    PageScaffold("CODE D'ACTIVATION", onBack) {
        Spacer(Modifier.height(10.dp))
        Text("Entrez votre code d'activation\npour débloquer votre abonnement.", color = scheme.onSurface,
            fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = code, onValueChange = { code = it.uppercase() }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Ex : SB-XXXXX-XXXXX-XXXXX") }, singleLine = true
        )
        Spacer(Modifier.height(14.dp))
        BigButton("ACTIVER", Modifier.fillMaxWidth()) {
            if (selectedGuid == null) toast(context, "Choisis d'abord un compte (B)")
            else when (val d = checkCode(code)) {
                -1 -> toast(context, "Code invalide pour ce téléphone")
                -2 -> toast(context, "Ce code a déjà été utilisé")
                else -> { addDays(selectedGuid, d); code = ""; toast(context, "✔ $d jour(s) ajouté(s)") }
            }
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("COLLER") {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                code = (cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()).trim().uppercase()
            } catch (e: Exception) { }
        }
        Spacer(Modifier.height(12.dp))
        Text("ⓘ  Où trouver mon code ?", color = scheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().clickable { info = true }.padding(8.dp))
        Spacer(Modifier.height(8.dp))
        Card {
            Text("IDENTIFIANT DE CE TÉLÉPHONE", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(id, color = scheme.primary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            SbsInfoText("Donnez-le au vendeur : il peut vous fournir un code lié à ce téléphone. Il change si vous désinstallez l'application.")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton("COPIER", Modifier.weight(1f)) { copyText(context, id) }
                SoftButton("PARTAGER", Modifier.weight(1f)) { shareText(context, "Mon identifiant SBS TUNNEL : $id") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SbsIpHunterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var patterns by remember { mutableStateOf(MmkvManager.decodeSettingsString("sbs_ip_patterns", DEFAULT_PATTERNS) ?: DEFAULT_PATTERNS) }
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf(mobileIp()) }
    var how by remember { mutableStateOf(false) }
    LaunchedEffect(searching) {
        if (!searching) return@LaunchedEffect
        while (searching) {
            ip = mobileIp()
            if (ipMatches(ip, patterns)) { found = true; searching = false; toast(context, "✔ IP trouvée : $ip") }
            delay(1000)
        }
    }
    if (how) {
        AlertDialog(
            onDismissRequest = { how = false },
            title = { Text("Comment ça marche") },
            text = { Text("1. Désactive le Wi-Fi et garde les données mobiles.\n2. Vérifie les motifs ci-dessous.\n3. Touche TROUVER UNE IP.\n4. Active puis désactive le mode avion (toi-même) pour obtenir une nouvelle IP : l'application surveille l'IP et s'arrête quand elle correspond.\n5. Reviens à l'accueil et connecte-toi.\n\nLa disponibilité dépend de ton opérateur.") },
            confirmButton = { TextButton(onClick = { how = false }) { Text("OK") } }
        )
    }
    PageScaffold("IP HUNTER", onBack) {
        Card {
            Text("Trouver une bonne adresse IP", color = scheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            SbsInfoText("IP Hunter surveille l'IP de ton réseau mobile et s'arrête quand elle correspond à tes motifs. Tu bascules toi-même le mode avion pour la renouveler.")
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text("MOTIFS", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = patterns,
            onValueChange = { patterns = it; MmkvManager.encodeSettings("sbs_ip_patterns", it) },
            modifier = Modifier.fillMaxWidth(), minLines = 5, maxLines = 8
        )
        SbsInfoText("^début : l'IP commence par · fin$ : elle se termine par · sans symbole : elle contient. Sépare par virgule, point-virgule ou retour à la ligne.")
        Spacer(Modifier.height(6.dp))
        SoftButton("MOTIFS PAR DÉFAUT") { patterns = DEFAULT_PATTERNS; MmkvManager.encodeSettings("sbs_ip_patterns", DEFAULT_PATTERNS) }
        Spacer(Modifier.height(8.dp))
        SoftButton("COMMENT ÇA MARCHE") { how = true }
        Spacer(Modifier.height(8.dp))
        BigButton(if (searching) "ARRÊTER LA RECHERCHE" else "TROUVER UNE IP", Modifier.fillMaxWidth()) {
            found = false; searching = !searching
        }
        Spacer(Modifier.height(12.dp))
        Card {
            Text("RECHERCHE", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(
                when { found -> "✔ IP trouvée !"; searching -> "Recherche en cours… renouvelle ton IP (mode avion)."; else -> "Prêt. Désactive le Wi-Fi puis appuie sur TROUVER UNE IP." },
                color = if (found) SbsGreen else scheme.onSurface, fontSize = 13.sp
            )
            Text("IP actuelle : " + ip.ifBlank { "—" }, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            SoftButton("COPIER L'IP") { if (ip.isNotBlank()) copyText(context, ip) }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SbsGuideScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    PageScaffold("GUIDE D'UTILISATION", onBack) {
        val steps = listOf(
            "1. Importer un compte" to "Menu → A · Importer / Coller : colle le lien (vmess://, vless://…) donné par ton vendeur, ou scanne le QR.",
            "2. Choisir le compte" to "Touche la carte RÉSEAU (ou Menu → B · Mes comptes) et choisis ton compte.",
            "3. Se connecter" to "Touche le gros bouton rond : il devient vert quand tu es connecté.",
            "4. Temps restant" to "Touche AJOUTER DU TEMPS pour entrer la date d'expiration, ou active un code dans CODE D'ACTIVATION.",
            "5. Renouveler" to "Menu → Abonnement : choisis une offre, WhatsApp s'ouvre avec le message prêt.",
            "6. Meilleure IP" to "Menu → IP Hunter pour chercher une meilleure adresse IP sur ton réseau mobile.",
            "7. Un souci ?" to "Menu → Contacter le support (WhatsApp)."
        )
        for ((t, d) in steps) {
            Card {
                Text(t, color = scheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                SbsInfoText(d)
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SbsResellerScreen(accountName: String, onBack: () -> Unit) {
    val context = LocalContext.current
    PageScaffold("ESPACE REVENDEUR", onBack) {
        Card {
            Text("Deviens revendeur", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            SbsInfoText("Commande un pack de codes d'activation, puis revends-les à tes clients. Chaque code est lié au téléphone du client (son identifiant se trouve dans CODE D'ACTIVATION). Les codes te sont envoyés sur WhatsApp.")
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.height(10.dp))
        PacksBlock(context, accountName)
        SoftButton("CONTACTER LE SUPPORT") { openWa(context, "Bonjour, je veux devenir revendeur SBS TUNNEL.") }
    }
}

@Composable
private fun SbsJournalScreen(onClear: () -> Unit, ver: Int) {
    val scheme = MaterialTheme.colorScheme
    val items = remember(ver) { readJournal() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("JOURNAL", color = scheme.primary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).clip(CircleShape).background(scheme.surfaceContainer).clickable(onClick = onClear),
                contentAlignment = Alignment.Center) { Text("🗑", fontSize = 18.sp) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (items.isEmpty()) {
                Text("Aucun événement pour le moment.", color = scheme.onSurfaceVariant, fontSize = 13.sp)
            }
            var lastDay = ""
            val dayFmt = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE)
            val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.FRANCE)
            val today = dayFmt.format(java.util.Date())
            for ((ts, type, text) in items) {
                val d = dayFmt.format(java.util.Date(ts))
                if (d != lastDay) {
                    lastDay = d
                    Spacer(Modifier.height(8.dp))
                    Text(if (d == today) "AUJOURD'HUI" else d, color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                }
                val col = when (type) { "ok" -> SbsGreen; "wait" -> Color(0xFFFFA000); else -> scheme.primary }
                val title = when (type) { "ok" -> "Connecté"; "wait" -> "Connexion en cours"; else -> "Déconnecté" }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(col))
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(title, color = scheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        Text(text, color = scheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Text(timeFmt.format(java.util.Date(ts)), color = scheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SbsSettingsScreen(onBack: () -> Unit, onAdvanced: () -> Unit, onGo: (String) -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val paletteIndex by ThemeManager.sbsPalette.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var fastDns by remember { mutableStateOf(MmkvManager.decodeSettingsBool(com.v2ray.ang.AppConfig.PREF_LOCAL_DNS_ENABLED, false)) }
    var dlg by remember { mutableStateOf("") }
    if (dlg.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { dlg = "" },
            title = { Text(if (dlg == "priv") "Vie privée" else "Licences") },
            text = {
                Text(
                    if (dlg == "priv")
                        "SBS TUNNEL ne collecte aucune donnée personnelle et n'a aucun compte utilisateur. Ton trafic passe par le serveur du compte que tu importes. L'application garde en local sur ton téléphone : tes comptes, ton journal et ta consommation."
                    else
                        "SBS TUNNEL est basé sur v2rayNG (GPL-3.0) et Xray-core (MPL-2.0). Le code source de cette version est disponible sur demande."
                )
            },
            confirmButton = { TextButton(onClick = { dlg = "" }) { Text("OK") } }
        )
    }
    PageScaffold("PARAMÈTRES", onBack) {
        Text("APPARENCE", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Card {
            Text("Thème", color = scheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                SbsPalettes.forEachIndexed { index, p ->
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(p.preview)
                            .border(if (index == paletteIndex) 3.dp else 0.dp, Color.White, CircleShape)
                            .clickable { ThemeManager.setSbsPalette(index) }
                    )
                }
                Text(SbsPalettes.getOrNull(paletteIndex)?.name ?: "", color = scheme.onSurfaceVariant, fontSize = 13.sp)
            }
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("CONNEXION", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        SoftButton("Mode rapide (DNS local) · " + (if (fastDns) "Activé" else "Désactivé")) {
            fastDns = !fastDns
            MmkvManager.encodeSettings(com.v2ray.ang.AppConfig.PREF_LOCAL_DNS_ENABLED, fastDns)
            toast(context, if (fastDns) "Mode rapide activé · reconnecte le VPN" else "Mode rapide désactivé · reconnecte le VPN")
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("Réglages VPN Android (avancés)", onClick = onAdvanced)
        Spacer(Modifier.height(14.dp))
        Text("OUTILS", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        SoftButton("Mettre à jour les serveurs") {
            scope.launch {
                toast(context, "Mise à jour des serveurs…")
                val res = withContext(Dispatchers.IO) {
                    try { com.v2ray.ang.handler.AngConfigManager.updateConfigViaSubAll() } catch (e: Exception) { null }
                }
                val msg = if (res == null) "Mise à jour impossible"
                    else if (res.successCount + res.failureCount == 0) "Aucun abonnement de serveurs : tes comptes s'ajoutent par lien (menu Importer)"
                    else if (res.failureCount > 0) "Terminé : " + res.configCount + " serveurs, " + res.failureCount + " échec(s)"
                    else res.configCount.toString() + " serveurs mis à jour"
                toast(context, msg)
            }
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("Rechercher une mise à jour") { openUrl(context, PAGE_URL) }
        Spacer(Modifier.height(8.dp))
        SoftButton("Espace revendeur") { onGo("reseller") }
        Spacer(Modifier.height(14.dp))
        Text("COMPTE", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.clickable { copyText(context, deviceId()); toast(context, "Identifiant copié") }) {
            Card {
                Text("🆔 Mon ID appareil", color = scheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(deviceId() + " · touche pour copier", color = scheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("💳 Abonnement · tarifs et durées") { onGo("sub") }
        Spacer(Modifier.height(8.dp))
        SoftButton("🔧 Diagnostic moteur") { onGo("diag") }
        Spacer(Modifier.height(8.dp))
        SoftButton("🔐 Réglage · réservé à l'administrateur") { onGo("owner") }
        Spacer(Modifier.height(14.dp))
        Text("À PROPOS", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Card {
            Text("SBS TUNNEL", color = scheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text("Version " + appVersion(context), color = scheme.onSurfaceVariant, fontSize = 13.sp)
            Text("Powered by MIND 🧠 DERIS", color = scheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
            Text("QUE POUR LA QUALITÉ 💥🔥", color = scheme.onSurfaceVariant, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("Vie privée") { dlg = "priv" }
        Spacer(Modifier.height(8.dp))
        SoftButton("Licences") { dlg = "lic" }
    }
}

@Composable
private fun SbsOwnerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var unlocked by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    val stored = MmkvManager.decodeSettingsString("sbs_owner_pin", "") ?: ""
    var name by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var endMs by remember { mutableLongStateOf(System.currentTimeMillis() + 30 * 86400000L) }
    var datePick by remember { mutableStateOf(false) }
    var timePick by remember { mutableStateOf(false) }
    var hist by remember { mutableStateOf(MmkvManager.decodeSettingsString("sbs_owner_hist", "") ?: "") }
    var last by remember { mutableStateOf("") }
    var dev by remember { mutableStateOf("") }
    var lastDev by remember { mutableStateOf("") }
    var hide by remember { mutableStateOf(false) }

    if (!unlocked) {
        PageScaffold("COIN DU PROPRIÉTAIRE", onBack) {
            Spacer(Modifier.height(10.dp))
            Text(if (stored.isEmpty()) "Crée ton code secret (4 à 8 chiffres). Il protège cet espace." else "Entre ton code secret.",
                color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = pin, onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8) },
                modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Code secret") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
            if (stored.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = pin2, onValueChange = { pin2 = it.filter { c -> c.isDigit() }.take(8) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Répète le code") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
            }
            Spacer(Modifier.height(12.dp))
            BigButton(if (stored.isEmpty()) "CRÉER LE CODE" else "ENTRER", Modifier.fillMaxWidth()) {
                if (stored.isEmpty()) {
                    if (pin.length < 4) toast(context, "Au moins 4 chiffres")
                    else if (pin != pin2) toast(context, "Les deux codes sont différents")
                    else { MmkvManager.encodeSettings("sbs_owner_pin", pinHash(pin)); unlocked = true }
                } else if (pinHash(pin) == stored) unlocked = true
                else toast(context, "Code incorrect")
            }
        }
        return
    }

    if (datePick) {
        val ds = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                val o = java.util.Calendar.getInstance().apply { timeInMillis = endMs }
                clear(); set(o.get(java.util.Calendar.YEAR), o.get(java.util.Calendar.MONTH), o.get(java.util.Calendar.DAY_OF_MONTH))
            }.timeInMillis
        )
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { datePick = false },
            confirmButton = {
                TextButton(onClick = {
                    val d = ds.selectedDateMillis
                    if (d != null) {
                        val u = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = d }
                        val c = java.util.Calendar.getInstance().apply {
                            timeInMillis = endMs
                            set(u.get(java.util.Calendar.YEAR), u.get(java.util.Calendar.MONTH), u.get(java.util.Calendar.DAY_OF_MONTH))
                        }
                        endMs = c.timeInMillis
                    }
                    datePick = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { datePick = false }) { Text("Annuler") } }
        ) { androidx.compose.material3.DatePicker(state = ds) }
    }
    if (timePick) {
        val o = java.util.Calendar.getInstance().apply { timeInMillis = endMs }
        val ts = androidx.compose.material3.rememberTimePickerState(
            initialHour = o.get(java.util.Calendar.HOUR_OF_DAY), initialMinute = o.get(java.util.Calendar.MINUTE), is24Hour = true)
        AlertDialog(
            onDismissRequest = { timePick = false },
            title = { Text("Heure de fin") },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { androidx.compose.material3.TimePicker(state = ts) } },
            confirmButton = {
                TextButton(onClick = {
                    val c = java.util.Calendar.getInstance().apply {
                        timeInMillis = endMs
                        set(java.util.Calendar.HOUR_OF_DAY, ts.hour); set(java.util.Calendar.MINUTE, ts.minute); set(java.util.Calendar.SECOND, 0)
                    }
                    endMs = c.timeInMillis
                    timePick = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { timePick = false }) { Text("Annuler") } }
        )
    }
    PageScaffold("COIN DU PROPRIÉTAIRE", onBack) {
        Card {
            Text("Créer un fichier client", color = scheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            SbsInfoText("Colle le lien du compte, choisis la date et l'heure de fin, puis envoie le fichier au client. Il le colle dans SBS (A · Importer) et son compte s'ouvre avec la date que tu as fixée.")
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = name, onValueChange = { name = it.replace("|", "/") }, modifier = Modifier.fillMaxWidth(),
            singleLine = true, label = { Text("Nom du client / du compte") })
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = link, onValueChange = { link = it }, modifier = Modifier.fillMaxWidth(),
            minLines = 3, maxLines = 5, label = { Text("Lien du compte (vless://, vmess://…)") })
        Spacer(Modifier.height(6.dp))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = dev, onValueChange = { dev = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '-' }.take(17) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("ID appareil du client (facultatif)") })
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Masquer les détails du serveur", color = scheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                SbsInfoText("Adresse, port, ID, SNI cachés chez le client, sans modification ni partage.")
            }
            androidx.compose.material3.Switch(checked = hide, onCheckedChange = { hide = it })
        }
        SbsInfoText("🔒 Si tu remplis l'ID, le fichier ne marche que sur ce téléphone : le client ne peut pas le partager. Il trouve son ID dans Paramètres → Mon ID appareil.")
        Spacer(Modifier.height(6.dp))
        SoftButton("COLLER LE LIEN") {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                link = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
            } catch (e: Exception) { }
        }
        Spacer(Modifier.height(10.dp))
        Text("FIN DE L'ABONNEMENT", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(fmtDateTime(endMs), color = scheme.onSurface, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in listOf(7, 14, 30)) {
                SoftButton("+$d j", Modifier.weight(1f)) { endMs = System.currentTimeMillis() + d * 86400000L }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftButton("📅 DATE", Modifier.weight(1f)) { datePick = true }
            SoftButton("🕙 HEURE", Modifier.weight(1f)) { timePick = true }
        }
        Spacer(Modifier.height(12.dp))
        BigButton("ENREGISTRER ET ENVOYER", Modifier.fillMaxWidth()) {
            val l = link.trim()
            if (name.isBlank()) toast(context, "Écris le nom du client")
            else if (!l.contains("://")) toast(context, "Colle un lien de compte valide")
            else if (endMs <= System.currentTimeMillis()) toast(context, "Choisis une date dans le futur")
            else if (dev.isNotBlank() && dev.length != 17) toast(context, "ID appareil incomplet (format XXXXX-XXXXX-XXXXX)")
            else {
                last = makePackage(name.trim(), l, endMs, dev, hide)
                lastDev = dev
                val line = "${System.currentTimeMillis()}|${name.trim()}" + (if (dev.isNotBlank()) " 🔒" else "") + (if (hide) " 🙈" else "") + "|$endMs|$last"
                hist = (listOf(line) + hist.split("\n").filter { it.isNotBlank() }).take(50).joinToString("\n")
                MmkvManager.encodeSettings("sbs_owner_hist", hist)
                shareText(context, last)
            }
        }
        if (last.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Card {
                Text("✔ Fichier prêt", color = SbsGreen, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                if (lastDev.isNotBlank()) SbsInfoText("🔒 Réservé au téléphone " + lastDev)
                SbsInfoText(last.take(60) + "…")
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftButton("COPIER", Modifier.weight(1f)) { copyText(context, last) }
                    SoftButton("ENVOYER", Modifier.weight(1f)) { shareText(context, last) }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        val rows = hist.split("\n").mapNotNull {
            val q = it.split("|", limit = 4)
            if (q.size == 4) q else null
        }
        if (rows.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("FICHIERS DÉJÀ CRÉÉS", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            for (q in rows) {
                Spacer(Modifier.height(6.dp))
                Card {
                    Text(q[1], color = scheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    SbsInfoText("Fin : " + fmtDateTime(q[2].toLongOrNull() ?: 0L))
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftButton("COPIER", Modifier.weight(1f)) { copyText(context, q[3]) }
                        SoftButton("ENVOYER", Modifier.weight(1f)) { shareText(context, q[3]) }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SbsInfoText("La date sert d'affichage et de blocage dans l'application. La vraie validité du compte reste celle du serveur : une date plus longue que celle du serveur ne la prolonge pas.")
    }
}

@Composable
private fun DrawerItem(icon: String, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 20.sp, modifier = Modifier.width(40.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BottomNav(current: String, onHome: () -> Unit, onJournal: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(scheme.surfaceContainer).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        for ((key, icon, label, act) in listOf(
            NavItem("home", "🏠", "Accueil", onHome), NavItem("journal", "📋", "Journal", onJournal)
        )) {
            val on = current == key
            Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = act).padding(horizontal = 28.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(icon, fontSize = 22.sp)
                Text(label, color = if (on) scheme.primary else scheme.onSurfaceVariant, fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Medium)
                Box(Modifier.padding(top = 2.dp).width(30.dp).height(3.dp).background(if (on) scheme.secondary else Color.Transparent))
            }
        }
    }
}

private data class NavItem(val key: String, val icon: String, val label: String, val act: () -> Unit)

/** One-time network tuning (Mux off hurts big transfers less, parallel DNS, stale DNS). */
private fun tuneNetwork() {
    if (MmkvManager.decodeSettingsBool("sbs_net_v4", false)) return
    try {
        MmkvManager.encodeSettings(com.v2ray.ang.AppConfig.PREF_MUX_ENABLED, false)
        MmkvManager.encodeSettings(com.v2ray.ang.AppConfig.PREF_DNS_PARALLEL_QUERY, true)
        MmkvManager.encodeSettings(com.v2ray.ang.AppConfig.PREF_DNS_SERVE_STALE, true)
        MmkvManager.encodeSettings("sbs_net_v4", true)
    } catch (e: Exception) { }
}

/**
 * SBS TUNNEL : accueil a cartes + menu lateral + Journal, Abonnement, Code d'activation,
 * IP Hunter, Guide, Revendeur, Parametres.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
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
    var screen by remember { mutableStateOf("home") }
    var selOv by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedGuid) { selOv = null }
    val selGuid = selOv ?: selectedGuid
    var journalVer by remember { mutableIntStateOf(0) }
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var upRate by remember { mutableLongStateOf(0L) }
    var downRate by remember { mutableLongStateOf(0L) }
    var sentTotal by remember { mutableLongStateOf(0L) }
    var recvTotal by remember { mutableLongStateOf(0L) }
    var netType by remember { mutableStateOf("") }
    var usageToday by remember { mutableLongStateOf(usageDays(1)) }
    var usageWeek by remember { mutableLongStateOf(usageDays(7)) }
    var usageMonthTotal by remember { mutableLongStateOf(usageMonth()) }
    var latency by remember { mutableLongStateOf(-2L) }
    var connecting by remember { mutableStateOf(false) }
    var ipLocal by remember { mutableStateOf("") }
    var ipVpn by remember { mutableStateOf("") }
    val profile = remember(selGuid) { selGuid?.let { MmkvManager.decodeServerConfig(it) } }
    val drawerState = androidx.compose.material3.rememberDrawerState(androidx.compose.material3.DrawerValue.Closed)

    androidx.activity.compose.BackHandler(enabled = screen != "home") { screen = "home" }

    LaunchedEffect(Unit) {
        if (MmkvManager.decodeSettingsLong("sbs_usage_fix10", 0L) == 0L) {
            for (i in 0 until 40) {
                val k = dayKey(i)
                val v = MmkvManager.decodeSettingsLong(k, 0L)
                if (v > 0L) MmkvManager.encodeSettings(k, v / 3L)
            }
            MmkvManager.encodeSettings("sbs_usage_fix10", 1L)
            usageToday = usageDays(1); usageWeek = usageDays(7); usageMonthTotal = usageMonth()
        }
        tuneNetwork()
        var n = 0
        while (true) {
            delay(1000); tick = System.currentTimeMillis()
            n++
            if (n % 2 == 0) applyPending()
        }
    }

    LaunchedEffect(isRunning) {
        netType = networkType(context)
        ipLocal = localIp(isRunning)
        ipVpn = ""
        val last = MmkvManager.decodeSettingsString("sbs_last_state", "") ?: ""
        if (isRunning) {
            delay(2500)
            ipLocal = localIp(true)
            var tries = 0
            while (ipVpn.isEmpty() && tries < 4) {
                ipVpn = publicIp()
                tries++
                if (ipVpn.isEmpty()) delay(2500)
            }
            if (last != "on") {
                logJournal("ok", "Tunnel établi · ${operatorName(context)}" + (if (ipVpn.isNotEmpty()) " · IP $ipVpn" else ""))
                MmkvManager.encodeSettings("sbs_last_state", "on")
                journalVer++
            }
        } else if (last == "on") {
            logJournal("off", "VPN déconnecté.")
            MmkvManager.encodeSettings("sbs_last_state", "off")
            journalVer++
        }
    }

    LaunchedEffect(isRunning) {
        syncUsage()
        usageToday = usageDays(1); usageWeek = usageDays(7); usageMonthTotal = usageMonth()
        if (!isRunning) {
            delay(2500)
            syncUsage()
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
            upRate = (tx - lastTx).coerceAtLeast(0L) / LOOP
            downRate = (rx - lastRx).coerceAtLeast(0L) / LOOP
            syncUsage()
            usageToday = usageDays(1)
            usageWeek = usageDays(7)
            usageMonthTotal = usageMonth()
            lastTx = tx
            lastRx = rx
            sentTotal = (tx - SbsSession.baseTx).coerceAtLeast(0L) / LOOP
            recvTotal = (rx - SbsSession.baseRx).coerceAtLeast(0L) / LOOP
            now = System.currentTimeMillis()
        }
    }

    LaunchedEffect(selGuid) {
        val host = profile?.server
        val port = profile?.serverPort?.toIntOrNull()
        if (host.isNullOrBlank() || port == null) { latency = -2L; return@LaunchedEffect }
        while (true) {
            latency = tcpLatency(host, port)
            delay(10000)
        }
    }

    LaunchedEffect(isRunning) { if (isRunning) connecting = false }

    val runningState = androidx.compose.runtime.rememberUpdatedState(isRunning)
    var restarts by remember { mutableIntStateOf(0) }
    LaunchedEffect(isRunning) {
        if (!isRunning) return@LaunchedEffect
        var fails = 0
        delay(25000)
        while (true) {
            val ok = withContext(Dispatchers.IO) { tunnelAlive() }
            if (ok) {
                fails = 0
                restarts = 0
            } else fails++
            if (fails >= 3) {
                if (restarts >= 3) {
                    logJournal("off", "Connexion indisponible : le serveur ne répond plus. Vérifie ton abonnement ou change de compte.")
                    journalVer++
                    return@LaunchedEffect
                }
                restarts++
                logJournal("off", "Connexion bloquée détectée. Reconnexion automatique ($restarts/3)…")
                journalVer++
                scope.launch {
                    onToggle()
                    var w = 0
                    while (runningState.value && w < 30) { delay(500); w++ }
                    delay(2000)
                    onToggle()
                }
                return@LaunchedEffect
            }
            delay(20000)
        }
    }
    LaunchedEffect(connecting) {
        if (connecting) {
            delay(25000)
            if (!isRunning && connecting) {
                connecting = false
                logJournal("off", "Échec de la connexion.")
                journalVer++
            }
        }
    }
    val accent = if (isRunning) SbsGreen else if (connecting) Color(0xFFFFA000) else SbsRed
    val sessionStart = SbsSession.startMs
    val duration = if (isRunning && sessionStart > 0L) now - sessionStart else 0L
    val accountName = profile?.remarks?.ifBlank { "(sans nom)" } ?: "Aucun compte"
    val expMs = expEnd(selGuid)
    val remaining = if (expMs > 0L) expMs - tick else 0L

    var splash by remember { mutableStateOf(!splashDone) }
    LaunchedEffect(Unit) {
        if (!splashDone) { splashDone = true; delay(1800); splash = false }
    }
    if (splash) {
        Box(modifier.fillMaxSize().background(scheme.background), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.v2ray.ang.R.drawable.sbs_logo),
                    contentDescription = null,
                    modifier = Modifier.size(150.dp).clip(RoundedCornerShape(34.dp))
                )
                Spacer(Modifier.height(22.dp))
                Text("SBS TUNNEL", color = scheme.onSurface, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(8.dp))
                Text("POWERED BY MIND 🧠 DERIS", color = scheme.primary, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        return
    }

    fun go(s: String) { screen = s; scope.launch { drawerState.close() } }

    androidx.compose.material3.ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            androidx.compose.material3.ModalDrawerSheet {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Column(
                        Modifier.fillMaxWidth().background(scheme.primary).padding(24.dp)
                    ) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(com.v2ray.ang.R.drawable.sbs_logo),
                            contentDescription = null,
                            modifier = Modifier.size(72.dp).clip(CircleShape)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("SBS TUNNEL", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Version " + appVersion(context), color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                        Text("Powered by MIND 🧠 DERIS", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    DrawerItem("🏠", "Accueil") { go("home") }
                    DrawerItem("⬇", "A · Importer / Coller") { scope.launch { drawerState.close() }; onImport() }
                    DrawerItem("📶", "B · Mes comptes") { scope.launch { drawerState.close() }; onAccounts() }
                    DrawerItem("📖", "Guide d'utilisation") { go("guide") }
                    DrawerItem("💳", "Abonnement") { go("sub") }
                    DrawerItem("🔑", "Code d'activation") { go("code") }
                    DrawerItem("📍", "IP Hunter") { go("ip") }
                    DrawerItem("🔗", "Partage SBS") {
                        scope.launch { drawerState.close() }
                        shareText(context, "Télécharge SBS TUNNEL : $PAGE_URL")
                    }
                    DrawerItem("🧩", "Espace revendeur") { go("reseller") }
                    DrawerItem("👑", "Coin du propriétaire") { go("owner") }
                    DrawerItem("⚙", "Paramètres") { go("settings") }
                    DrawerItem("🔧", "Diagnostic moteur") { go("diag") }
                    DrawerItem("🎧", "Contacter le support") {
                        scope.launch { drawerState.close() }
                        openWa(context, "Bonjour, j'ai besoin d'aide avec SBS TUNNEL.")
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (screen) {
                    "journal" -> SbsJournalScreen(
                        onClear = { MmkvManager.encodeSettings("sbs_journal", ""); journalVer++ }, ver = journalVer)
                    "guide" -> SbsGuideScreen { screen = "home" }
                    "sub" -> SbsSubscriptionScreen(accountName, expMs, tick, { screen = "home" }, { screen = "code" })
                    "code" -> SbsCodeScreen(selGuid) { screen = "sub" }
                    "ip" -> SbsIpHunterScreen { screen = "home" }
                    "owner" -> SbsOwnerScreen { screen = "home" }
                    "reseller" -> SbsResellerScreen(accountName) { screen = "home" }
                    "settings" -> SbsSettingsScreen({ screen = "home" }, onSettings, { screen = it })
                    "network" -> SbsNetworkScreen(
                        isRunning, selGuid,
                        { g ->
                            MmkvManager.setSelectServer(g)
                            selOv = g
                            logJournal("ok", "Réseau choisi : " + (MmkvManager.decodeServerConfig(g)?.remarks ?: ""))
                            journalVer++
                            screen = "home"
                        },
                        { screen = "home"; onAccounts() },
                        { screen = "home" }
                    )
                    "diag" -> SbsDiagScreen(isRunning, selGuid) { screen = "home" }
                    else -> Column(
                        modifier = Modifier
                            .fillMaxSize()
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
                                Modifier.size(44.dp).clip(CircleShape).background(scheme.primary)
                                    .clickable { scope.launch { drawerState.open() } },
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
                        Box(Modifier.clickable { screen = "network" }) {
                            Section("RÉSEAU  ›") {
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
                                        else if (isLocked(selGuid) && expMs > 0L && System.currentTimeMillis() > expMs)
                                            android.widget.Toast.makeText(context, "Abonnement expiré : contacte ton revendeur", android.widget.Toast.LENGTH_LONG).show()
                                        else if (connecting) { }
                                        else scope.launch {
                                            connecting = true
                                            logJournal("wait", "Tentative de connexion · ${operatorName(context)}")
                                            journalVer++
                                            val h = profile?.server
                                            val pt = profile?.serverPort?.toIntOrNull()
                                            val ok = h.isNullOrBlank() || pt == null || tcpLatency(h, pt) >= 0L || tcpLatency(h, pt) >= 0L
                                            if (ok) { ensurePin(selGuid); onToggle() }
                                            else {
                                                connecting = false
                                                logJournal("off", "Serveur injoignable : connexion annulée.")
                                                journalVer++
                                                android.widget.Toast.makeText(context, "Serveur injoignable : connexion annulée", android.widget.Toast.LENGTH_LONG).show()
                                            }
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
                            Text(if (isRunning) "CONNECTÉ" else if (connecting) "Connecting…" else "NON CONNECTÉ", color = accent, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                            Text("Temps de connexion : " + formatDuration(duration), color = scheme.onSurfaceVariant, fontSize = 13.sp)
                        }
                        if (isRunning) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "( QUE POUR LA QUALITÉ 💥🔥 )",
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
                                Text("Abonnement $accountName", color = scheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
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
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
            if (screen == "home" || screen == "journal") {
                BottomNav(screen, { screen = "home" }, { screen = "journal"; journalVer++ })
            }
        }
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
                val t = text.trim()
                if (t.startsWith("SBS1:")) {
                    val bound = packageDevice(t)
                    val other = bound != null && bound.isNotBlank() && bound.trim().uppercase() != deviceId().uppercase()
                    val pk = if (other) null else parsePackage(t)
                    if (pk == null) toast(context, if (other) "Ce fichier est réservé à un autre téléphone" else "Fichier client invalide ou modifié")
                    else {
                        MmkvManager.encodeSettings("sbs_pending_before", MmkvManager.decodeAllServerList().joinToString(","))
                        MmkvManager.encodeSettings("sbs_pending", "${System.currentTimeMillis()}|${pk.third}|${pk.first}")
                        onAction(MainAction.ImportBatchConfig(withName(pk.second, pk.first)))
                        if (packageHide(t)) addHiddenHost(hostOfLink(pk.second))
                        toast(context, "Compte ${pk.first} importé")
                    }
                } else if (t.isNotBlank()) onAction(MainAction.ImportBatchConfig(t))
                onDismiss()
            }) { Text("Importer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}

/** Generic date + time picker. onPick(null) = clear. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SbsDateTimeDialog(initialMs: Long, allowClear: Boolean, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    val oldCal = java.util.Calendar.getInstance().apply { timeInMillis = if (initialMs > 0L) initialMs else System.currentTimeMillis() }
    var step by remember { mutableIntStateOf(0) }
    var pickedUtcDay by remember { mutableLongStateOf(0L) }
    val dateState = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear(); set(oldCal.get(java.util.Calendar.YEAR), oldCal.get(java.util.Calendar.MONTH), oldCal.get(java.util.Calendar.DAY_OF_MONTH))
        }.timeInMillis
    )
    val timeState = androidx.compose.material3.rememberTimePickerState(
        initialHour = oldCal.get(java.util.Calendar.HOUR_OF_DAY),
        initialMinute = oldCal.get(java.util.Calendar.MINUTE),
        is24Hour = true
    )
    if (step == 0) {
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    val d = dateState.selectedDateMillis
                    if (d != null) { pickedUtcDay = d; step = 1 }
                }) { Text("Suivant : l'heure") }
            },
            dismissButton = {
                Row {
                    if (allowClear) TextButton(onClick = { onPick(null); onDismiss() }) { Text("Effacer") }
                    TextButton(onClick = onDismiss) { Text("Annuler") }
                }
            }
        ) { androidx.compose.material3.DatePicker(state = dateState) }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Heure de fin") },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { androidx.compose.material3.TimePicker(state = timeState) } },
            confirmButton = {
                TextButton(onClick = {
                    val u = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = pickedUtcDay }
                    val c = java.util.Calendar.getInstance().apply {
                        clear()
                        set(u.get(java.util.Calendar.YEAR), u.get(java.util.Calendar.MONTH), u.get(java.util.Calendar.DAY_OF_MONTH),
                            timeState.hour, timeState.minute, 0)
                    }
                    onPick(c.timeInMillis)
                    onDismiss()
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text("Retour") } }
        )
    }
}

/** Expiry of the selected account (date + hour). Locked accounts (from a client file) cannot be changed. */
@Composable
fun SbsExpiryDialog(guid: String?, onDismiss: () -> Unit) {
    if (isLocked(guid)) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Date fixée") },
            text = { Text("La date de fin de ce compte a été fixée par ton revendeur. Pour la prolonger, utilise un code d'activation ou demande un nouveau fichier.") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
        )
        return
    }
    SbsDateTimeDialog(expEnd(guid), true, { setExpEnd(guid, it ?: 0L) }, onDismiss)
}


/** Comme le bouton « Fetch certificate fingerprint » : remplit l'empreinte SHA-256 du certificat si elle est vide (sinon la connexion ne passe pas). */
private suspend fun ensurePin(guid: String?) {
  withContext(Dispatchers.IO) {
    try {
        val g = guid ?: return@withContext
        val p = MmkvManager.decodeServerConfig(g) ?: return@withContext
        if (p.security != com.v2ray.ang.AppConfig.TLS || !p.pinnedCA256.isNullOrBlank()) return@withContext
        val sha = com.v2ray.ang.handler.CertificateFingerprintManager.fetchForManualFill(p)
        if (!sha.isNullOrBlank()) {
            p.pinnedCA256 = sha
            MmkvManager.encodeServerConfig(g, p)
            logJournal("wait", "Certificat du serveur enregistré automatiquement.")
        }
        Unit
    } catch (e: Exception) { Unit }
  }
}

// ====================== FIX14 : réseau, diagnostic ======================
private data class NetOpt(val key: String, val label: String, val color: Color)

private val NET_OPTS = listOf(
    NetOpt("orange", "Orange", Color(0xFFFF7900)),
    NetOpt("moov", "Moov", Color(0xFF0B5CAD)),
    NetOpt("telecel", "Telecel", Color(0xFFE30613)),
)

private fun netOfRemarks(r: String?): String? {
    val t = (r ?: "").lowercase()
    return NET_OPTS.firstOrNull { t.contains(it.key) }?.key
}

@Composable
private fun SbsNetworkScreen(
    isRunning: Boolean,
    selectedGuid: String?,
    onPick: (String) -> Unit,
    onAccounts: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val guids = remember { MmkvManager.decodeAllServerList() }
    val byNet = remember(guids) {
        val m = HashMap<String, String>()
        for (g in guids) {
            val n = netOfRemarks(MmkvManager.decodeServerConfig(g)?.remarks)
            if (n != null && !m.containsKey(n)) m[n] = g
        }
        m
    }
    val current = netOfRemarks(selectedGuid?.let { MmkvManager.decodeServerConfig(it)?.remarks })
    val sim = netOfRemarks(operatorName(context))
    PageScaffold("CHOISIR UN RÉSEAU", onBack) {
        Spacer(Modifier.height(8.dp))
        for (o in NET_OPTS) {
            val guid = byNet[o.key]
            val available = guid != null || (byNet.isEmpty() && o.key == sim)
            val selected = if (current != null) current == o.key else (byNet.isEmpty() && o.key == sim)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(scheme.surfaceContainer)
                    .border(if (selected) 2.dp else 0.dp, scheme.primary, RoundedCornerShape(18.dp))
                    .clickable {
                        if (!available) toast(context, o.label + " : non inclus dans votre abonnement")
                        else if (isRunning) toast(context, "Déconnecte d'abord le VPN, puis change de réseau")
                        else if (guid != null) onPick(guid)
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)).background(if (available) o.color else Color.Gray),
                    contentAlignment = Alignment.Center
                ) { Text(o.label.lowercase(), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp) }
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(o.label.uppercase(), color = if (available) scheme.onSurface else scheme.onSurfaceVariant,
                        fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Text(if (available) "Xray/V2Ray" else "Non inclus dans votre abonnement",
                        color = scheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Text(if (selected) "✔" else "○", color = if (selected) scheme.primary else scheme.onSurfaceVariant,
                    fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(14.dp))
        SbsInfoText("Un réseau est disponible quand tu as un compte dont le nom contient « Orange », « Moov » ou « Telecel ». Importe un compte pour l'activer.")
        Spacer(Modifier.height(10.dp))
        SoftButton("MES COMPTES", onClick = onAccounts)
    }
}

@Composable
private fun SbsDiagScreen(isRunning: Boolean, selectedGuid: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val profile = remember(selectedGuid) { selectedGuid?.let { MmkvManager.decodeServerConfig(it) } }
    val core = remember { try { com.v2ray.ang.core.CoreNativeManager.getLibVersion() } catch (e: Exception) { "Unknown" } }
    val tun = remember {
        try { java.io.File(context.applicationInfo.nativeLibraryDir).list()?.any { it.contains("hev") } == true }
        catch (e: Exception) { false }
    }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val pin = profile?.pinnedCA256
    val dnsOn = MmkvManager.decodeSettingsBool(com.v2ray.ang.AppConfig.PREF_LOCAL_DNS_ENABLED, false)
    val lines = listOf(
        "Moteur Xray" to (if (core != "Unknown") "✔ détecté · $core" else "✘ introuvable"),
        "Moteur tunnel" to (if (tun) "✔ présent" else "? non vérifiable"),
        "VPN" to (if (isRunning) "Connecté" else "Déconnecté"),
        "Compte" to (profile?.remarks ?: "Aucun compte"),
        "Type" to (profile?.configType?.name ?: "—"),
        "Serveur" to (if (profile != null) (if (isHiddenHost(profile.server)) "masqué" else (profile.server ?: "") + ":" + (profile.serverPort ?: "")) else "—"),
        "Transport" to ((profile?.network ?: "—") + " / " + (profile?.security ?: "aucune")),
        "Certificat" to (if (profile?.security != "tls") "sans objet" else if (pin.isNullOrBlank()) "vide (rempli à la prochaine connexion)" else "enregistré"),
        "Réseau" to (networkType(context) + " · " + operatorName(context)),
        "DNS local" to (if (dnsOn) "Activé" else "Désactivé"),
        "Port SOCKS" to socksPort().toString(),
        "Android" to (android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")"),
        "Application" to appVersion(context),
    )
    PageScaffold("DIAGNOSTIC MOTEUR", onBack) {
        Spacer(Modifier.height(6.dp))
        Card {
            for ((k, v) in lines) InfoRow(k, v)
        }
        Spacer(Modifier.height(12.dp))
        GreenButton(if (busy) "TEST EN COURS…" else "TESTER LE TUNNEL") {
            if (busy) return@GreenButton
            if (!isRunning) { toast(context, "Connecte d'abord le VPN"); return@GreenButton }
            scope.launch {
                busy = true
                val ok = withContext(Dispatchers.IO) { tunnelAlive() }
                result = if (ok) "✔ Le tunnel transporte du trafic."
                else "✘ Connecté, mais rien ne passe. Vérifie le compte (expiré ?), le réseau choisi, et le certificat."
                busy = false
            }
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("TESTER LE SERVEUR") {
            val h = profile?.server
            val p = profile?.serverPort?.toIntOrNull()
            if (h.isNullOrBlank() || p == null) { toast(context, "Aucun compte choisi"); return@SoftButton }
            scope.launch {
                val ms = tcpLatency(h, p)
                result = if (ms >= 0L) "✔ Serveur joignable : $ms ms" else "✘ Serveur injoignable"
            }
        }
        if (result.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Card { Text(result, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }
        Spacer(Modifier.height(8.dp))
        SoftButton("COPIER LE RAPPORT (pour le support)") {
            val txt = lines.joinToString("\n") { it.first + " : " + it.second } + (if (result.isNotEmpty()) "\nTest : $result" else "")
            copyText(context, txt)
            toast(context, "Rapport copié")
        }
    }
}
