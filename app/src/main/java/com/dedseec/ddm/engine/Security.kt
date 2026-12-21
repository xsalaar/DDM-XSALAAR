package com.dedseec.ddm.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dedseec.ddm.R
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.SettingsStore
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskStore
import com.dedseec.ddm.service.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.IDN
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** How worrying a finding is. */
enum class Risk { SAFE, INFO, CAUTION, DANGER }

data class Finding(val risk: Risk, val text: String)

fun List<Finding>.worst(): Risk = maxOfOrNull { it.risk } ?: Risk.SAFE

// ---------------------------------------------------------------------------------------------
// Link safety check
// ---------------------------------------------------------------------------------------------

data class Hop(val url: String, val code: Int)

data class CertInfo(
    val subject: String,
    val issuer: String,
    val validUntil: Long,
    val tls: String,
    val cipher: String,
)

data class LinkReport(
    val input: String,
    val finalUrl: String,
    val hops: List<Hop>,
    val cert: CertInfo?,
    val findings: List<Finding>,
    val fileName: String?,
    val mime: String?,
) {
    val risk: Risk get() = findings.worst()
}

/**
 * Checks a link before downloading: follows every redirect itself (so the real destination is
 * shown), reads the HTTPS certificate, and looks for tricks used by phishing and malware links —
 * lookalike domains (paypa1.com, rn for m, Cyrillic letters), hidden user@host addresses,
 * https → http downgrades, risky file types and double extensions (invoice.pdf.apk).
 * Nothing is sent anywhere except the normal request to the link itself.
 */
object LinkCheck {
    private const val MAX_HOPS = 10

    /** Brands that are often impersonated, with the domains that really belong to them. */
    private val brands = listOf(
        "google", "youtube", "facebook", "instagram", "whatsapp", "messenger", "tiktok", "twitter", "telegram",
        "paypal", "apple", "icloud", "microsoft", "outlook", "office", "amazon", "netflix", "spotify", "github",
        "dropbox", "mediafire", "mega", "binance", "coinbase", "metamask", "blockchain", "steam", "epicgames",
        "linkedin", "snapchat", "discord", "yahoo", "gmail", "samsung", "xiaomi", "paytm", "phonepe", "flipkart",
        "sbi", "hdfcbank", "icicibank", "axisbank", "chase", "wellsfargo", "bankofamerica", "citibank", "hsbc", "visa", "mastercard",
    )

    /** Real domains of those brands (and their CDNs) — never reported as lookalikes. */
    private val legit = setOf(
        "google.com", "googleapis.com", "googleusercontent.com", "googlevideo.com", "gstatic.com", "googledrive.com",
        "youtube.com", "youtu.be", "ytimg.com", "youtube-nocookie.com", "facebook.com", "fb.com", "fbcdn.net", "fb.watch",
        "instagram.com", "cdninstagram.com", "whatsapp.com", "whatsapp.net", "messenger.com", "tiktok.com", "tiktokcdn.com",
        "tiktokv.com", "twitter.com", "x.com", "twimg.com", "t.co", "telegram.org", "t.me", "paypal.com", "paypalobjects.com",
        "apple.com", "icloud.com", "mzstatic.com", "microsoft.com", "microsoftonline.com", "live.com", "outlook.com", "office.com",
        "office365.com", "windows.net", "azureedge.net", "amazon.com", "amazonaws.com", "media-amazon.com", "cloudfront.net",
        "netflix.com", "nflxvideo.net", "spotify.com", "scdn.co", "github.com", "githubusercontent.com", "github.io",
        "dropbox.com", "dropboxusercontent.com", "mediafire.com", "mega.nz", "mega.io", "binance.com", "coinbase.com",
        "metamask.io", "blockchain.com", "steampowered.com", "steamcommunity.com", "epicgames.com", "linkedin.com", "licdn.com",
        "snapchat.com", "discord.com", "discordapp.com", "discord.gg", "yahoo.com", "gmail.com", "samsung.com", "xiaomi.com",
        "mi.com", "paytm.com", "phonepe.com", "flipkart.com", "onlinesbi.sbi", "sbi.co.in", "hdfcbank.com", "icicibank.com",
        "axisbank.com", "chase.com", "wellsfargo.com", "bankofamerica.com", "citi.com", "citibank.com", "hsbc.com", "visa.com",
        "mastercard.com", "googlesource.com", "android.com", "play.google.com",
    )

    /** Brand names that are also everyday words: not reported just for appearing inside a domain. */
    private val genericWords = setOf("office", "steam", "visa", "apple", "mega", "chase", "outlook", "messenger", "blockchain")

    private val shorteners = setOf(
        "bit.ly", "tinyurl.com", "goo.gl", "is.gd", "cutt.ly", "rb.gy", "shorturl.at", "ow.ly", "tiny.cc", "adf.ly",
        "linkvertise.com", "buff.ly", "rebrand.ly", "s.id", "v.gd", "shorte.st", "bc.vc", "ouo.io",
    )

