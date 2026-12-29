package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeScreensTest {
    private val google = "com.google.android.apps.tv.launcherx"
    private val setup = "com.google.android.tungsten.setupwraith"
    private val other = "com.example.launcher"

    private fun on(tv: FakeTv, block: suspend (AdbConnection) -> Unit) = tv.use {
        runBlocking { AdbConnection.connect("127.0.0.1", tv.adbd.port, AdbKey.generate(), AdbTls({ error("bez TLS") }) { _, _, _ -> error("bez TLS") }, "test").use { block(it) } }
    }

    @Test fun `inny ekran wymaga zgody a powrot przywraca wszystko`() {
        val tv = FakeTv()
        on(tv) { c ->
            val asked = HomeScreens.choose(c, other, disableBlockers = false) as HomeScreens.Result.Blocked
            assertEquals(listOf(google, setup), asked.blockers.map { it.packageName })
            assertTrue(tv.disabled.isEmpty() && tv.commands.none { "set-home" in it })

            assertEquals("kreatora nie da się wybrać", listOf(google, other), HomeScreens.read(c).choices.map { it.packageName })

            tv.commands.clear()
            assertEquals(HomeScreens.Result.Done, HomeScreens.choose(c, other, disableBlockers = true))
            assertEquals("ekran w użyciu na końcu", listOf(setup, google), tv.commands.filter { it.startsWith("pm disable") }.map { it.substringAfterLast(' ') })
            assertEquals(listOf(google to false, setup to false, other to true), HomeScreens.read(c).all.map { it.packageName to it.isEnabled })

            assertEquals(HomeScreens.Result.Done, HomeScreens.choose(c, google, disableBlockers = false))
            assertTrue(tv.disabled.isEmpty())
        }
    }

    @Test fun `nieudana zmiana cofa sie sama`() {
        val tv = FakeTv(override = { if (it == SystemCommands.CURRENT_HOME) "$google/.home.HomeActivity" else null })
        on(tv) { c ->
            assertEquals(HomeScreens.Result.Refused, HomeScreens.choose(c, other, disableBlockers = true))
            assertTrue(tv.disabled.isEmpty())
        }
    }

    @Test fun `ekran uspiony przez system nie jest do wyboru`() {
        val tv = FakeTv().apply { disabled += other; asleep = other }
        on(tv) { c ->
            assertEquals(listOf(google, setup), HomeScreens.read(c).all.map { it.packageName })
            tv.asleep = null
            assertEquals(listOf(google, setup, other), HomeScreens.read(c).all.map { it.packageName })
        }
    }

    @Test fun `wylaczony ekran na starszym systemie`() {
        val dump = """
            Activity Resolver Table:
              Non-Data Actions:
                  android.intent.action.MAIN:
                    1a2b3c4 com.google.android.tvlauncher/.settings.Settings filter 9f8e7d
                      Action: "android.intent.action.MAIN"
                    5d6e7f8 com.google.android.tvlauncher/.MainActivity filter 1c2d3e4
                      Action: "android.intent.action.MAIN"
                      Category: "android.intent.category.HOME"
                      Category: "android.intent.category.DEFAULT"
                      mPriority=2, mOrder=0, mHasPartialTypes=false
        """.trimIndent()
        assertEquals(listOf(HomeScreen("com.google.android.tvlauncher/.MainActivity", 5)), HomeScreens.parseDump(dump))
    }
}
