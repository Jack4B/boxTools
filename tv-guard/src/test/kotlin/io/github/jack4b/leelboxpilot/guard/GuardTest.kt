package io.github.jack4b.leelboxpilot.guard

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.TextView
import io.github.jack4b.leelboxpilot.adb.FakeAdbd
import io.github.jack4b.leelboxpilot.tools.FakeTv
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], qualifiers = "pl")
class GuardTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val backdoor = "com.oemservice"

    private fun watch(vararg packages: String) = Settings.Global.putString(context.contentResolver, "kanapilot_guard", packages.joinToString(","))
    private fun set(state: Int) = context.packageManager.setApplicationEnabledSetting(backdoor, state, 0)
    private fun install() = shadowOf(context.packageManager).installPackage(PackageInfo().apply {
        packageName = backdoor
        applicationInfo = ApplicationInfo().apply { packageName = backdoor; enabled = true }
    })

    /** TV, na którym polecenie `pm` naprawdę zmienia stan pakietu. */
    private fun tv(auth: FakeAdbd.Auth = FakeAdbd.Auth.NONE) = FakeTv(auth, override = {
        if ("pm disable-user --user 0 $backdoor" in it) set(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER)
        null
    })

    private fun check(tv: FakeTv, force: Boolean = false, ask: Boolean = false) = runBlocking { Guard.check(context, force, ask, tv.adbd.port) }

    @Test fun `wylacza pakiet ktory wrocil i nie laczy sie bez potrzeby`() = tv().use { tv ->
        install(); watch(backdoor)
        assertEquals(Guard.Result.OK, check(tv))
        assertTrue(tv.commands.single().let { "am force-stop $backdoor" in it && "settings put global kanapilot_guard_seen" in it })
        assertEquals(Guard.Result.OK, check(tv))
        assertEquals("nic nie wróciło, więc bez połączenia", 1, tv.commands.size)
        set(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        assertEquals(Guard.Result.OK, check(tv))
        assertEquals(2, tv.commands.size)
    }

    @Test fun `bez listy i ze zla nazwa niczego nie rusza`() = tv().use { tv ->
        install()
        assertEquals(Guard.Result.IDLE, check(tv, force = true, ask = true))
        watch("com.oemservice; reboot", "x")
        assertEquals(Guard.Result.IDLE, check(tv, force = true, ask = true))
        assertTrue(tv.commands.isEmpty())
    }

    @Test fun `po odmowie nie pyta w tle`() {
        install(); watch(backdoor)
        tv(FakeAdbd.Auth.REJECT).use { tv ->
            assertEquals(Guard.Result.NOT_ALLOWED, check(tv, force = true, ask = true))
        }
        tv().use { tv ->
            assertEquals(Guard.Result.NOT_ALLOWED, check(tv, force = true))
            assertTrue(tv.commands.isEmpty())
            assertEquals("ponowna próba na ekranie", Guard.Result.OK, check(tv, force = true, ask = true))
        }
    }

    @Test fun `rozpoznaje zgode ktorej TV nie zapamietal`() = tv(FakeAdbd.Auth.APPROVE).use { tv ->
        install(); watch(backdoor)
        assertEquals(Guard.Result.NOT_REMEMBERED, check(tv, force = true, ask = true))
    }

    @Test fun `ekran otwiera sie i pokazuje wynik`() {
        val activity = Robolectric.buildActivity(Main::class.java).setup().get()
        val status = activity.findViewById<TextView>(R.id.status)
        val end = System.nanoTime() + 10_000_000_000
        while (status.text != context.getString(R.string.idle) && System.nanoTime() < end) { Thread.sleep(50); ShadowLooper.idleMainLooper() }
        assertEquals(context.getString(R.string.idle), status.text)
    }
}
