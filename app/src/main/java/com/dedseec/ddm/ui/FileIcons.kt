package com.dedseec.ddm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Storage
import java.io.File
import java.util.Locale

/** Icon + colour per file type, like the file icons in IDM's download list. */
data class FileType(val icon: ImageVector, val color: Color, val label: String)

private val PDF = Color(0xFFFF5A5A)
private val WORD = Color(0xFF4C8DFF)
private val EXCEL = Color(0xFF2FBF71)
private val PPT = Color(0xFFFF8A3D)
private val ARCHIVE = Color(0xFFFBBF24)
private val APK = Color(0xFF3DDC84)
private val EXE = Color(0xFF7CC4FF)
private val VIDEO = Color(0xFFFF6B6B)
private val AUDIO = Color(0xFFE879F9)
private val IMAGE = Color(0xFF4ADE80)
private val TEXT = Color(0xFFC9CED8)
private val CODE = Color(0xFF9B8CFF)
private val TORRENT = Color(0xFFFBBF24)
private val DISC = Color(0xFF38E1C5)

fun fileType(name: String, kind: TaskKind? = null, audioConvert: Boolean = false): FileType {
    if (kind == TaskKind.TORRENT) return FileType(Icons.Rounded.Hub, TORRENT, "TORRENT")
    val ext = Storage.ext(name)
    val label = ext.uppercase(Locale.ROOT).take(4).ifBlank { if (kind == TaskKind.MEDIA) (if (audioConvert) "MP3" else "MP4") else "FILE" }
    if (ext.isBlank() && kind == TaskKind.MEDIA) {
        return if (audioConvert) FileType(Icons.Rounded.Audiotrack, AUDIO, "MP3") else FileType(Icons.Rounded.Movie, VIDEO, "MP4")
    }
    return when (ext) {
        "pdf" -> FileType(Icons.Rounded.PictureAsPdf, PDF, label)
        "doc", "docx", "odt", "rtf" -> FileType(Icons.Rounded.Description, WORD, label)
        "xls", "xlsx", "ods", "csv" -> FileType(Icons.Rounded.TableChart, EXCEL, label)
        "ppt", "pptx", "odp", "key" -> FileType(Icons.Rounded.Slideshow, PPT, label)
        "epub", "mobi", "azw3" -> FileType(Icons.Rounded.Book, PPT, label)
        "txt", "md", "log" -> FileType(Icons.Rounded.TextSnippet, TEXT, label)
        "html", "htm", "json", "xml", "js", "py", "kt", "java", "c", "cpp", "sh" -> FileType(Icons.Rounded.Code, CODE, label)
        "apk", "xapk", "apks", "apkm" -> FileType(Icons.Rounded.Android, APK, label)
        "exe", "msi", "dmg", "deb", "rpm", "appimage", "jar", "bat" -> FileType(Icons.Rounded.Apps, EXE, label)
        "iso", "img", "bin" -> FileType(Icons.Rounded.Album, DISC, label)
        else -> when {
            Storage.isVideo(name) -> FileType(Icons.Rounded.Movie, VIDEO, label)
            Storage.isAudio(name) -> FileType(Icons.Rounded.Audiotrack, AUDIO, label)
            Storage.isImage(name) -> FileType(Icons.Rounded.Image, IMAGE, label)
            Storage.categoryFor(name) == "Archives" -> FileType(Icons.Rounded.FolderZip, ARCHIVE, label)
            ext == "torrent" -> FileType(Icons.Rounded.Hub, TORRENT, label)
            ext.isBlank() -> FileType(Icons.Rounded.InsertDriveFile, TEXT, "FILE")
            else -> FileType(Icons.Rounded.Article, TEXT, label)
        }
    }
}

/**
 * Small file icon for the download list: a real thumbnail for finished photos and videos,
 * otherwise a coloured type icon with the extension underneath (PDF, ZIP, APK, MP4…).
 */
@Composable
fun FileTypeIcon(t: DownloadTask, size: Int = 46) {
    val name = t.filePath?.substringAfterLast('/') ?: t.fileName ?: t.title
    val type = fileType(name, t.kind, t.convertTo != null)
    val file = t.filePath?.let(::File)
    val showThumb = t.state == TaskState.DONE && file != null && file.isFile && (Storage.isImage(file.name) || Storage.isVideo(file.name))
    FileTypeIcon(type, if (showThumb) file else null, size)
}

@Composable
fun FileTypeIcon(type: FileType, thumbnail: File?, size: Int = 46) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(type.color.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnail != null) {
            AsyncImage(model = thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size.dp))
        } else {
            Icon(type.icon, contentDescription = null, tint = type.color, modifier = Modifier.size((size * 0.46f).dp).padding(bottom = 6.dp))
        }
        Text(
            type.label,
            color = if (thumbnail != null) Color.White else type.color,
            fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.3.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.BottomCenter)
                .then(if (thumbnail != null) Modifier.background(Color(0x99000000), RoundedCornerShape(4.dp)) else Modifier)
                .padding(horizontal = 3.dp, vertical = 2.dp),
        )
    }
}
