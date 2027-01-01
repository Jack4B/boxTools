package io.github.jack4b.leelboxpilot.system

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import io.github.jack4b.leelboxpilot.Installer
import io.github.jack4b.leelboxpilot.MainActivity
import io.github.jack4b.leelboxpilot.PackageSource
import io.github.jack4b.leelboxpilot.PhoneFiles
import io.github.jack4b.leelboxpilot.R
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.UUID

/** Treść, z którą otwarto aplikację. Pochodzi z zewnątrz, więc każde pole jest sprawdzane. */
sealed interface Incoming {
    data class Packages(val sources: List<PackageSource.Document>, val rejected: Int) : Incoming
    data class Media(val uris: List<Uri>, val rejected: Int) : Incoming
    data class Link(val url: String, val service: String?, val fallbackText: String) : Incoming
    data class Text(val value: String) : Incoming
    data object Remote : Incoming
    data class Macro(val id: Long) : Incoming

    companion object {
        const val ACTION_REMOTE = "io.github.jack4b.leelboxpilot.REMOTE"
        const val ACTION_MACRO = "io.github.jack4b.leelboxpilot.MACRO"
        const val EXTRA_MACRO = "macro"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_MIME = "mime"

        /** Zna go tylko ten proces, więc obca aplikacja nie uruchomi makra przez główne okno. */
        private val token = UUID.randomUUID().toString()

        fun macroIntent(context: Context, id: Long): Intent =
            Intent(context, MainActivity::class.java).setAction(ACTION_MACRO).putExtra(EXTRA_MACRO, id).putExtra(EXTRA_TOKEN, token)

        private const val MAX_FILES = 50
        private const val MAX_SIZE = 4L * 1024 * 1024 * 1024
        private const val MAX_TEXT = 10_000

        suspend fun parse(intent: Intent, files: PhoneFiles): Incoming? = when (intent.action) {
            ACTION_REMOTE -> Remote
            ACTION_MACRO -> intent.getLongExtra(EXTRA_MACRO, 0).takeIf { it > 0 && intent.getStringExtra(EXTRA_TOKEN) == token }?.let(::Macro)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val uris = uris(intent)
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                val mime = (intent.getStringExtra(EXTRA_MIME) ?: intent.type).orEmpty()
                when {
                    uris.isNotEmpty() -> classifyUris(uris, mime, files)
                    !text.isNullOrEmpty() -> {
                        val trimmed = text.take(MAX_TEXT)
                        val link = io.github.jack4b.leelboxpilot.TvPlayers.extractMediaUrl(trimmed)
                        if (link != null) Link(link.url, link.serviceName, trimmed) else Text(trimmed)
                    }
                    else -> null
                }
            }
            else -> null
        }

        private suspend fun classifyUris(uris: List<Uri>, mime: String, files: PhoneFiles): Incoming {
            val isMediaHint = mime.startsWith("image/", ignoreCase = true) || mime.startsWith("video/", ignoreCase = true)
            if (isMediaHint) {
                val accepted = uris.take(MAX_FILES).filter { files.describeMedia(it) != null }
                return Media(accepted, uris.size - accepted.size)
            }
            val pkgs = packages(uris, files)
            if (pkgs.sources.isNotEmpty()) return pkgs
            val media = uris.take(MAX_FILES).filter { files.describeMedia(it) != null }
            return if (media.isNotEmpty()) Media(media, uris.size - media.size) else pkgs
        }

        private suspend fun packages(uris: List<Uri>, files: PhoneFiles): Packages {
            val accepted = uris.take(MAX_FILES).mapNotNull { document(it, files) }
            return Packages(accepted, uris.size - accepted.size)
        }

        /** Paczka wskazana przez inną aplikację, także przez menedżer plików z okna wyboru. Null, gdy to nie paczka. */
        suspend fun document(uri: Uri, files: PhoneFiles): PackageSource.Document? {
            // Adres `file://` mógłby wskazywać prywatne pliki tej aplikacji.
            if (uri.scheme != "content" || uri.authority.orEmpty().startsWith("io.github.jack4b.leelboxpilot")) return null
            return try {
                files.describe(uri).takeIf { Installer.isPackage(it.name) && it.size <= MAX_SIZE }?.let { PackageSource.Document(it.uri, it.name, it.size) }
            } catch (_: IOException) {
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                // Obcy dostawca plików może rzucić czymkolwiek, także brakiem uprawnień.
                null
            }
        }

        private fun uris(intent: Intent): List<Uri> =
            if (intent.action == Intent.ACTION_SEND) listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            else IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
    }
}

/** Stuknięcie makra na widżecie. Nie jest eksportowana, więc może ją otworzyć tylko nasz widżet. */
class MacroActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Incoming.macroIntent(this, intent.getLongExtra(Incoming.EXTRA_MACRO, 0)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

/** Przekazuje udostępnioną treść do głównego okna razem z prawem do odczytu plików. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val streams = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> emptyList()
        }
        val forward = Intent(this, MainActivity::class.java).setAction(intent.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.type?.let { forward.putExtra(Incoming.EXTRA_MIME, it) }
        if (streams.isEmpty()) {
            forward.putExtra(Intent.EXTRA_TEXT, intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
        } else {
            forward.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            forward.clipData = ClipData.newRawUri(null, streams[0]).apply { streams.drop(1).forEach { addItem(ClipData.Item(it)) } }
            if (streams.size == 1 && intent.action == Intent.ACTION_SEND) forward.putExtra(Intent.EXTRA_STREAM, streams[0])
            else forward.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(streams))
        }
        try {
            startActivity(forward)
        } catch (_: SecurityException) {
            android.widget.Toast.makeText(this, R.string.error_share_access, android.widget.Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
