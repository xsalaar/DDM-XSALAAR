// Stand-ins for the Android-only Storage helpers the engine code touches (same logic as engine/Storage.kt).
package com.dedseec.ddm.engine

object Storage {
    fun fileNameFrom(cd: String?, url: String, mime: String?): String = url.substringAfterLast('/').substringBefore('?').ifBlank { "download" }
    fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(150).ifBlank { "download" }
}
