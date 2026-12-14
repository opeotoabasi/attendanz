package dev.attendanz.app.ui

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** Saving an attendance file: the bytes are on the phone before a place is chosen for them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SavedFileTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun theWholeFileReachesTheChosenPlace() {
        val bytes = ByteArray(70_000) { (it % 251).toByte() }
        PdfFiles.write(app, "CSC401-sheet.pdf", bytes)
        val chosen = File(app.cacheDir, "chosen.pdf")
        PdfFiles.copyTo(app, "CSC401-sheet.pdf", Uri.fromFile(chosen))
        assertArrayEquals(bytes, chosen.readBytes())
    }

    @Test
    fun aMissingFileIsAnErrorNotAnEmptySave() {
        PdfFiles.clear(app)
        assertThrows(IOException::class.java) { PdfFiles.copyTo(app, "gone.pdf", Uri.fromFile(File(app.cacheDir, "x.pdf"))) }
    }

    @Test
    fun namesStayInsideTheCacheAndKeepTheirKind() {
        assertEquals(File(app.cacheDir, "shared/a-b.csv"), PdfFiles.file(app, "../a/b.csv"))
        assertEquals("text/csv", PdfFiles.type("x.csv"))
        assertEquals("application/pdf", PdfFiles.type("x.pdf"))
    }
}
