package io.github.jack4b.leelboxpilot

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jack4b.leelboxpilot.system.UpdateReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

internal fun isGitHub(host: String) = host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com")

data class AppRelease(val version: String, val url: String, val size: Long, val sha256: String)

/** Ostatnie wydanie z GitHuba. Czytamy tylko potrzebne pola. */
@Serializable
private data class ReleaseJson(@SerialName("tag_name") val tag: String, val assets: List<Asset> = emptyList()) {
    @Serializable
    data class Asset(val name: String, val size: Long, val digest: String? = null, @SerialName("browser_download_url") val url: String)
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Downloading(val version: String, val progress: Float) : UpdateState
    data class Installing(val version: String) : UpdateState
    data class NeedsConsent(val version: String) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Aktualizacja samej aplikacji z GitHub Releases. To jedyny ruch poza sieć lokalną: tylko po włączeniu
 * albo po dotknięciu „Sprawdź teraz”, a reszta aplikacji odrzuca certyfikaty wszystkich serwerów.
 * Obcej paczki nie da się podstawić, bo Android przyjmie tylko podpis tym samym kluczem.
 */
class Updates(
    private val graph: AppGraph,
    private val feed: String = BuildConfig.UPDATE_FEED,
    private val downloads: String = BuildConfig.UPDATE_DOWNLOADS,
) {
    private val app get() = graph.app
    private val turn = Mutex()
    val state = MutableStateFlow<UpdateState>(UpdateState.Idle)

    /** Zwraca true, gdy instalacja ruszyła. */
    suspend fun run(): Boolean = turn.withLock {
        try {
            state.value = UpdateState.Checking
            val release = runInterruptible(Dispatchers.IO) { parse(read(feed), downloads) }
            if (!isNewer(release.version, BuildConfig.VERSION_NAME)) {
                state.value = UpdateState.Current
                return false
            }
            val file = File(app.cacheDir, "update.apk")
            try {
                runInterruptible(Dispatchers.IO) { download(release, file) }
                verify(file)
                state.value = UpdateState.Installing(release.version)
                install(file)
            } finally {
                file.delete()
            }
            true
        } catch (e: IOException) {
            state.value = UpdateState.Failed(e.message ?: app.getString(R.string.update_failed))
            throw e
        } catch (e: Throwable) {
            state.value = UpdateState.Idle
            throw e
        }
    }

    /**
     * Reszta aplikacji nie ufa żadnemu serwerowi (`network_security.xml`). Tylko to połączenie zna certyfikaty systemowe,
     * bez dodanych przez użytkownika, i tylko dla adresów GitHuba.
     */
    private val sockets by lazy {
        val system = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val trusted = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        system.aliases().asSequence().filter { it.startsWith("system:") }.forEach { trusted.setCertificateEntry(it, system.getCertificate(it)) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) }
        SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        if (this is HttpsURLConnection) {
            sslSocketFactory = sockets
            // Działa też przy każdym przekierowaniu, więc połączenie nie wyjdzie poza GitHuba.
            val verifier = hostnameVerifier
            setHostnameVerifier { host, session -> isGitHub(host) && verifier.verify(host, session) }
        }
        connectTimeout = 20_000
        readTimeout = 30_000
        // Domyślny nagłówek podaje model telefonu i wersję systemu.
        setRequestProperty("User-Agent", "kanapilot")
        if (responseCode != 200) throw IOException(app.getString(R.string.update_server, responseCode))
    }

    private fun read(url: String): String = open(url).run {
        try {
            val data = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = inputStream.read(buffer)
                if (count < 0) break
                data.write(buffer, 0, count)
                if (data.size() > MAX_FEED) throw IOException(app.getString(R.string.update_failed))
            }
            data.toByteArray().decodeToString()
        } finally {
            disconnect()
        }
    }

    internal fun download(release: AppRelease, file: File) = open(release.url).run {
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = inputStream.read(buffer)
                    if (count < 0) break
                    done += count
                    if (done > release.size) break
                    digest.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                    state.value = UpdateState.Downloading(release.version, done.toFloat() / release.size)
                }
            }
            if (done != release.size || digest.digest().toHexString() != release.sha256) throw IOException(app.getString(R.string.update_damaged))
        } finally {
            disconnect()
        }
    }

    private fun verify(file: File) {
        val manager = app.packageManager
        val info = manager.getPackageArchiveInfo(file.path, 0)
        val current = manager.getPackageInfo(app.packageName, 0)
        if (info == null || info.packageName != app.packageName || info.longVersionCode <= current.longVersionCode) throw IOException(app.getString(R.string.update_damaged))
    }

    private suspend fun install(file: File) {
        val elevated = graph.elevated
        if (graph.settings.settings.first().shizuku && elevated.isReady) {
            // Po sukcesie Android zamyka ten proces, więc odpowiedź przychodzi tylko po błędzie.
            val answer = try { elevated.install(file, app.packageName) } catch (_: IOException) { null }
            if (answer != null && "Success" in answer) return
            // Shizuku mogło się wyłączyć w trakcie. Wtedy próbuje zwykłej instalacji, która najwyżej zapyta o zgodę.
        }
        runInterruptible(Dispatchers.IO) {
            val installer = app.packageManager.packageInstaller
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                setSize(file.length())
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            installer.openSession(installer.createSession(params)).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = Intent(app, UpdateReceiver::class.java)
                // System dopisuje wynik do intencji, więc musi być zmienna. Odbiornik nie jest dostępny z zewnątrz.
                session.commit(PendingIntent.getBroadcast(app, 0, result, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
            }
        }
    }

    companion object {
        private const val WORK = "update"
        private const val MAX_FEED = 1_000_000
        private const val MAX_APK = 100_000_000L
        private val json = Json { ignoreUnknownKeys = true }

        internal fun parse(text: String, downloads: String): AppRelease {
            val release = try {
                json.decodeFromString<ReleaseJson>(text)
            } catch (e: IllegalArgumentException) {
                throw IOException("GitHub: ${e.message?.lineSequence()?.first()}", e)
            }
            val version = release.tag.removePrefix("v")
            // Do wersji 1.1.0 aplikacja nazywała się inaczej.
            val asset = listOf("kanapilot-$version.apk", "leelbox-pilot-$version.apk").firstNotNullOfOrNull { name -> release.assets.firstOrNull { it.name == name } }
            val sha256 = asset?.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
            if (asset == null || sha256 == null || numbers(version) == null || asset.size !in 1..MAX_APK || !asset.url.startsWith(downloads)) throw IOException("GitHub: ${release.tag}")
            return AppRelease(version, asset.url, asset.size, sha256)
        }

        private fun numbers(version: String): List<Int>? = version.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 3 }

        /** Wersja testowa `1.2.0-dev.3` jest starsza niż gotowe `1.2.0`. */
        internal fun isNewer(candidate: String, current: String): Boolean {
            val new = numbers(candidate) ?: return false
            val old = numbers(current.substringBefore('-')) ?: return false
            val difference = new.zip(old).map { (a, b) -> a.compareTo(b) }.firstOrNull { it != 0 } ?: 0
            return difference > 0 || difference == 0 && '-' in current
        }

        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES).build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        if (!graph.settings.settings.first().updates) return Result.success()
        // Instalacja zamyka aplikację, więc nie przerywamy używania pilota ani przesyłania plików.
        if (graph.isVisible || graph.operations.active.value.isNotEmpty()) return Result.retry()
        return try {
            graph.updates.run()
            Result.success()
        } catch (_: IOException) {
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}
