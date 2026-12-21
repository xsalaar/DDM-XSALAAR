package com.dedseec.ddm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class DuplicateGroup(val size: Long, val files: List<File>) {
    /** Space freed by keeping only one copy. */
    val wasted get() = size * (files.size - 1)
}

/** Finds files with identical content inside Download/DDM (same size, then same SHA-256). */
object Duplicates {
    suspend fun scan(ctx: Context, onProgress: (Float) -> Unit): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val root = Storage.baseDir(ctx)
        val files = root.walkTopDown().maxDepth(6).filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") }.toList()
        val bySize = files.groupBy { it.length() }.filter { it.value.size > 1 }
        val total = bySize.values.sumOf { it.size }.coerceAtLeast(1)
        var done = 0
        val groups = mutableListOf<DuplicateGroup>()
        for ((size, same) in bySize) {
            val byHash = same.groupBy { f ->
                currentCoroutineContext().ensureActive()
                done++
                onProgress(done.toFloat() / total)
                runCatching { sha256(f) }.getOrNull()
            }
            byHash.forEach { (hash, list) ->
                if (hash != null && list.size > 1) groups += DuplicateGroup(size, list.sortedByDescending { it.lastModified() })
            }
        }
        groups.sortedByDescending { it.wasted }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Deletes only files inside DDM's own folders. Returns bytes freed. */
    fun delete(ctx: Context, files: List<File>): Long {
        var freed = 0L
        files.forEach { f ->
            if (Storage.isOwned(ctx, f) && f.isFile) {
                val len = f.length()
                if (f.delete()) freed += len
            }
        }
        return freed
    }
}
