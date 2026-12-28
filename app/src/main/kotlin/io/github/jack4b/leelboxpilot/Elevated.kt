package io.github.jack4b.leelboxpilot

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.system.exitProcess

enum class ShizukuStatus { MISSING, STOPPED, DENIED, READY }

/** Polecenia na telefonie z uprawnieniami powłoki ADB, które użytkownik nadaje w Shizuku. */
class Elevated(private val app: android.app.Application) {
    val status = MutableStateFlow(ShizukuStatus.MISSING)
    val isReady: Boolean get() = refresh() == ShizukuStatus.READY
    private val turn = Mutex()
    private var service: IBinder? = null

    init {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { service = null; refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
    }

    fun refresh(): ShizukuStatus {
        val current = when {
            runCatching { app.packageManager.getPackageInfo(PACKAGE, 0) }.isFailure -> ShizukuStatus.MISSING
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> ShizukuStatus.STOPPED
            runCatching { Shizuku.checkSelfPermission() }.getOrNull() != PackageManager.PERMISSION_GRANTED -> ShizukuStatus.DENIED
            else -> ShizukuStatus.READY
        }
        status.value = current
        return current
    }

    fun requestPermission() = Shizuku.requestPermission(1)

    fun openApp() = app.packageManager.getLaunchIntentForPackage(PACKAGE)?.let { app.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }

    private suspend fun service(): IBinder = turn.withLock {
        service?.takeIf { it.pingBinder() }?.let { return it }
        if (!isReady) throw IOException(app.getString(R.string.shizuku_not_ready))
        val answer = CompletableDeferred<IBinder>()
        val arguments = Shizuku.UserServiceArgs(ComponentName(app.packageName, PhoneShellService::class.java.name))
            .daemon(false).processNameSuffix("shell").version(BuildConfig.VERSION_CODE).debuggable(false)
        withContext(Dispatchers.Main) {
            Shizuku.bindUserService(arguments, object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) { answer.complete(binder) }
                override fun onServiceDisconnected(name: ComponentName) { service = null }
            })
        }
        val binder = withTimeoutOrNull(20_000) { answer.await() } ?: throw IOException(app.getString(R.string.shizuku_not_ready))
        binder.also { service = it }
    }

    /** Uruchamia `sh -c [command]`. Wynik i błędy idą jednym strumieniem. */
    suspend fun open(command: String): PhoneProcess {
        val binder = service()
        return runInterruptible(Dispatchers.IO) {
            val input = ParcelFileDescriptor.createPipe()
            val output = ParcelFileDescriptor.createPipe()
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeString(command)
                input[0].writeToParcel(request, 0)
                output[1].writeToParcel(request, 0)
                binder.transact(PhoneShellService.RUN, request, reply, 0)
                reply.readException()
                PhoneProcess(binder, reply.readInt(), ParcelFileDescriptor.AutoCloseOutputStream(input[1]), ParcelFileDescriptor.AutoCloseInputStream(output[0]))
            } catch (e: Exception) {
                input[1].close()
                output[0].close()
                throw IOException(e.message ?: app.getString(R.string.shizuku_not_ready), e)
            } finally {
                // Druga strona ma własne kopie. Bez zamknięcia naszych strumień nigdy by się nie skończył.
                input[0].close()
                output[1].close()
                request.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun run(command: String): String = open(command).use { process ->
        runInterruptible(Dispatchers.IO) { process.input.close(); process.output.readBytes().decodeToString() }
    }

    suspend fun install(file: File, packageName: String): String = open("cmd package install -r -i $packageName -S ${file.length()}").use { process ->
        runInterruptible(Dispatchers.IO) {
            process.input.use { out -> file.inputStream().use { it.copyTo(out) } }
            process.output.readBytes().decodeToString()
        }
    }

    private companion object {
        const val PACKAGE = "moe.shizuku.privileged.api"
    }
}

class PhoneProcess(private val service: IBinder, private val id: Int, val input: OutputStream, val output: InputStream) : Closeable {
    override fun close() {
        runCatching { input.close() }
        runCatching { output.close() }
        val request = Parcel.obtain()
        try {
            request.writeInt(id)
            runCatching { service.transact(PhoneShellService.KILL, request, null, IBinder.FLAG_ONEWAY) }
        } finally {
            request.recycle()
        }
    }
}

/** Działa poza aplikacją: Shizuku uruchamia tę klasę w procesie użytkownika `shell` i oddaje ją tylko nam. */
class PhoneShellService : Binder() {
    private val processes = ConcurrentHashMap<Int, Process>()
    private val nextId = AtomicInteger(1)

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = when (code) {
        RUN -> {
            try {
                val id = start(data.readString().orEmpty(), ParcelFileDescriptor.CREATOR.createFromParcel(data), ParcelFileDescriptor.CREATOR.createFromParcel(data))
                reply?.writeNoException()
                reply?.writeInt(id)
            } catch (e: IOException) {
                reply?.writeException(IllegalStateException(e.message))
            }
            true
        }

        KILL -> {
            processes.remove(data.readInt())?.destroyForcibly()
            true
        }

        DESTROY -> {
            processes.values.forEach { it.destroyForcibly() }
            exitProcess(0)
        }

        else -> super.onTransact(code, data, reply, flags)
    }

    private fun start(command: String, input: ParcelFileDescriptor, output: ParcelFileDescriptor): Int {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val id = nextId.getAndIncrement()
        processes[id] = process
        thread { pump(ParcelFileDescriptor.AutoCloseInputStream(input), process.outputStream) }
        thread {
            pump(process.inputStream, ParcelFileDescriptor.AutoCloseOutputStream(output))
            processes.remove(id)?.destroy()
        }
        return id
    }

    private fun pump(from: InputStream, to: OutputStream) {
        try {
            from.use { source ->
                to.use { target ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        target.write(buffer, 0, count)
                        target.flush()
                    }
                }
            }
        } catch (_: IOException) {
            // Druga strona zamknęła strumień.
        }
    }

    companion object {
        const val RUN = IBinder.FIRST_CALL_TRANSACTION
        const val KILL = IBinder.FIRST_CALL_TRANSACTION + 1
        /** Stały numer z protokołu Shizuku: koniec usługi. */
        const val DESTROY = 16_777_115
    }
}
