package com.dedseec.ddm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Private vault: files moved here live in DDM's private app storage, invisible to the gallery,
 * file managers and other apps, and are only shown after fingerprint / face / screen-lock check.
 * Note: uninstalling DDM deletes the vault, so move files out first.
 */
object Vault {
    fun dir(ctx: Context): File = File(ctx.filesDir, "vault").apply { mkdirs() }

    /** The harmless vault shown after the decoy PIN. */
    fun decoyDir(ctx: Context): File = File(ctx.filesDir, "vault_decoy").apply { mkdirs() }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun listIn(dir: File): List<File> =
        dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Copies a file picked from anywhere into a vault folder (the original stays where it was). */
    suspend fun importInto(ctx: Context, target: File, input: ToolInput): File = withContext(Dispatchers.IO) {
        val root = target.canonicalPath
        if (root != dir(ctx).canonicalPath && root != decoyDir(ctx).canonicalPath) throw IOException("Not a vault")
        val dest = Storage.unique(target, Storage.sanitize(input.name))
        try {
            input.open().use { s -> dest.outputStream().use { s.copyTo(it) } }
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        dest
    }

    /** Moves a downloaded file into the vault. Only DDM's own files can be moved. */
    suspend fun moveIn(ctx: Context, path: String): File = withContext(Dispatchers.IO) {
        val src = File(path)
        if (!src.isFile || !Storage.isOwned(ctx, src)) throw IOException("Only finished files from DDM can go to the vault")
        val dest = Storage.unique(dir(ctx), src.name)
        if (!src.renameTo(dest)) {
            src.copyTo(dest)
            src.delete()
        }
        dest
    }

    /** Moves a vault file back to Download/DDM/Restored. */
    suspend fun moveOut(ctx: Context, file: File): File = withContext(Dispatchers.IO) {
        if (!isInVault(ctx, file)) throw IOException("Not a vault file")
        val dest = Storage.unique(Storage.dir(ctx, "Restored"), file.name)
        file.copyTo(dest)
        file.delete()
        Storage.scan(ctx, dest)
        dest
    }

    fun delete(ctx: Context, file: File) {
        if (isInVault(ctx, file)) file.delete()
    }

    fun isInVault(ctx: Context, file: File): Boolean {
        val roots = listOf(dir(ctx), decoyDir(ctx)).map { it.canonicalPath + File.separator }
        return runCatching { file.canonicalPath.let { p -> roots.any { p.startsWith(it) } } }.getOrDefault(false)
    }
}
