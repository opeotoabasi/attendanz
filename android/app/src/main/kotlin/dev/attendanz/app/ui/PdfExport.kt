package dev.attendanz.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDate

/** Which of the course's classes a PDF covers. */
enum class PdfRange(val label: String) {
    ALL("Every class"),
    THIS_MONTH("This month"),
    ;

    /** The first Nigerian date to include, "YYYY-MM-DD", or null for all. */
    fun start(today: LocalDate): String? = if (this == THIS_MONTH) today.withDayOfMonth(1).toString() else null
}

/** A safe file name from [text]: letters, digits, dash and underscore only. */
fun fileSafe(text: String): String = text.replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifEmpty { "attendance" }

/**
 * Attendance PDFs the app hands to the share sheet or the printer. They hold names and matric
 * numbers, so they live only in the cache and are deleted before the next one is made, and at
 * sign-out.
 */
object PdfFiles {
    private const val DIR = "shared"

    fun clear(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }

    private fun authority(context: Context) = context.packageName + ".files"

    /** Write [bytes] and return a link other apps may read for now. */
    fun write(context: Context, name: String, bytes: ByteArray): Uri {
        clear(context)
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val file = File(dir, fileSafe(name) + ".pdf")
        file.writeBytes(bytes)
        return FileProvider.getUriForFile(context, authority(context), file)
    }

    fun share(context: Context, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Share attendance").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens Android's print dialog, which also offers "Save as PDF" and Wi-Fi printers. */
    fun print(context: Context, name: String, bytes: ByteArray) {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        manager.print(fileSafe(name), BytesPrintAdapter(fileSafe(name), bytes), null)
    }
}

/** Hands an already-made PDF to the print system. */
private class BytesPrintAdapter(private val name: String, private val bytes: ByteArray) : PrintDocumentAdapter() {
    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes?,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal?.isCanceled == true) return callback.onLayoutCancelled()
        val info = PrintDocumentInfo.Builder("$name.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
            .build()
        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
    ) {
        try {
            FileOutputStream(destination.fileDescriptor).use { it.write(bytes) }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: IOException) {
            callback.onWriteFailed("The document could not be printed.")
        }
    }
}
