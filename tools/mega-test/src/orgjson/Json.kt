// Small stand-in for Android's org.json (JSONObject / JSONArray) for JVM tests.
package org.json

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray as KArr
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject as KObj
import kotlinx.serialization.json.JsonPrimitive

class JSONException(msg: String) : RuntimeException(msg)

private fun conv(e: JsonElement): Any? = when (e) {
    is KObj -> JSONObject(e.mapValues { conv(it.value) })
    is KArr -> JSONArray(e.map { conv(it) })
    is JsonNull -> null
    is JsonPrimitive -> if (e.isString) e.content else (e.content.toLongOrNull() ?: e.content.toDoubleOrNull() ?: e.content.toBooleanStrictOrNull())
}

private fun quote(s: String) = buildString {
    append('"')
    s.forEach { c -> when (c) { '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); else -> append(c) } }
    append('"')
}

private fun ser(v: Any?): String = when (v) {
    null -> "null"
    is String -> quote(v)
    is JSONObject, is JSONArray -> v.toString()
    else -> v.toString()
}

class JSONObject(init: Map<String, Any?> = emptyMap()) {
    private val m = LinkedHashMap<String, Any?>(init)
    constructor(text: String) : this(
        (try { Json.parseToJsonElement(text) } catch (e: Exception) { throw JSONException(e.message ?: "bad json") })
            .let { (conv(it) as? JSONObject ?: throw JSONException("not an object")).m }
    )
    fun put(k: String, v: Any?) = apply { m[k] = v }
    fun opt(k: String): Any? = m[k]
    fun has(k: String) = m.containsKey(k)
    fun optString(k: String, d: String = ""): String = m[k]?.toString() ?: d
    fun optLong(k: String, d: Long = 0): Long = (m[k] as? Number)?.toLong() ?: m[k]?.toString()?.toLongOrNull() ?: d
    fun optInt(k: String, d: Int = 0): Int = optLong(k, d.toLong()).toInt()
    fun optJSONArray(k: String): JSONArray? = m[k] as? JSONArray
    override fun toString() = m.entries.joinToString(",", "{", "}") { quote(it.key) + ":" + ser(it.value) }
}

class JSONArray(init: List<Any?> = emptyList()) {
    private val l = ArrayList<Any?>(init)
    constructor(text: String) : this(
        (try { Json.parseToJsonElement(text) } catch (e: Exception) { throw JSONException(e.message ?: "bad json") })
            .let { (conv(it) as? JSONArray ?: throw JSONException("not an array")).l }
    )
    fun put(v: Any?) = apply { l += v }
    fun get(i: Int): Any = l.getOrNull(i) ?: throw JSONException("no index $i")
    fun length() = l.size
    fun optString(i: Int): String = l.getOrNull(i)?.toString() ?: ""
    fun optJSONObject(i: Int): JSONObject? = l.getOrNull(i) as? JSONObject
    override fun toString() = l.joinToString(",", "[", "]") { ser(it) }
}
