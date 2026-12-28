package io.github.jack4b.leelboxpilot.packages

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Fakty o jednym pliku APK, odczytane na telefonie bez udziału przystawki. */
data class ApkInfo(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    val minSdk: Int,
    val targetSdk: Int,
    /** null oznacza APK bazowy. */
    val split: String?,
    val abis: Set<String>,
    val size: Long,
    val certificate: CertificateDigest?,
    val permissions: List<String>,
    val label: String?,
    val hasTvLauncher: Boolean,
    val hasPhoneLauncher: Boolean,
    val testOnly: Boolean,
    val debuggable: Boolean,
)

/**
 * @property sha256 odcisk certyfikatu podpisu
 * @property androidHash skrót, który `dumpsys package` pokazuje przy zainstalowanej aplikacji
 */
data class CertificateDigest(val sha256: String, val androidHash: String)

object ApkFile {
    private const val MANIFEST = "AndroidManifest.xml"
    private const val MAX_MANIFEST = 8 * 1024 * 1024

    fun read(file: File): ApkInfo = try {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(MANIFEST) ?: throw PackageFormatException("Plik nie zawiera manifestu aplikacji")
            val elements = BinaryXml.parse(zip.getInputStream(entry).use { it.readLimited(MAX_MANIFEST) })
            val abis = zip.entries().asSequence().mapNotNull { NATIVE_LIB.matchEntire(it.name)?.groupValues?.get(1) }.toSet()
            describe(elements, abis, file.length(), certificate(file, zip))
        }
    } catch (e: ZipException) {
        throw PackageFormatException("Plik jest uszkodzony lub nie jest paczką aplikacji", e)
    }

    private val NATIVE_LIB = Regex("lib/([^/]+)/[^/]+\\.so")

    private fun describe(all: List<BinaryXml.Element>, abis: Set<String>, size: Long, certificate: CertificateDigest?): ApkInfo {
        val manifest = all.firstOrNull { it.name == "manifest" && it.depth == 0 } ?: throw PackageFormatException("Uszkodzony manifest")
        val packageName = manifest["package"]?.string.orEmpty()
        if (!PACKAGE_NAME.matches(packageName)) throw PackageFormatException("Nieprawidłowa nazwa pakietu")
        val sdk = all.firstOrNull { it.name == "uses-sdk" }
        val application = all.firstOrNull { it.name == "application" }
        val minSdk = sdk?.get(Attr.MIN_SDK)?.let { it.int ?: PREVIEW_SDK } ?: 1
        val categories = all.filter { it.name == "category" }.mapNotNull { it[Attr.NAME]?.string }
        val code = (manifest[Attr.VERSION_CODE]?.int ?: 0).toLong() and 0xffffffffL
        val major = (manifest[Attr.VERSION_CODE_MAJOR]?.int ?: 0).toLong()
        return ApkInfo(
            packageName = packageName,
            versionCode = major shl 32 or code,
            versionName = manifest[Attr.VERSION_NAME]?.string,
            minSdk = minSdk,
            targetSdk = sdk?.get(Attr.TARGET_SDK)?.let { it.int ?: PREVIEW_SDK } ?: minSdk,
            split = manifest["split"]?.string?.takeIf(String::isNotEmpty),
            abis = abis,
            size = size,
            certificate = certificate,
            permissions = all.filter { it.name == "uses-permission" }.mapNotNull { it[Attr.NAME]?.string }.distinct(),
            label = application?.get(Attr.LABEL)?.string,
            hasTvLauncher = "android.intent.category.LEANBACK_LAUNCHER" in categories,
            hasPhoneLauncher = "android.intent.category.LAUNCHER" in categories,
            testOnly = application?.get(Attr.TEST_ONLY)?.boolean ?: false,
            debuggable = application?.get(Attr.DEBUGGABLE)?.boolean ?: false,
        )
    }

    /** Certyfikat z bloku podpisu v3/v2, a gdy go nie ma, z podpisu JAR (v1). */
    private fun certificate(file: File, zip: ZipFile): CertificateDigest? {
        val der = runCatching { signingBlockCertificate(file) }.getOrNull() ?: runCatching {
            zip.entries().asSequence().firstOrNull { V1_SIGNATURE.matches(it.name) }?.let { entry ->
                zip.getInputStream(entry).use { CertificateFactory.getInstance("X.509").generateCertificates(it) }.first().encoded
            }
        }.getOrNull() ?: return null
        val sha = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        return CertificateDigest(sha, Integer.toHexString(der.contentHashCode()))
    }

    private val V1_SIGNATURE = Regex("META-INF/[^/]+\\.(RSA|DSA|EC)")

    private fun signingBlockCertificate(file: File): ByteArray? = RandomAccessFile(file, "r").use { raf ->
        val tail = ByteArray(minOf(raf.length(), 65_557L).toInt())
        raf.seek(raf.length() - tail.size)
        raf.readFully(tail)
        val end = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        val eocd = (tail.size - 22 downTo 0).firstOrNull { end.getInt(it) == 0x06054b50 } ?: return null
        val directory = end.getInt(eocd + 16).toLong() and 0xffffffffL
        val footer = ByteArray(24)
        raf.seek(directory - 24)
        raf.readFully(footer)
        if (footer.copyOfRange(8, 24).decodeToString() != "APK Sig Block 42") return null
        val size = ByteBuffer.wrap(footer).order(ByteOrder.LITTLE_ENDIAN).long
        if (size !in 32..32L * 1024 * 1024) return null
        val block = ByteArray((size - 24).toInt())
        raf.seek(directory - size)
        raf.readFully(block)
        val pairs = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
        val signers = HashMap<Int, ByteBuffer>()
        while (pairs.remaining() >= 12) {
            val value = pairs.slice(pairs.long.toInt())
            signers[value.int] = value.slice().order(ByteOrder.LITTLE_ENDIAN)
        }
        val scheme = signers[0xf05368c0.toInt()] ?: signers[0x7109871a] ?: return null
        // signers → signer → signed data → (digests, certificates) → pierwszy certyfikat
        val signedData = scheme.sized().sized().sized()
        signedData.sized()
        val certificate = signedData.sized().sized()
        ByteArray(certificate.remaining()).also(certificate::get)
    }

    private fun ByteBuffer.sized(): ByteBuffer = slice(int)

    private fun ByteBuffer.slice(length: Int): ByteBuffer {
        if (length < 0 || length > remaining()) throw PackageFormatException("Uszkodzony blok podpisu")
        val part = slice().order(ByteOrder.LITTLE_ENDIAN)
        part.limit(length)
        position(position() + length)
        return part
    }

    /** Wersje poglądowe Androida podają nazwę kodową zamiast numeru. */
    private const val PREVIEW_SDK = 10_000

    val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")

    private object Attr {
        const val LABEL = 0x01010001
        const val NAME = 0x01010003
        const val DEBUGGABLE = 0x0101000f
        const val MIN_SDK = 0x0101020c
        const val VERSION_CODE = 0x0101021b
        const val VERSION_NAME = 0x0101021c
        const val TARGET_SDK = 0x01010270
        const val TEST_ONLY = 0x01010272
        const val VERSION_CODE_MAJOR = 0x01010576
    }
}

internal fun InputStream.readLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        if (out.size() + read > limit) throw PackageFormatException("Plik w paczce jest podejrzanie duży")
        out.write(buffer, 0, read)
    }
}