    /** Top-level domains with a high share of abuse, or that look like file names (.zip, .mov). */
    private val riskyTlds = setOf(
        "zip", "mov", "tk", "ml", "ga", "cf", "gq", "top", "xyz", "click", "country", "kim", "work", "rest", "loan",
        "download", "racing", "review", "stream", "gdn", "mom", "cam", "icu", "sbs", "cfd", "lol", "buzz", "monster", "quest",
    )

    private val programExt = setOf(
        "apk", "xapk", "apks", "apkm", "exe", "msi", "bat", "cmd", "com", "scr", "pif", "vbs", "vbe", "js", "jse", "wsf",
        "ps1", "jar", "hta", "lnk", "reg", "dll", "sh", "deb", "rpm", "dmg", "pkg", "appimage", "iso", "img",
    )
    private val harmlessExt = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "jpg", "jpeg", "png", "gif", "webp", "mp4", "mkv",
        "mp3", "m4a", "wav", "zip", "rar", "7z", "mov", "avi", "webm",
    )
    private val programMimes = setOf(
        "application/vnd.android.package-archive", "application/x-msdownload", "application/x-msdos-program",
        "application/x-dosexec", "application/x-ms-installer", "application/java-archive", "application/x-sh",
    )

    /** Registrable part of a host: example.co.uk, example.com. */
    fun registrable(host: String): String {
        val l = host.trim('.').lowercase(Locale.ROOT).split('.')
        if (l.size <= 2) return l.joinToString(".")
        val second = l[l.size - 2]
        val threeLabel = l.last().length == 2 && second in setOf("co", "com", "net", "org", "gov", "ac", "edu", "gob", "or", "ne", "go", "nic")
        return l.takeLast(if (threeLabel) 3 else 2).joinToString(".")
    }

    /** Folds lookalike characters: rn→m, vv→w, 0→o, 1→l, 3→e, 5→s… */
    private fun skeleton(s: String): String =
        s.lowercase(Locale.ROOT).replace("rn", "m").replace("vv", "w").replace("cl", "d")
            .map {
                when (it) {
                    '0' -> 'o'; '1', 'i', '|' -> 'l'; '3' -> 'e'; '4' -> 'a'; '5', '$' -> 's'; '7' -> 't'; '8' -> 'b'; '@' -> 'a'
                    else -> it
                }
            }.filter { it.isLetterOrDigit() }.joinToString("")

    private fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 99
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val c = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    private fun isIp(host: String) =
        host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) || host.contains(':') || host.startsWith("[")

    /** Checks that need no network: domain tricks, scheme, user@host, file type. */
    fun staticFindings(url: String): List<Finding> {
        val out = mutableListOf<Finding>()
        val u = url.trim()
        if (u.startsWith("magnet:", true)) return listOf(Finding(Risk.INFO, "Magnet link: files come from other people (peers), scan them before opening."))
        val parsed = u.toHttpUrlOrNull() ?: return listOf(Finding(Risk.DANGER, "Not a valid web address"))
        val host = parsed.host.lowercase(Locale.ROOT)
        val raw = runCatching { java.net.URI(u).rawAuthority }.getOrNull() ?: ""
        if (raw.contains('@') || parsed.username.isNotEmpty()) {
            out += Finding(Risk.DANGER, "The link hides its real address with user@host tricks — the site is really $host")
        }
        if (!parsed.isHttps) out += Finding(Risk.CAUTION, "Not encrypted (http): the file could be changed on the way")
        if (isIp(host)) out += Finding(Risk.CAUTION, "Uses a bare IP address instead of a domain name")
        if (parsed.port != 80 && parsed.port != 443) out += Finding(Risk.INFO, "Unusual port ${parsed.port}")
        if (host in shorteners || registrable(host) in shorteners) out += Finding(Risk.INFO, "Short link: the real destination is shown below")

        if (!isIp(host)) {
            val labels = host.split('.')
            val tld = labels.last()
            if (tld in riskyTlds) out += Finding(Risk.CAUTION, "The .$tld ending is often used by throw-away and scam sites")
            if (labels.size >= 6) out += Finding(Risk.CAUTION, "Unusually many sub-domains (${labels.size - 2})")
            // International (punycode) names can imitate other sites with lookalike letters.
            if (labels.any { it.startsWith("xn--") }) {
                val uni = runCatching { IDN.toUnicode(host) }.getOrDefault(host)
                val scripts = uni.codePoints().toArray().filter { Character.isLetter(it) }
                    .map { Character.UnicodeScript.of(it) }.toSet()
                if (scripts.size > 1 && Character.UnicodeScript.LATIN in scripts) {
                    out += Finding(Risk.DANGER, "Lookalike letters from different alphabets: $uni")
                } else {
                    out += Finding(Risk.CAUTION, "International domain, shown as $uni — check it's the site you expect")
                }
            }
            val reg = registrable(host)
            if (reg !in legit && host !in legit) {
                val regLabel = reg.substringBefore('.')
                val sk = skeleton(regLabel)
                // Letter/digit swaps (paypa1, g00gle, rnicrosoft) are a classic trick: danger.
                val swapped = brands.firstOrNull { b -> regLabel != b && sk == b }
                // One letter off (gogle, instagran): suspicious, but can be a real word, so only a caution.
                val near = if (swapped == null) brands.firstOrNull { b -> b.length >= 6 && regLabel != b && distance(sk, b) == 1 } else null
                val sub = labels.dropLast(reg.count { it == '.' } + 1)
                val inSub = brands.firstOrNull { b -> sub.any { it == b || it.startsWith("$b-") } || sub.joinToString(".").contains("$b.com") }
                val inName = brands.firstOrNull { b -> b.length >= 5 && b !in genericWords && regLabel.contains(b) && regLabel != b }
                when {
                    swapped != null -> out += Finding(Risk.DANGER, "\"$reg\" imitates $swapped with lookalike characters — possible fake site")
                    inSub != null -> out += Finding(Risk.DANGER, "Pretends to be $inSub, but the site is really $reg")
                    near != null -> out += Finding(Risk.CAUTION, "\"$reg\" is one letter away from $near — make sure it's the real site")
                    inName != null -> out += Finding(Risk.CAUTION, "Uses the name $inName but isn't an official $inName site ($reg)")
                }
            }
        }
        out += fileFindings(Storage.fileNameFrom(null, u, null), null)
        if (u.length > 2000) out += Finding(Risk.INFO, "Very long link")
        return out
    }

    /** Risky file types, double extensions, hidden right-to-left tricks and type mismatches. */
    fun fileFindings(name: String?, mime: String?): List<Finding> {
        if (name.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Finding>()
        if (name.any { it == '‮' || it == '‭' || it == '‏' || it == '⁦' || it == '⁧' }) {
            out += Finding(Risk.DANGER, "The file name contains hidden direction characters that disguise its real type")
        }
        val parts = name.lowercase(Locale.ROOT).split('.')
        val ext = if (parts.size > 1) parts.last() else ""
        val prev = if (parts.size > 2) parts[parts.size - 2] else ""
        if (ext in programExt && prev in harmlessExt) {
            out += Finding(Risk.DANGER, "Double extension: looks like .$prev but is really a .$ext program")
        } else if (ext in programExt && ext != "iso" && ext != "img") {
            out += Finding(Risk.CAUTION, "Program file (.$ext): only install or run it if you trust the source. You can scan it after downloading.")
        }
        val m = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (m != null && m in programMimes && ext in harmlessExt) {
            out += Finding(Risk.DANGER, "Named .$ext but the server says it's a program ($m)")
        }
        return out
    }

    /** Full check: follows redirects, reads the certificate and the file's real name and type. */
    suspend fun check(url: String, headers: Map<String, String> = emptyMap()): LinkReport = withContext(Dispatchers.IO) {
        val findings = mutableListOf<Finding>()
        findings += staticFindings(url)
        if (url.startsWith("magnet:", true) || url.toHttpUrlOrNull() == null) {
            return@withContext LinkReport(url, url, emptyList(), null, findings.distinct(), null, null)
        }
        val client = DownloadEngine.client().newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
        val hops = mutableListOf<Hop>()
        var current = url.trim()
        var cert: CertInfo? = null
        var fileName: String? = null
        var mime: String? = null
        var wasHttps = current.startsWith("https://", true)
        try {
            for (i in 0 until MAX_HOPS) {
                val b = Request.Builder().url(current).header("User-Agent", headers["User-Agent"] ?: HttpDownloader.UA).header("Range", "bytes=0-0")
                headers.forEach { (k, v) ->
                    if (!k.equals("User-Agent", true) && !k.equals("Range", true) && v.isNotBlank() && !v.contains('\n') && !v.contains('\r')) b.header(k, v)
                }
                client.newCall(b.build()).execute().use { r ->
                    hops += Hop(current, r.code)
                    r.handshake?.let { hs ->
                        val x = hs.peerCertificates.firstOrNull() as? X509Certificate
                        if (x != null) cert = CertInfo(
                            subject = cn(x.subjectX500Principal.name),
                            issuer = cn(x.issuerX500Principal.name),
                            validUntil = x.notAfter.time,
                            tls = hs.tlsVersion.javaName,
                            cipher = hs.cipherSuite.javaName,
                        )
                    }
                    if (r.isRedirect) {
                        val loc = r.header("Location") ?: run {
                            current = ""
                            return@use
                        }
                        val next = r.request.url.resolve(loc)
                        if (next == null) {
                            findings += Finding(Risk.DANGER, "Redirects to a non-web address: ${loc.take(80)}")
                            current = ""
                            return@use
                        }
                        val nextStr = next.toString()
                        if (wasHttps && !next.isHttps) findings += Finding(Risk.DANGER, "Redirect drops encryption (https → http)")
                        if (LinkCheck.registrable(next.host) != LinkCheck.registrable(r.request.url.host)) {
                            findings += Finding(Risk.INFO, "Redirects to another site: ${next.host}")
                        }
                        findings += staticFindings(nextStr).filter { it.risk >= Risk.CAUTION }
                        wasHttps = next.isHttps
                        current = nextStr
                    } else {
                        mime = r.header("Content-Type")?.substringBefore(';')?.trim()
                        fileName = Storage.fileNameFrom(r.header("Content-Disposition"), current, mime)
                        if (r.code == 401 || r.code == 403) findings += Finding(Risk.INFO, "The server refused access (HTTP ${r.code}) — the link may need a login or have expired")
                        if (r.code == 404 || r.code == 410) findings += Finding(Risk.CAUTION, "File not found on the server (HTTP ${r.code})")
                        current = ""
                    }
                }
                if (current.isEmpty()) break
                if (i == MAX_HOPS - 1) findings += Finding(Risk.CAUTION, "Too many redirects")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SSLException) {
            findings += Finding(Risk.DANGER, "The site's security certificate is not trusted: ${(e.message ?: "").take(120)}")
        } catch (e: IOException) {
            findings += Finding(Risk.INFO, "Couldn't reach the server: ${(e.message ?: "network error").take(100)}")
        }
        if (hops.size > 5) findings += Finding(Risk.CAUTION, "Goes through ${hops.size - 1} redirects")
        cert?.let { c ->
            val days = (c.validUntil - System.currentTimeMillis()) / 86_400_000L
            if (days in 0..6) findings += Finding(Risk.INFO, "The certificate expires in $days days")
        }
        findings += fileFindings(fileName, mime)
        val last = hops.lastOrNull()?.url ?: url
        val list = findings.distinctBy { it.text }.sortedByDescending { it.risk }
        LinkReport(url, last, hops, cert, list.ifEmpty { listOf(Finding(Risk.SAFE, "No problems found")) }, fileName, mime)
    }

    private fun cn(dn: String): String =
        Regex("""CN=([^,]+)""").find(dn)?.groupValues?.get(1)?.trim() ?: Regex("""O=([^,]+)""").find(dn)?.groupValues?.get(1)?.trim() ?: dn.take(80)

    fun formatDate(ms: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))
}

