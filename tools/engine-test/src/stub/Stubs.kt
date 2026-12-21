// Stand-ins for the Android-only pieces HttpDownloader touches (file name helper, Segment model).
package com.dedseec.ddm.engine

object Storage {
    fun fileNameFrom(cd: String?, url: String, mime: String?): String = url.substringAfterLast('/').substringBefore('?').ifBlank { "download" }
}
