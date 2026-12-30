package io.github.jack4b.leelboxpilot

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import io.github.jack4b.leelboxpilot.adb.ApkSource
import io.github.jack4b.leelboxpilot.adb.InstallException
import io.github.jack4b.leelboxpilot.adb.InstallOptions
import io.github.jack4b.leelboxpilot.adb.install
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.adb.sync
import io.github.jack4b.leelboxpilot.data.InstallRecord
import io.github.jack4b.leelboxpilot.data.SettingsStore
import io.github.jack4b.leelboxpilot.data.ToolsDao
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.packages.AbiGuard
import io.github.jack4b.leelboxpilot.packages.AppBundle
import io.github.jack4b.leelboxpilot.packages.GuardVerdict
import io.github.jack4b.leelboxpilot.packages.Severity
import io.github.jack4b.leelboxpilot.packages.TargetDevice
import io.github.jack4b.leelboxpilot.tools.AppCatalog
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.DiskSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException

/** Skąd pochodzi paczka. */
sealed interface PackageSource {
    val name: String

    data class Document(val uri: Uri, override val name: String, val size: Long) : PackageSource
    data class PhoneApp(val packageName: String, override val name: String) : PackageSource
    data class TvFile(val path: String) : PackageSource {
        override val name get() = path.substringAfterLast('/')
    }
    /** Kilka plików z jednego folderu, które razem tworzą jedną aplikację. */
    data class Local(val files: List<File>, override val name: String) : PackageSource
}

enum class InstallStage { READING, REVIEW, UNREADABLE, WAITING, INSTALLING, DONE, FAILED }

data class InstallItem(
    val id: Int,
    val source: PackageSource,
    val stage: InstallStage = InstallStage.READING,
    val bundle: AppBundle? = null,
    val target: TargetDevice? = null,
    val verdict: GuardVerdict? = null,
    /** Pliki, które trafią na TV; użytkownik może zmienić wybór splitów. */
    val selected: Set<File> = emptySet(),
    val error: String? = null,
    val errorCode: String? = null,
) {
    val canInstall get() = stage == InstallStage.REVIEW && verdict?.isBlocked == false
}

data class InstallQueue(val items: List<InstallItem> = emptyList(), val options: InstallOptions = InstallOptions()) {
    val isEmpty get() = items.isEmpty()
    val ready get() = items.count { it.canInstall }
    val isBusy get() = items.any { it.stage == InstallStage.READING || it.stage == InstallStage.WAITING || it.stage == InstallStage.INSTALLING }
}

