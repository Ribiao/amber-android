package com.amber.browser.data

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.amber.browser.download.DownloadFile
import com.amber.browser.download.saveBrowserFile
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadCheck {
    private val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = DownloadFile("amber-test-" + UUID.randomUUID() + ".bin")

    @Before fun separatePackage() {
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        assumeTrue(Build.VERSION.SDK_INT >= 29)
    }

    private fun visible(): Boolean {
        return app.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID), MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(file.name), null)!!.use { it.moveToNext() }
    }

    @Test fun exportsOnlyCompletedFilesAndPreservesBothCopies() {
        val locations = mutableListOf<Uri>()
        try {
            runBlocking {
                for (i in 1..2) {
                    locations.add(app.saveBrowserFile(file, null, write = { it.write(i) }, finish = {}))
                }
            }
            assertNotEquals(locations.first(), locations.last())
            assertTrue(visible())
            locations.forEachIndexed { index, uri ->
                val bytes = app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                assertArrayEquals(byteArrayOf((index + 1).toByte()), bytes)
            }
        } finally {
            locations.forEach { app.contentResolver.delete(it, null, null) }
        }
    }

    @Test fun failedTransferAndCancellationPublishNothing() {
        assertThrows(IOException::class.java) {
            runBlocking {
                app.saveBrowserFile(file, null, write = { it.write(42); throw IOException("interrupted") },
                    finish = { fail("interrupted response") })
            }
        }
        assertFalse(visible())
        assertThrows(CancellationException::class.java) {
            runBlocking {
                app.saveBrowserFile(file, null, write = { it.write(42) }, finish = { throw CancellationException() })
            }
        }
        assertFalse(visible())
    }

    @Test fun saveAsDoesNotTouchTheSelectedDocumentOnTruncation() {
        val selected = runBlocking { app.saveBrowserFile(file, null, write = { it.write(11) }, finish = {}) }
        try {
            assertThrows(IOException::class.java) {
                runBlocking {
                    app.saveBrowserFile(file, selected, write = { it.write(12); throw IOException("interrupted") }, finish = {})
                }
            }
            assertEquals(11, app.contentResolver.openInputStream(selected)!!.use { it.read() })
        } finally {
            app.contentResolver.delete(selected, null, null)
        }
    }
}
