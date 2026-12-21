package com.dedseec.ddm.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class StatusItem(val uri: Uri, val name: String, val isVideo: Boolean, val modified: Long, val size: Long)

/**
 * WhatsApp + WhatsApp Business status saver.
 *
 * Where statuses live:
 *  - Android 11+:  Android/media/com.whatsapp/WhatsApp/Media/.Statuses
 *                  Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses
 *  - Android 10:   WhatsApp/Media/.Statuses and WhatsApp Business/Media/.Statuses
 *    (newer WhatsApp versions also use the Android/media path on Android 10)
 *
 * Android 11+ blocks direct access to those folders, so the user grants access once through
 * the system folder picker, which DDM opens right at the statuses folder. Each app keeps its
 * own permission, so both can be used side by side.
 */
object StatusRepo {
    private const val PREFS = "ddm_status"
    private const val AUTHORITY = "com.android.externalstorage.documents"

    enum class App(val label: String, val pkg: String, val docIdNew: String, val docIdOld: String) {
        WHATSAPP(
            "WhatsApp", "com.whatsapp",
            "primary:Android/media/com.whatsapp/WhatsApp/Media/.Statuses",
            "primary:WhatsApp/Media/.Statuses",
        ),
        BUSINESS(
            "WA Business", "com.whatsapp.w4b",
            "primary:Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses",
            "primary:WhatsApp Business/Media/.Statuses",
        ),
    }

    fun isInstalled(ctx: Context, app: App): Boolean = try {
        ctx.packageManager.getPackageInfo(app.pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun openApp(ctx: Context, app: App) {
        ctx.packageManager.getLaunchIntentForPackage(app.pkg)?.let {
            runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** Where the folder picker should open. */
    fun initialUri(app: App): Uri {
        val docId = if (Build.VERSION.SDK_INT >= 30) app.docIdNew else app.docIdOld
        return DocumentsContract.buildDocumentUri(AUTHORITY, docId)
    }

    fun savedTree(ctx: Context, app: App): Uri? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(app.name, null)?.let(Uri::parse)
            ?.takeIf { uri -> ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } }

    /** Saves the picked folder. Returns false if it isn't a statuses folder. */
    fun saveTree(ctx: Context, app: App, uri: Uri): Boolean {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return false
        if (!docId.endsWith(".Statuses")) return false
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(app.name, uri.toString()).apply()
        return true
    }

    fun forget(ctx: Context, app: App) {
        val uri = savedTree(ctx, app)
        if (uri != null) runCatching { ctx.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(app.name).apply()
    }

    /** Lists statuses quickly with one query (DocumentFile is much slower for big folders). */
    suspend fun list(ctx: Context, app: App): List<StatusItem> = withContext(Dispatchers.IO) {
        val tree = savedTree(ctx, app) ?: return@withContext emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = mutableListOf<StatusItem>()
        ctx.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (name.startsWith(".") || !(Storage.isImage(name) || Storage.isVideo(name))) continue
                out += StatusItem(
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId),
                    name = name,
                    isVideo = Storage.isVideo(name),
                    modified = if (c.isNull(2)) 0 else c.getLong(2),
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                )
            }
        }
        out.sortedByDescending { it.modified }
    }

    fun savedDir(ctx: Context) = Storage.dir(ctx, "Statuses")

    fun isSaved(ctx: Context, item: StatusItem) = File(savedDir(ctx), item.name).exists()

    suspend fun save(ctx: Context, item: StatusItem): File = withContext(Dispatchers.IO) {
        val existing = File(savedDir(ctx), item.name)
        if (existing.exists() && existing.length() == item.size) return@withContext existing
        val dest = Storage.unique(savedDir(ctx), Storage.sanitize(item.name))
        val input = ctx.contentResolver.openInputStream(item.uri) ?: throw IOException("Can't read status")
        input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
        Storage.scan(ctx, dest)
        dest
    }

    /** Statuses already saved in Download/DDM/Statuses. */
    suspend fun saved(ctx: Context): List<File> = withContext(Dispatchers.IO) {
        savedDir(ctx).listFiles()?.filter { it.isFile && (Storage.isImage(it.name) || Storage.isVideo(it.name)) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
    }
}
