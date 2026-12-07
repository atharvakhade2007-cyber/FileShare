package com.example.fileshare.nearby

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.File
import java.io.InputStream

/**
 * Writes a received stream into the shared Downloads/FileShare folder.
 *
 * Android 10+ uses MediaStore (no storage permission needed); older releases fall back
 * to the app's external downloads directory, which the app can always write to.
 */
object NearbyFileStore {

    private const val TAG = "NearbyFileStore"
    private const val BUFFER_SIZE = 64 * 1024
    private const val MAX_NAME_LENGTH = 120
    private const val MAX_NAME_RETRIES = 20

    fun save(context: Context, rawName: String, input: InputStream): Uri? {
        val name = sanitize(rawName)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                // A file with this name may already be in Downloads/FileShare, and MediaStore
                // then refuses the insert (duplicate path). Retry under a numbered name.
                var uri: Uri? = null
                var attempt = 0
                while (uri == null && attempt <= MAX_NAME_RETRIES) {
                    val displayName = if (attempt == 0) name else indexedName(name, attempt)
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeFor(displayName))
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/FileShare"
                        )
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    uri = try {
                        resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not insert $displayName (attempt ${attempt + 1})", e)
                        null
                    }
                    attempt++
                }
                val pending = uri ?: return null
                val written = try {
                    resolver.openOutputStream(pending)?.use { output ->
                        input.use { stream -> stream.copyTo(output, BUFFER_SIZE) }
                    } != null
                } catch (e: Exception) {
                    Log.e(TAG, "Could not write $name", e)
                    false
                }
                if (!written) {
                    resolver.delete(pending, null, null)
                    return null
                }
                resolver.update(
                    pending,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null
                )
                pending
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: context.filesDir
                dir.mkdirs()
                val target = uniqueFile(dir, name)
                target.outputStream().use { output ->
                    input.use { stream -> stream.copyTo(output, BUFFER_SIZE) }
                }
                Uri.fromFile(target)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not save $name", e)
            null
        }
    }

    fun mimeFor(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }

    private fun sanitize(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\r\\n\\t\"\\\\:*?<>|]"), "_")
            .trim()
        val safe = cleaned.ifBlank { "received-file" }
        if (safe.length <= MAX_NAME_LENGTH) return safe
        val dot = safe.lastIndexOf('.')
        val extension = if (dot in 1 until safe.length - 1) safe.substring(dot) else ""
        return safe.substring(0, (MAX_NAME_LENGTH - extension.length).coerceAtLeast(1)) + extension
    }

    private fun indexedName(name: String, index: Int): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        return "$base ($index)$extension"
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$extension")
            index++
        }
        return candidate
    }
}
