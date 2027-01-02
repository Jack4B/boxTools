package io.github.jack4b.leelboxpilot

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class PhoneFile(val uri: Uri, val name: String, val size: Long, val isDirectory: Boolean = false, val modified: Long = 0)

/** Pliki telefonu wyłącznie przez systemowy wybór plików, bez uprawnień do pamięci. */
class PhoneFiles(private val context: Context) {
    private val resolver get() = context.contentResolver
    val shared: File get() = File(context.cacheDir, "shared").apply { mkdirs() }

    suspend fun describe(uri: Uri): PhoneFile = runInterruptible(Dispatchers.IO) {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) PhoneFile(uri, nameOf(uri, c.getString(0)), if (c.isNull(1)) -1 else c.getLong(1)) else null
        } ?: throw IOException("Nie można odczytać pliku")
    }

    /** Menedżery plików czasem podają nazwę bez rozszerzenia albo wcale. O paczce mówi wtedy adres albo typ pliku. */
    private fun nameOf(uri: Uri, shown: String?): String {
        val name = safeName(shown ?: uri.lastPathSegment ?: "plik")
        return if (!Installer.isPackage(name) && resolver.getType(uri) == APK_TYPE) "$name.apk" else name
    }

    /** Opis zdjęcia albo filmu z galerii telefonu; null, gdy adres jest nieobsługiwany lub pochodzi z naszej aplikacji. */
    suspend fun describeMedia(uri: Uri): CastMediaItem? = runInterruptible(Dispatchers.IO) { MediaCastManager.describeMedia(resolver, uri) }

    /**
     * Prawo do pliku z „Udostępnij” i z okna wyboru znika razem z oknem aplikacji, a pokaz zdjęć trwa dalej w tle.
     * Nadanie go samemu sobie działa do [release] albo ponownego uruchomienia telefonu.
     */
    fun hold(uri: Uri) = try {
        context.grantUriPermission(context.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: RuntimeException) {
        // Dostawca plików na to nie pozwala. Zostaje prawo okna aplikacji.
    }

    fun release(uri: Uri) = try {
        context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: RuntimeException) {
    }

    fun open(uri: Uri): InputStream = resolver.openInputStream(uri) ?: throw IOException("Nie można otworzyć pliku")
    fun write(uri: Uri): OutputStream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Nie można zapisać pliku")

    /** Kopiuje do pamięci podręcznej, bo analiza paczki wymaga swobodnego dostępu do pliku. */
    suspend fun copyToCache(file: PhoneFile, directory: File, progress: (Long) -> Unit = {}): File = runInterruptible(Dispatchers.IO) {
        directory.mkdirs()
        val target = File(directory, safeName(file.name))
        open(file.uri).use { input -> target.outputStream().use { input.copyCounted(it, progress) } }
        target
    }

    /** Zapamiętuje dostęp do pliku po restarcie aplikacji (szybki re-deploy). */
    fun persist(uri: Uri): Boolean = try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    }

    suspend fun listTree(tree: Uri, documentId: String = DocumentsContract.getTreeDocumentId(tree)): List<PhoneFile> = runInterruptible(Dispatchers.IO) {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        buildList {
            resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId), columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    add(
                        PhoneFile(
                            DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), safeName(c.getString(1) ?: "plik"), c.getLong(2),
                            c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR, c.getLong(4),
                        ),
                    )
                }
            }
        }
    }

    fun createIn(tree: Uri, parent: Uri, name: String, mime: String = "application/octet-stream"): Uri =
        DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw IOException("Nie można utworzyć pliku $name")

    fun rootOf(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    fun createDirectory(tree: Uri, parent: Uri, name: String): Uri = createIn(tree, parent, name, DocumentsContract.Document.MIME_TYPE_DIR)

    /** Zapisuje w publicznym folderze Pobrane, Obrazy albo Filmy. Od Androida 10 nie wymaga to uprawnień. */
    suspend fun saveToMedia(source: File, name: String, mime: String): Uri = runInterruptible(Dispatchers.IO) {
        val (collection, folder) = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
            mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Kanapilot")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Nie można zapisać pliku")
        try {
            write(uri).use { output -> source.inputStream().use { it.copyTo(output) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        uri
    }

    /** Arkusz udostępniania. Działa z ekranu i z tła zadania, stąd osobne zadanie. */
    fun share(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Stare pliki do udostępnienia i rozpakowane paczki nie są już potrzebne. */
    fun cleanCache() {
        File(context.cacheDir, "install").deleteRecursively()
        shared.deleteRecursively()
    }

    companion object {
        private const val APK_TYPE = "application/vnd.android.package-archive"

        /** Nazwa z innej aplikacji nie może wyjść poza katalog ani zawierać znaków sterujących. */
        fun safeName(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')
            .filter { it >= ' ' && it !in "<>:\"|?*" }.trim().trim('.').take(120).ifEmpty { "plik" }
    }
}

/** Kopiowanie reagujące na przerwanie wątku, czyli na anulowanie zadania. */
fun InputStream.copyCounted(output: OutputStream, progress: (Long) -> Unit): Long {
    val buffer = ByteArray(128 * 1024)
    var total = 0L
    while (true) {
        if (Thread.interrupted()) throw java.io.InterruptedIOException()
        val read = read(buffer)
        if (read < 0) return total
        output.write(buffer, 0, read)
        total += read
        progress(total)
    }
}
