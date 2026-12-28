package io.github.jack4b.leelboxpilot.packages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class PackagesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val leelbox = TargetDevice(listOf("armeabi-v7a", "armeabi"), sdk = 31)

    private fun open(file: File, device: TargetDevice = leelbox) = AppBundle.open(file, tmp.newFolder(), device)
    private fun check(vararg abis: String, minSdk: Int = 24, device: TargetDevice = leelbox, installed: InstalledVersion? = null) =
        AbiGuard.check(AppBundle.ofApk(TestApk.apk(tmp.newFolder(), abis = abis.toList(), minSdk = minSdk)), device, installed)

    private fun archive(name: String, vararg entries: Pair<String, File>, extra: Map<String, ByteArray> = emptyMap()) =
        TestApk.zip(File(tmp.root, name), entries.associate { it.first to it.second.readBytes() } + extra)

    @Test fun `prawdziwy podpisany APK`() {
        val file = File(javaClass.getResource("/sample-signed.apk")!!.toURI())
        val info = ApkFile.read(file)
        assertEquals("com.example.tvsample", info.packageName)
        assertEquals(21L, info.versionCode)
        assertEquals("2.1", info.versionName)
        assertEquals(24 to 35, info.minSdk to info.targetSdk)
        assertEquals("Próbka TV", info.label)
        assertEquals(listOf("android.permission.INTERNET"), info.permissions)
        assertTrue(info.hasTvLauncher && !info.hasPhoneLauncher && info.debuggable)
        assertEquals("4bd21e1320a6c4080d1f627e84e50a66f3b9d018fa62739c37c557d18657e4b7", info.certificate?.sha256)
        // Wartość odczytana z dumpsys package na Androidzie 12 po instalacji tego pliku.
        assertEquals("fe4e029a", info.certificate?.androidHash)
    }

    @Test fun `Guard macierz ABI`() {
        val blocked = check("arm64-v8a")
        assertTrue(blocked.isBlocked)
        assertTrue(blocked.findings.filterIsInstance<Finding.WrongAbi>().single().only64Bit)
        assertTrue(check("x86_64", "arm64-v8a").isBlocked)
        val x86 = check("x86")
        assertTrue(x86.isBlocked)
        assertFalse(x86.findings.filterIsInstance<Finding.WrongAbi>().single().only64Bit)
        listOf(arrayOf(), arrayOf("armeabi-v7a"), arrayOf("arm64-v8a", "armeabi-v7a"), arrayOf("armeabi")).forEach {
            assertEquals(it.toList().toString(), Severity.OK, check(*it).severity)
        }
    }

    @Test fun `Guard minSdk miejsce wersja podpis`() {
        assertEquals(listOf(Finding.SdkTooLow(33, 31)), check(minSdk = 33).findings.filterIsInstance<Finding.SdkTooLow>())
        assertFalse(check(minSdk = 31).isBlocked)
        assertEquals(Severity.WARNING, check(device = leelbox.copy(freeBytes = 10)).severity)
        assertEquals(Severity.WARNING, check(installed = InstalledVersion(22, null)).severity)
        assertEquals(Severity.OK, check(installed = InstalledVersion(21, null)).severity)
        val signed = AppBundle.ofApk(File(javaClass.getResource("/sample-signed.apk")!!.toURI()))
        assertTrue(Finding.DifferentSignature in AbiGuard.check(signed, leelbox, InstalledVersion(1, "aaaa")).findings)
        assertFalse(Finding.DifferentSignature in AbiGuard.check(signed, leelbox, InstalledVersion(1, "fe4e029a")).findings)
    }

    @Test fun `XAPK wybiera wlasciwe splity`() {
        val d = tmp.newFolder()
        val names = listOf("config.armeabi_v7a", "config.arm64_v8a", "config.pl", "config.en", "config.de", "config.hdpi", "config.xhdpi", "config.xxhdpi", "kamera", "kamera.config.arm64_v8a", "kamera.config.armeabi_v7a")
        val file = archive(
            "gra.xapk",
            "com.example.app.apk" to TestApk.apk(d, "b"),
            *names.map { n ->
                "$n.apk" to TestApk.apk(d, n, split = n, abis = when { "arm64" in n -> listOf("arm64-v8a"); "armeabi" in n -> listOf("armeabi-v7a"); else -> emptyList() })
            }.toTypedArray(),
            extra = mapOf("Android/obb/com.example.app/main.21.com.example.app.obb" to ByteArray(9), "manifest.json" to ByteArray(2)),
        )
        val bundle = open(file)
        assertEquals(
            setOf(null, "config.armeabi_v7a", "config.pl", "config.en", "config.xhdpi", "kamera", "kamera.config.armeabi_v7a"),
            bundle.select(leelbox).map { it.info.split }.toSet(),
        )
        assertEquals("main.21.com.example.app.obb", bundle.obb.single().name)
        assertFalse(AbiGuard.check(bundle, leelbox).isBlocked)
    }

    @Test fun `XAPK tylko 64 bit jest blokowany`() {
        val d = tmp.newFolder()
        val file = archive("x.apks", "base.apk" to TestApk.apk(d, "b"), "a.apk" to TestApk.apk(d, "a", split = "config.arm64_v8a", abis = listOf("arm64-v8a")))
        assertTrue(AbiGuard.check(open(file), leelbox).isBlocked)
    }

    @Test fun `warianty bundletool`() {
        val d = tmp.newFolder()
        val file = archive(
            "b.apks",
            "splits/base-master.apk" to TestApk.apk(d, "1", minSdk = 21), "splits/base-master_2.apk" to TestApk.apk(d, "2", minSdk = 30),
            "splits/base-master_3.apk" to TestApk.apk(d, "3", minSdk = 33), "standalones/standalone.apk" to TestApk.apk(d, "4", minSdk = 19),
        )
        assertEquals(30, open(file).base.info.minSdk)
    }

    @Test fun `path traversal zostaje w katalogu roboczym`() {
        val d = tmp.newFolder()
        val work = tmp.newFolder("work")
        val file = archive("z.xapk", "../../../evil.apk" to TestApk.apk(d, "b"), extra = mapOf("../../zly.obb" to ByteArray(3)))
        AppBundle.open(file, work, leelbox)
        // Plik OBB o obcej nazwie jest pomijany.
        assertEquals(listOf("0.apk"), work.list()!!.sorted())
        assertFalse(File(tmp.root, "evil.apk").exists())
    }

    @Test fun `uszkodzone pliki daja zrozumialy wyjatek`() {
        val good = TestApk.apk(tmp.newFolder())
        val bytes = good.readBytes()
        val cases = listOf(ByteArray(0), Random(1).nextBytes(5000), bytes.copyOf(bytes.size / 2))
        cases.forEach { data ->
            val f = tmp.newFile().apply { writeBytes(data) }
            assertThrows(PackageFormatException::class.java) { open(f) }
        }
        assertThrows(PackageFormatException::class.java) { open(archive("e.zip", extra = mapOf("a.txt" to ByteArray(1)))) }
        assertThrows(PackageFormatException::class.java) { open(TestApk.apk(tmp.newFolder(), split = "config.pl")) }
        // Dowolne przekłamanie manifestu nie może wywrócić aplikacji.
        val manifest = TestApk.manifest("com.example.app", 1, 24, null)
        val random = Random(7)
        repeat(3000) {
            val broken = manifest.copyOf().also { m -> repeat(3) { m[random.nextInt(m.size)] = random.nextInt().toByte() } }
            try { BinaryXml.parse(broken) } catch (_: PackageFormatException) { }
        }
    }

    @Test fun `mieszanie wersji jest odrzucane`() {
        val d = tmp.newFolder()
        val files = listOf(TestApk.apk(d, "a", code = 1), TestApk.apk(d, "b", code = 2, split = "config.pl"))
        assertThrows(PackageFormatException::class.java) { AppBundle.of(files, leelbox) }
    }
}