/** Przyjmuje paczki, sprawdza je na telefonie i dopiero potem instaluje. */
class Installer(
    private val context: Context,
    private val files: PhoneFiles,
    private val operations: Operations,
    private val history: ToolsDao,
    private val settings: SettingsStore,
    private val link: () -> TvLink?,
    private val onInstalled: suspend (packageName: String) -> Unit,
) {
    private val _queue = MutableStateFlow(InstallQueue())
    val queue: StateFlow<InstallQueue> = _queue.asStateFlow()

    private var nextId = 1
    private val workspace get() = File(context.cacheDir, "install")

    fun setOptions(options: InstallOptions) = _queue.update { it.copy(options = options) }

    fun toggle(id: Int, file: File) = edit(id) { item ->
        val selected = if (file in item.selected) item.selected - file else item.selected + file
        if (file == item.bundle?.base?.file) item else item.copy(selected = selected)
    }

    fun remove(id: Int) {
        _queue.update { q -> q.copy(items = q.items.filterNot { it.id == id && it.stage != InstallStage.INSTALLING }) }
        if (_queue.value.isEmpty) workspace.deleteRecursively()
    }

    fun clear() {
        if (_queue.value.items.any { it.stage == InstallStage.INSTALLING }) return
        _queue.value = InstallQueue(options = _queue.value.options)
        workspace.deleteRecursively()
    }

    /** Dodaje paczki i zwraca ich numery. Odczyt trwa w tle. */
    fun add(sources: List<PackageSource>): List<Int> {
        // Nowa partia zastępuje poprzednią, która już się skończyła.
        if (!_queue.value.isBusy && _queue.value.items.none { it.stage == InstallStage.REVIEW }) _queue.update { it.copy(items = emptyList()) }
        val items = sources.map { InstallItem(nextId++, it) }
        _queue.update { it.copy(items = it.items + items) }
        items.forEach { item -> operations.start(context.getString(R.string.op_checking, item.source.name)) { read(item, it) } }
        return items.map { it.id }
    }

    /** Guard i instalacja bez pytania o każdą paczkę: makra i re-deploy. Zablokowana paczka zatrzymuje całość. */
    suspend fun installNow(source: PackageSource, options: InstallOptions, progress: ProgressReporter): String {
        val item = InstallItem(nextId++, source)
        _queue.update { it.copy(items = listOf(item)) }
        val checked = read(item, progress)
        if (checked.stage != InstallStage.REVIEW) throw IOException(checked.error)
        if (!checked.canInstall) throw IOException(context.getString(R.string.guard_blocked_error))
        install(checked, options, progress)
        val done = _queue.value.items.first { it.id == item.id }
        if (done.stage != InstallStage.DONE) throw IOException(done.error)
        clear()
        return checked.bundle!!.packageName
    }

    private suspend fun read(item: InstallItem, progress: ProgressReporter): InstallItem {
        val directory = File(workspace, item.id.toString()).apply { deleteRecursively(); mkdirs() }
        val result = try {
            val link = link() ?: throw IOException(context.getString(R.string.error_no_link))
            val space = DiskSpace.parse(link.connection.shell("df -k /data").stdout)
            val target = link.specs.target(space?.free)
            val local = fetch(item.source, directory, progress)
            val bundle = runInterruptible(Dispatchers.IO) {
                if (local.size == 1) AppBundle.open(local[0], File(directory, "parts"), target) else AppBundle.of(local, target)
            }
            val installed = AppCatalog.installedVersion(link.connection, bundle.packageName)
            val verdict = AbiGuard.check(bundle, target, installed)
            item.copy(
                stage = InstallStage.REVIEW, bundle = bundle, target = target, verdict = verdict,
                selected = runCatching { bundle.select(target).map { it.file }.toSet() }.getOrDefault(setOf(bundle.base.file)),
            )
        } catch (e: CancellationException) {
            remove(item.id)
            throw e
        } catch (e: Exception) {
            item.copy(stage = InstallStage.UNREADABLE, error = e.message ?: e.javaClass.simpleName)
        }
        edit(item.id) { result }
        return result
    }

    private suspend fun fetch(source: PackageSource, directory: File, progress: ProgressReporter): List<File> = when (source) {
        is PackageSource.Document -> {
            if (source.size > 0) progress.start(source.size)
            listOf(files.copyToCache(PhoneFile(source.uri, source.name, source.size), directory, progress::update))
        }
        is PackageSource.TvFile -> {
            val target = File(directory, PhoneFiles.safeName(source.name))
            val link = link() ?: throw IOException(context.getString(R.string.error_no_link))
            link.connection.sync { s ->
                progress.start(s.stat(source.path).size)
                target.outputStream().use { s.pull(source.path, it, progress::update) }
            }
            listOf(target)
        }
        is PackageSource.PhoneApp -> try {
            val info = context.packageManager.getApplicationInfo(source.packageName, 0)
            (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).map(::File)
        } catch (_: PackageManager.NameNotFoundException) {
            throw IOException(context.getString(R.string.error_app_gone))
        }
        is PackageSource.Local -> source.files
    }

    /** Instaluje wszystko, co przeszło Guard. */
    fun installReady() {
        val options = _queue.value.options
        _queue.value.items.filter { it.canInstall }.forEach { item ->
            edit(item.id) { it.copy(stage = InstallStage.WAITING) }
            operations.start(context.getString(R.string.op_installing, item.source.name)) { install(item, options, it) }
                .invokeOnCompletion { cause -> if (cause is CancellationException) edit(item.id) { it.copy(stage = InstallStage.REVIEW) } }
        }
    }

    private suspend fun install(item: InstallItem, options: InstallOptions, progress: ProgressReporter) {
        val bundle = item.bundle!!
        edit(item.id) { it.copy(stage = InstallStage.INSTALLING) }
        var failure: Exception? = null
        try {
            val connection = (link() ?: throw IOException(context.getString(R.string.error_no_link))).connection
            val apks = item.selected.sortedBy { it != bundle.base.file }
            val sources = apks.mapIndexed { index, file -> ApkSource(if (index == 0) "base.apk" else "$index-${file.name}", file.length(), file::inputStream) }
            progress.start(sources.sumOf { it.size } + bundle.obb.sumOf { it.file.length() })
            connection.install(sources, options, progress::update)
            if (bundle.obb.isNotEmpty()) {
                progress.advance(sources.sumOf { it.size })
                bundle.obb.forEach { obb ->
                    val path = "/sdcard/Android/obb/${bundle.packageName}/${PhoneFiles.safeName(obb.name)}"
                    connection.sync { s -> obb.file.inputStream().use { s.push(it, path, obb.file.lastModified() / 1000, progress = progress::update) } }
                    progress.advance(obb.file.length())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }
        edit(item.id) {
            if (failure == null) it.copy(stage = InstallStage.DONE)
            else it.copy(stage = InstallStage.FAILED, error = failure.message, errorCode = (failure as? InstallException)?.code)
        }
        record(item, failure)
        if (failure == null) {
            File(workspace, item.id.toString()).deleteRecursively()
            (item.source as? PackageSource.Document)?.let { remember(it) }
            onInstalled(bundle.packageName)
        }
    }

    private suspend fun record(item: InstallItem, failure: Exception?) {
        val info = item.bundle!!.base.info
        history.addInstall(
            InstallRecord(
                device = link()?.specs?.identity.orEmpty(), fileName = item.source.name, packageName = info.packageName,
                version = info.versionName ?: info.versionCode.toString(), verdict = (item.verdict?.severity ?: Severity.OK).name,
                success = failure == null, message = failure?.message.orEmpty(), time = System.currentTimeMillis(),
            ),
        )
    }

    /** Plik, do którego dostęp skończy się razem z aplikacją. */
    @Volatile private var temporary: PackageSource.Document? = null

    /** Plik do ponownego wgrania. Menedżery plików zwykle nie dają stałego dostępu, więc taki pamiętamy tylko do zamknięcia aplikacji. */
    suspend fun remember(source: PackageSource.Document) {
        val isLasting = files.persist(source.uri)
        temporary = source.takeUnless { isLasting }
        // Bez tego po restarcie wróciłaby starsza, inna paczka.
        settings.setLastApk(source.uri.toString().takeIf { isLasting })
    }

    /** Ostatni plik wybrany z telefonu. */
    suspend fun lastSource(): PackageSource.Document? {
        val uri = temporary?.uri?.toString() ?: settings.settings.first().lastApkUri ?: return null
        return try {
            files.describe(uri.toUri()).let { PackageSource.Document(it.uri, it.name, it.size) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    suspend fun launch(packageName: String) {
        val result = link()?.connection?.shell(AppCommands.launch(packageName)) ?: throw IOException(context.getString(R.string.error_no_link))
        if (!result.isSuccess) throw IOException(result.message)
    }

    private fun edit(id: Int, change: (InstallItem) -> InstallItem) =
        _queue.update { q -> q.copy(items = q.items.map { if (it.id == id) change(it) else it }) }

    companion object {
        val EXTENSIONS = setOf("apk", "xapk", "apks", "apkm")
        fun isPackage(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS
    }
}
