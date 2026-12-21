package com.amber.browser.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.amber.browser.R
import com.amber.browser.appString
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// MediaStore allocates a fresh, unpublished file. No second copy or picker
// Activity is needed. Only the newly allocated URI can be removed on failure.
@RequiresApi(Build.VERSION_CODES.Q)
private suspend fun Context.saveInDownloads(
    file: DownloadFile,
    write: suspend (OutputStream) -> Unit,
    finish: suspend () -> Unit,
): Uri {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        put(MediaStore.MediaColumns.MIME_TYPE, file.mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val resolver = contentResolver
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
        appString(R.string.create_file_failed)
    }
    var published = false
    try {
        checkNotNull(resolver.openOutputStream(uri, "w")) { appString(R.string.write_failed) }.use { write(it) }
        finish()
        currentCoroutineContext().ensureActive()
        val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(resolver.update(uri, ready, null, null) == 1) { appString(R.string.save_failed) }
        published = true
        return uri
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}

// For a document chosen through SAF the provider may not be local and may
// contain existing data. Do not touch it until the whole response is valid.
internal suspend fun Context.saveBrowserFile(
    file: DownloadFile, chosen: Uri?,
    write: suspend (OutputStream) -> Unit,
    finish: suspend () -> Unit,
): Uri {
    if (chosen == null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return saveInDownloads(file, write, finish)
        error(appString(R.string.select_folder))
    }
    val temp = File.createTempFile("amber-", ".part", cacheDir)
    try {
        temp.outputStream().use { write(it) }
        finish()
        currentCoroutineContext().ensureActive()
        checkNotNull(contentResolver.openOutputStream(chosen, "wt")) { appString(R.string.destination_failed) }.use { target ->
            temp.inputStream().use { it.copyTo(target, bufferSize = 128 * 1024) }
        }
        return chosen
    } finally { temp.delete() }
}
