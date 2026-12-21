// Minimal stand-in for the parts of OkHttp that DDM's MEGA code (and HttpDownloader) use, built on
// HttpURLConnection, so the real Mega.kt / MegaDownloader.kt run on a plain JVM for testing.
package okhttp3

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class HttpUrlLike(private val s: String) {
    override fun toString() = s
}

class MediaType(val value: String) {
    companion object {
        fun String.toMediaType() = MediaType(this)
    }
}

class RequestBody(val bytes: ByteArray, val type: MediaType?) {
    companion object {
        fun String.toRequestBody(contentType: MediaType? = null) = RequestBody(toByteArray(), contentType)
    }
}

class Request private constructor(val url: HttpUrlLike, val headers: Map<String, String>, val body: RequestBody?) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
    fun newBuilder() = Builder().also { b -> b.u = url.toString(); b.h.putAll(headers); b.body = body }

    class Builder {
        internal var u: String = ""
        internal val h = LinkedHashMap<String, String>()
        internal var body: RequestBody? = null
        fun url(url: String) = apply { u = url }
        fun header(name: String, value: String) = apply {
            h.keys.firstOrNull { it.equals(name, true) }?.let { h.remove(it) }
            h[name] = value
        }
        fun post(b: RequestBody) = apply { body = b }
        fun build() = Request(HttpUrlLike(u), LinkedHashMap(h), body)
    }
}

class ResponseBody(private val stream: InputStream?, private val len: Long) {
    fun byteStream(): InputStream = stream ?: InputStream.nullInputStream()
    fun contentLength() = len
    fun string(): String = byteStream().readBytes().toString(Charsets.UTF_8)
}

class Response(val request: Request, val code: Int, private val conn: HttpURLConnection, val body: ResponseBody?) : Closeable {
    val isSuccessful get() = code in 200..299
    fun header(name: String): String? = conn.getHeaderField(name)
    override fun close() {
        runCatching { body?.byteStream()?.close() }
        conn.disconnect()
    }
}

class Call(private val client: OkHttpClient, private val req: Request) {
    fun execute(): Response {
        // Test redirect: the real code talks to https://g.api.mega.co.nz only through Mega.apiBase.
        val c = URL(req.url.toString()).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 10000
        req.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        req.body?.let { b ->
            c.requestMethod = "POST"
            c.doOutput = true
            b.type?.let { c.setRequestProperty("Content-Type", it.value) }
            c.outputStream.use { it.write(b.bytes) }
        }
        val code = c.responseCode
        val stream = try { if (code >= 400) c.errorStream else c.inputStream } catch (e: IOException) { null }
        return Response(req, code, c, ResponseBody(stream, c.contentLengthLong))
    }
}

class OkHttpClient {
    fun newCall(r: Request) = Call(this, r)
}
