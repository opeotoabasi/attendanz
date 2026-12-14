package dev.attendanz.app.ui

import android.content.ActivityNotFoundException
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
 * Attendance files (PDF, CSV) on their way to the save screen, the share sheet or the printer.
 * They hold names and matric numbers, so they live only in the cache and are deleted before the
 * next one is made, and at sign-out.
 */
object PdfFiles {
    private const val DIR = "shared"

    fun clear(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }

    private fun authority(context: Context) = context.packageName + ".files"

    /** The cached file [fileName] ("CSC401-sheet.pdf"). Never outside the cache folder. */
    fun file(context: Context, fileName: String): File =
        File(File(context.cacheDir, DIR), fileSafe(fileName.substringBeforeLast('.')) + "." + fileSafe(fileName.substringAfterLast('.')))

    fun type(fileName: String): String = if (fileName.endsWith(".csv")) "text/csv" else "application/pdf"

    /** Keep [bytes] as [fileName], replacing whatever was there. */
    fun write(context: Context, fileName: String, bytes: ByteArray) {
        clear(context)
        val file = file(context, fileName)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    /**
     * Copy the cached file into the place the person chose. The bytes are on the phone before the
     * save screen opens, so this works even if Android closed the app while that screen was up.
     */
    fun copyTo(context: Context, fileName: String, to: Uri) {
        val from = file(context, fileName)
        if (from.length() == 0L) throw IOException("nothing to save")
        val out = context.contentResolver.openOutputStream(to) ?: throw IOException("no stream")
        out.use { target -> from.inputStream().use { it.copyTo(target) } }
    }

    /** A link other apps may read for now. */
    private fun uri(context: Context, fileName: String): Uri =
        FileProvider.getUriForFile(context, authority(context), file(context, fileName))

    fun share(context: Context, fileName: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(type(fileName))
            .putExtra(Intent.EXTRA_STREAM, uri(context, fileName))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Share attendance").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Show the file in whichever app reads it. False if the phone has none. */
    fun open(context: Context, fileName: String): Boolean = try {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri(context, fileName), type(fileName))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
        true
    } catch (e: ActivityNotFoundException) {
        false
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
