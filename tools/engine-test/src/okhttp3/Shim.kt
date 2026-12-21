// Minimal stand-in for the parts of OkHttp that HttpDownloader uses, built on HttpURLConnection.
// Lets the real HttpDownloader.kt run on a plain JVM for testing. Each client is tagged with the
// "network" it represents (X-Net header), and can be switched off to simulate losing that network.
package okhttp3

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class HttpUrlLike(private val s: String) {
    override fun toString() = s
}

class Request private constructor(val url: HttpUrlLike, val headers: Map<String, String>) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
    fun newBuilder() = Builder().also { b -> b.u = url.toString(); b.h.putAll(headers) }

    class Builder {
        internal var u: String = ""
        internal val h = LinkedHashMap<String, String>()
        fun url(url: String) = apply { u = url }
        fun header(name: String, value: String) = apply {
            h.keys.firstOrNull { it.equals(name, true) }?.let { h.remove(it) }
            h[name] = value
        }
        fun build() = Request(HttpUrlLike(u), LinkedHashMap(h))
    }
}

class ResponseBody(private val stream: InputStream?, private val len: Long) {
    fun byteStream(): InputStream = stream ?: InputStream.nullInputStream()
    fun contentLength() = len
}

class Response(
    val request: Request,
    val code: Int,
    private val conn: HttpURLConnection,
    val body: ResponseBody?,
) : Closeable {
    val isSuccessful get() = code in 200..299
    fun header(name: String): String? = conn.getHeaderField(name)
    override fun close() {
        runCatching { body?.byteStream()?.close() }
        conn.disconnect()
    }
}

class Call(private val client: OkHttpClient, private val req: Request) {
    fun execute(): Response {
        if (!client.alive) throw IOException("network ${client.net} is down")
        val c = URL(req.url.toString()).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 10000
        c.instanceFollowRedirects = true
        req.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.setRequestProperty("X-Net", client.net)
        val code = c.responseCode
        val stream = try { if (code >= 400) c.errorStream else c.inputStream } catch (e: IOException) { null }
        return Response(req, code, c, ResponseBody(stream, c.contentLengthLong))
    }
}

class OkHttpClient(val net: String = "wifi") {
    @Volatile
    var alive = true
    fun newCall(r: Request) = Call(this, r)
}