// ---------------------------------------------------------------------------------------------
// Checksums
// ---------------------------------------------------------------------------------------------

object Checksums {
    fun algoFor(hex: String): String? = when (hex.length) {
        32 -> "MD5"
        40 -> "SHA-1"
        64 -> "SHA-256"
        128 -> "SHA-512"
        else -> null
    }

    suspend fun hash(file: File, algo: String, onProgress: (Float) -> Unit = {}): String = withContext(Dispatchers.IO) {
        val md = MessageDigest.getInstance(algo)
        val total = file.length().coerceAtLeast(1)
        var read = 0L
        FileInputStream(file).use { input ->
            val buf = ByteArray(256 * 1024)
            var last = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                read += n
                if (read - last > 8L * 1024 * 1024) {
                    last = read
                    onProgress((read.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Compares a file with an expected checksum. Returns (matches, message). */
    suspend fun verify(file: File, expected: String): Pair<Boolean, String> {
        val clean = TaskStore.cleanHash(expected) ?: return false to "Not a valid MD5 / SHA-1 / SHA-256 / SHA-512 checksum"
        val algo = algoFor(clean)!!
        val actual = hash(file, algo)
        val ok = MessageDigest.isEqual(actual.toByteArray(), clean.toByteArray())
        return ok to if (ok) "$algo matches ✓" else "$algo does NOT match — the file is damaged or was changed.\nExpected $clean\nGot      $actual"
    }

    /**
     * Looks for a checksum the site publishes next to the file: name.sha256, name.sha512, name.md5
     * or a SHA256SUMS list in the same folder. Small text files only (≤ 64 KB).
     * Returns (hex, where it came from) or null.
     */
    suspend fun findPublished(url: String, fileName: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val base = url.substringBefore('#').substringBefore('?')
        val parsed = base.toHttpUrlOrNull() ?: return@withContext null
        val dir = base.substringBeforeLast('/') + "/"
        val urlName = base.substringAfterLast('/')
        val candidates = listOf("$base.sha256", "$base.sha512", "${dir}SHA256SUMS", "$base.md5")
        val client = DownloadEngine.client().newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
        for (c in candidates) {
            val text: String? = try {
                client.newCall(Request.Builder().url(c).header("User-Agent", HttpDownloader.UA).build()).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val type = r.header("Content-Type") ?: ""
                    if (type.contains("html", true)) return@use null
                    val body = r.body ?: return@use null
                    if (body.contentLength() > 64 * 1024) return@use null
                    val bytes = body.byteStream().use { s -> s.readNBytesCompat(64 * 1024 + 1) }
                    if (bytes.size > 64 * 1024) null else String(bytes, Charsets.UTF_8)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (text == null) continue
            val hex = pick(text, setOf(fileName, urlName)) ?: continue
            if (parsed.host.isNotBlank()) return@withContext hex to c.substringAfterLast('/')
        }
        null
    }

    /** Finds the checksum for our file in a checksum file (one hash, or "hash  name" lines). */
    private fun pick(text: String, names: Set<String>): String? {
        val re = Regex("""\b([0-9a-fA-F]{128}|[0-9a-fA-F]{64}|[0-9a-fA-F]{40}|[0-9a-fA-F]{32})\b""")
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val withName = lines.firstOrNull { l -> names.any { n -> n.isNotBlank() && (l.endsWith(" $n") || l.endsWith("*$n") || l.contains("($n)")) } }
        if (withName != null) return re.find(withName)?.value?.lowercase(Locale.ROOT)
        val all = lines.mapNotNull { re.find(it)?.value }
        return if (all.size == 1) all.first().lowercase(Locale.ROOT) else null
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

// ---------------------------------------------------------------------------------------------
// File scan: VirusTotal (hash lookup only) + APK inspector
// ---------------------------------------------------------------------------------------------

data class ScanResult(val level: Int, val text: String, val sha256: String)

object FileScan {
    fun virusTotalPage(sha256: String) = "https://www.virustotal.com/gui/file/$sha256"

    /**
     * Looks the file's SHA-256 up on VirusTotal with the user's own API key.
     * Only the hash is sent — never the file. level: 1 clean, -1 flagged, 0 unknown / error.
     */
    suspend fun virusTotal(file: File, apiKey: String): ScanResult = withContext(Dispatchers.IO) {
        val sha = Checksums.hash(file, "SHA-256")
        if (!SettingsStore.isValidVtKey(apiKey)) return@withContext ScanResult(0, "Add your free VirusTotal API key in Settings › Security", sha)
        val req = Request.Builder().url("https://www.virustotal.com/api/v3/files/$sha")
            .header("x-apikey", apiKey).header("Accept", "application/json").build()
        val client = DownloadEngine.client().newBuilder().callTimeout(30, TimeUnit.SECONDS).build()
        try {
            client.newCall(req).execute().use { r ->
                when (r.code) {
                    404 -> ScanResult(0, "Not known to VirusTotal yet (never scanned). Unknown doesn't mean safe.", sha)
                    401, 403 -> ScanResult(0, "VirusTotal rejected the API key", sha)
                    429 -> ScanResult(0, "VirusTotal limit reached — try again in a minute", sha)
                    200 -> {
                        val body = r.body?.string()?.take(4_000_000) ?: ""
                        val attrs = JSONObject(body).optJSONObject("data")?.optJSONObject("attributes")
                        val stats = attrs?.optJSONObject("last_analysis_stats")
                        val bad = stats?.optInt("malicious", 0) ?: 0
                        val sus = stats?.optInt("suspicious", 0) ?: 0
                        val total = listOf("malicious", "suspicious", "undetected", "harmless").map { k -> stats?.optInt(k, 0) ?: 0 }.sum()
                        val label = attrs?.optJSONObject("popular_threat_classification")?.optString("suggested_threat_label", "")?.takeIf { it.isNotBlank() }
                        when {
                            bad > 0 -> ScanResult(-1, "⚠ Flagged as malicious by $bad of $total scanners" + (label?.let { " ($it)" } ?: ""), sha)
                            sus > 0 -> ScanResult(-1, "⚠ Flagged as suspicious by $sus of $total scanners", sha)
                            total > 0 -> ScanResult(1, "Clean: none of $total scanners flagged it", sha)
                            else -> ScanResult(0, "VirusTotal has no results for this file yet", sha)
                        }
                    }
                    else -> ScanResult(0, "VirusTotal replied ${r.code}", sha)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ScanResult(0, "Couldn't reach VirusTotal: ${(e.message ?: "network error").take(80)}", sha)
        }
    }
}

data class ApkReport(
    val packageName: String,
    val appName: String,
    val version: String,
    val minSdk: Int,
    val targetSdk: Int,
    val signers: List<String>,
    val signerName: String,
    val permissions: List<Pair<String, Boolean>>,
    val findings: List<Finding>,
)

/** Reads an APK before you install it: who signed it, what it asks for, and whether it matches the app you already have. */
object ApkInspector {
    private val highRisk = setOf(
        "android.permission.READ_SMS", "android.permission.RECEIVE_SMS", "android.permission.SEND_SMS",
        "android.permission.REQUEST_INSTALL_PACKAGES", "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.BIND_ACCESSIBILITY_SERVICE", "android.permission.BIND_DEVICE_ADMIN",
        "android.permission.READ_CALL_LOG", "android.permission.PROCESS_OUTGOING_CALLS", "android.permission.CALL_PHONE",
        "android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.QUERY_ALL_PACKAGES", "android.permission.PACKAGE_USAGE_STATS",
        "android.permission.WRITE_SETTINGS", "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", "android.permission.READ_CONTACTS",
        "android.permission.RECORD_AUDIO", "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.CAMERA", "android.permission.REQUEST_DELETE_PACKAGES", "android.permission.READ_PHONE_STATE",
    )

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        else pm.getPackageArchiveInfo(path, flags)

    @SuppressLint("PackageManagerGetSignatures")
    suspend fun inspect(ctx: Context, file: File): ApkReport = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val info = archiveInfo(pm, file.absolutePath, PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException("This isn't a readable APK (damaged, split bundle or not an app)")
        val ai = info.applicationInfo
        ai?.sourceDir = file.absolutePath
        ai?.publicSourceDir = file.absolutePath
        val label = runCatching { ai?.let { pm.getApplicationLabel(it).toString() } }.getOrNull() ?: info.packageName
        val si = info.signingInfo
        val certs: Array<android.content.pm.Signature> = when {
            si == null -> emptyArray()
            si.hasMultipleSigners() -> si.apkContentsSigners
            else -> si.signingCertificateHistory
        } ?: emptyArray()
        val x509 = certs.mapNotNull { s ->
            runCatching { CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(s.toByteArray())) as X509Certificate }.getOrNull()
        }
        val sha = certs.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(":") { "%02X".format(it) } }
        val signerName = x509.lastOrNull()?.subjectX500Principal?.name ?: "Unknown"
        val findings = mutableListOf<Finding>()
        if (certs.isEmpty()) findings += Finding(Risk.DANGER, "Not signed — Android won't install it, and it may have been tampered with")
        if (signerName.contains("Android Debug", true)) findings += Finding(Risk.CAUTION, "Signed with a debug (test) key, not a release key")

        // Same developer as the installed app? (Only apps Android lets DDM see can be compared.)
        val installed = runCatching { pm.getPackageInfo(info.packageName, 0) }.getOrNull()
        if (installed != null && certs.isNotEmpty()) {
            val same = certs.all { c -> runCatching { pm.hasSigningCertificate(info.packageName, c.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }.getOrDefault(false) }
            findings += if (same) Finding(Risk.SAFE, "Same developer as your installed $label (${installed.versionName ?: ""})")
            else Finding(Risk.DANGER, "Signed by a DIFFERENT developer than your installed $label — likely a fake or modified copy")
        } else {
            findings += Finding(Risk.INFO, "Not installed on this phone (or hidden by Android), so there's no copy to compare with")
        }
        val target = ai?.targetSdkVersion ?: 0
        if (target in 1..22) findings += Finding(Risk.CAUTION, "Built for very old Android (target $target): gets every permission at install")

        val perms = (info.requestedPermissions ?: emptyArray()).map { p ->
            val dangerous = p in highRisk || runCatching {
                pm.getPermissionInfo(p, 0).protection == PermissionInfo.PROTECTION_DANGEROUS
            }.getOrDefault(false)
            p to dangerous
        }.sortedByDescending { it.second }
        val risky = perms.filter { it.first in highRisk }.map { it.first.substringAfterLast('.') }
        if (risky.isNotEmpty()) findings += Finding(Risk.CAUTION, "Asks for sensitive access: ${risky.take(8).joinToString(", ")}")
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        ApkReport(
            packageName = info.packageName,
            appName = label,
            version = "${info.versionName ?: "?"} ($code)",
            minSdk = ai?.minSdkVersion ?: 0,
            targetSdk = target,
            signers = sha,
            signerName = signerName,
            permissions = perms,
            findings = findings.sortedByDescending { it.risk },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Metadata remover
// ---------------------------------------------------------------------------------------------

object MetaStrip {
    private val imageExt = setOf("jpg", "jpeg", "png", "webp")
    private val mediaExt = setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm", "m4a", "mp3", "aac", "flac", "ogg", "opus")

    fun supports(name: String) = Storage.ext(name) in imageExt || Storage.ext(name) in mediaExt

    /** What a photo / video carries (GPS, camera, date…), for the report. */
    fun describe(file: File): List<String> {
        val ext = Storage.ext(file.name)
        val found = mutableListOf<String>()
        if (ext in imageExt) runCatching {
            val e = android.media.ExifInterface(file.absolutePath)
            // getLatLong() with no arguments arrived in Android 10; this overload goes back to
            // Android 9 and earlier, which is what DDM now supports.
            @Suppress("DEPRECATION")
            if (e.getLatLong(FloatArray(2))) found += "GPS location"
            val cam = listOfNotNull(e.getAttribute(android.media.ExifInterface.TAG_MAKE), e.getAttribute(android.media.ExifInterface.TAG_MODEL))
                .joinToString(" ").trim()
            if (cam.isNotBlank()) found += "camera ($cam)"
            if (e.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL) != null || e.getAttribute(android.media.ExifInterface.TAG_DATETIME) != null) found += "date taken"
            if (e.getAttribute(android.media.ExifInterface.TAG_SOFTWARE) != null) found += "software"
            if (e.getAttribute(android.media.ExifInterface.TAG_ARTIST) != null) found += "author"
        }
        if (ext in mediaExt) runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.absolutePath)
                if (!r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION).isNullOrBlank()) found += "GPS location"
                if (!r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE).isNullOrBlank()) found += "date"
                if (!r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR).isNullOrBlank() ||
                    !r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).isNullOrBlank()
                ) found += "author / artist"
                if (!r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).isNullOrBlank()) found += "title"
            } finally {
                runCatching { r.release() }
            }
        }
        return found
    }

    /**
     * Removes metadata from [file] in place (written to a temp file first, then swapped in, so a
     * failure never damages the original). Returns a short summary.
     */
    suspend fun stripInPlace(ctx: Context, file: File): String = withContext(Dispatchers.IO) {
        val ext = Storage.ext(file.name)
        if (!supports(file.name)) throw IOException("Only photos (JPG, PNG, WebP) and videos / audio can be cleaned")
        val before = describe(file)
        val tmp = File(file.parentFile, ".clean_${System.nanoTime()}." + ext)
        try {
            when (ext) {
                "jpg", "jpeg" -> {
                    val orientation = runCatching {
                        android.media.ExifInterface(file.absolutePath).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
                    }.getOrDefault(1)
                    writeAtomic(tmp, stripJpeg(readSmall(file), orientation))
                }
                "png" -> writeAtomic(tmp, stripPng(readSmall(file)))
                "webp" -> writeAtomic(tmp, stripWebp(readSmall(file)))
                else -> Ffmpeg.stripMetadata(ctx, file, tmp)
            }
            if (!tmp.isFile || tmp.length() == 0L) throw IOException("Cleaning produced an empty file")
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } finally {
            tmp.delete()
        }
        if (before.isEmpty()) "No personal metadata found — file cleaned anyway"
        else "Removed: " + before.joinToString(", ")
    }

    /** Cleans a copy (used by the Security center for files picked from anywhere). */
    suspend fun stripCopy(ctx: Context, input: ToolInput): Pair<File, String> = withContext(Dispatchers.IO) {
        val out = Storage.unique(Storage.dir(ctx, "Cleaned"), Storage.sanitize(input.name))
        input.open().use { s -> out.outputStream().use { s.copyTo(it) } }
        try {
            out to stripInPlace(ctx, out)
        } catch (e: Exception) {
            out.delete()
            throw e
        }
    }

    private fun readSmall(f: File): ByteArray {
        if (f.length() > 64L * 1024 * 1024) throw IOException("Image too large (over 64 MB)")
        return f.readBytes()
    }

    private fun writeAtomic(f: File, data: ByteArray) {
        f.outputStream().use { it.write(data); it.fd.sync() }
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

    private fun startsWithAscii(b: ByteArray, at: Int, s: String): Boolean =
        at + s.length <= b.size && s.indices.all { b[at + it] == s[it].code.toByte() }

    /** Minimal EXIF block with only the orientation, so the photo isn't shown sideways. */
    private fun orientationExif(orientation: Int): ByteArray {
        val o = orientation.coerceIn(1, 8)
        val payload = byteArrayOf(
            'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8,
            0, 1, // one entry
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, o.toByte(), 0, 0, // Orientation, SHORT, 1, value
            0, 0, 0, 0, // no next IFD
        )
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte()) + payload
    }

    /** JPEG: drops EXIF/XMP (APP1), IPTC (APP13), other APPn and comments; keeps JFIF, ICC colour profile and Adobe. */
    fun stripJpeg(b: ByteArray, orientation: Int): ByteArray {
        if (b.size < 4 || u8(b, 0) != 0xFF || u8(b, 1) != 0xD8) throw IOException("Not a JPEG file")
        val out = ByteArrayOutputStream(b.size)
        out.write(b, 0, 2)
        var exifDone = orientation !in 2..8
        var i = 2
        while (i < b.size) {
            if (u8(b, i) != 0xFF) throw IOException("Damaged JPEG")
            if (i + 1 >= b.size) throw IOException("Damaged JPEG")
            val m = u8(b, i + 1)
            if (m == 0xFF) { i++; continue } // fill byte
            if (m == 0xD8 || m == 0x01 || m in 0xD0..0xD7) { out.write(b, i, 2); i += 2; continue }
            if (m == 0xD9) { out.write(b, i, 2); break }
            if (!exifDone && m != 0xE0) {
                out.write(orientationExif(orientation))
                exifDone = true
            }
            if (m == 0xDA) {
                // Start of image data: everything from here is pixels — copy as is.
                out.write(b, i, b.size - i)
                break
            }
            if (i + 4 > b.size) throw IOException("Damaged JPEG")
            val len = (u8(b, i + 2) shl 8) or u8(b, i + 3)
            if (len < 2 || i + 2 + len > b.size) throw IOException("Damaged JPEG")
            val keep = when (m) {
                0xE0 -> true
                0xE2 -> startsWithAscii(b, i + 4, "ICC_PROFILE")
                0xEE -> startsWithAscii(b, i + 4, "Adobe")
                in 0xE1..0xEF -> false
                0xFE -> false
                else -> true
            }
            if (keep) out.write(b, i, 2 + len)
            i += 2 + len
        }
        return out.toByteArray()
    }

    /** PNG: drops text, EXIF and time chunks. */
    fun stripPng(b: ByteArray): ByteArray {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        if (b.size < 8 || !b.copyOfRange(0, 8).contentEquals(sig)) throw IOException("Not a PNG file")
        val drop = setOf("tEXt", "zTXt", "iTXt", "eXIf", "tIME")
        val out = ByteArrayOutputStream(b.size)
        out.write(b, 0, 8)
        var i = 8
        while (i + 12 <= b.size) {
            val len = ((u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)).toLong() and 0xFFFFFFFFL
            if (len > b.size - i - 12L) throw IOException("Damaged PNG")
            val type = String(b, i + 4, 4, Charsets.US_ASCII)
            val total = 12 + len.toInt()
            if (type !in drop) out.write(b, i, total)
            i += total
            if (type == "IEND") break
        }
        return out.toByteArray()
    }

    /** WebP: drops EXIF and XMP chunks and clears their flags. */
    fun stripWebp(b: ByteArray): ByteArray {
        if (b.size < 12 || !startsWithAscii(b, 0, "RIFF") || !startsWithAscii(b, 8, "WEBP")) throw IOException("Not a WebP file")
        val out = ByteArrayOutputStream(b.size)
        out.write(b, 0, 12)
        var i = 12
        while (i + 8 <= b.size) {
            val fourcc = String(b, i, 4, Charsets.US_ASCII)
            val size = (u8(b, i + 4) or (u8(b, i + 5) shl 8) or (u8(b, i + 6) shl 16) or (u8(b, i + 7) shl 24)).toLong() and 0xFFFFFFFFL
            val padded = size + (size and 1)
            if (padded > b.size - i - 8L) throw IOException("Damaged WebP")
            val total = 8 + padded.toInt()
            when (fourcc) {
                "EXIF", "XMP " -> Unit
                "VP8X" -> {
                    val chunk = b.copyOfRange(i, i + total)
                    if (chunk.size > 8) chunk[8] = (chunk[8].toInt() and 0x08.inv() and 0x04.inv()).toByte()
                    out.write(chunk)
                }
                else -> out.write(b, i, total)
            }
            i += total
        }
        val res = out.toByteArray()
        val riff = res.size - 8
        res[4] = (riff and 0xFF).toByte()
        res[5] = ((riff shr 8) and 0xFF).toByte()
        res[6] = ((riff shr 16) and 0xFF).toByte()
        res[7] = ((riff shr 24) and 0xFF).toByte()
        return res
    }
}

// ---------------------------------------------------------------------------------------------
// After every download
// ---------------------------------------------------------------------------------------------

object Security {
    private val verifyExt = setOf(
        "zip", "7z", "rar", "tar", "gz", "tgz", "xz", "bz2", "zst", "iso", "img", "apk", "xapk", "apks", "exe", "msi", "dmg",
        "deb", "rpm", "appimage", "bin", "jar",
    )
    private val scanExt = setOf("apk", "xapk", "apks", "apkm", "exe", "msi", "dmg", "deb", "rpm", "appimage", "bin", "jar", "bat", "sh", "zip", "7z", "rar")

    /** Runs the enabled checks on a finished download. Never throws. */
    suspend fun afterDownload(ctx: Context, t: DownloadTask, file: File, s: AppSettings) {
        if (!file.isFile) return
        val ext = Storage.ext(file.name)
        // 1. Checksum: the one you entered, or one the site publishes for archives and programs.
        runCatching {
            val expected = t.expectedHash
            if (expected != null) {
                val (ok, msg) = Checksums.verify(file, expected)
                DownloadEngine.setSecurity(t.id, hashVerified = if (ok) 1 else -1, hashInfo = msg)
                if (!ok) warn(ctx, t, "Checksum doesn't match", "The file is damaged or was changed. Don't open it.")
            } else if (s.autoVerifyHash && t.kind == TaskKind.HTTP && ext in verifyExt && file.length() >= 1024 * 1024) {
                val pub = Checksums.findPublished(t.url, file.name)
                if (pub != null) {
                    val (ok, msg) = Checksums.verify(file, pub.first)
                    DownloadEngine.setSecurity(t.id, hashVerified = if (ok) 1 else -1, hashInfo = "$msg (from ${pub.second})")
                    if (!ok) warn(ctx, t, "Checksum doesn't match", "The site publishes a different checksum. The file may be damaged or tampered with.")
                }
            }
        }
        // 2. Remove location / camera details from photos and videos.
        if (s.autoStripMetadata && MetaStrip.supports(file.name)) {
            runCatching { MetaStrip.stripInPlace(ctx, file) }
                .onSuccess { DownloadEngine.setSecurity(t.id, metaInfo = it) }
                .onFailure { DownloadEngine.setSecurity(t.id, metaInfo = "Couldn't clean metadata: ${it.message?.take(80)}") }
        }
        // 3. Programs: VirusTotal hash lookup (only when you added your key and turned it on).
        if (s.autoScanPrograms && SettingsStore.isValidVtKey(s.vtApiKey) && ext in scanExt) {
            runCatching { FileScan.virusTotal(file, s.vtApiKey) }.onSuccess { r ->
                DownloadEngine.setSecurity(t.id, scanLevel = r.level, scanInfo = r.text)
                if (r.level < 0) warn(ctx, t, "Possible malware", r.text)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun warn(ctx: Context, t: DownloadTask, title: String, text: String) {
        if (!Notifications.canPost(ctx)) return
        val name = if (t.toVault) DownloadEngine.PRIVATE_TITLE else t.title
        val n = NotificationCompat.Builder(ctx, Notifications.CH_DONE)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(0xFFFF6B6B.toInt())
            .setContentTitle("⚠ $title")
            .setContentText(name)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$name\n$text"))
            .setContentIntent(Notifications.openApp(ctx))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(9000 + (t.id.hashCode() and 0xFFFF), n) }
    }
}
