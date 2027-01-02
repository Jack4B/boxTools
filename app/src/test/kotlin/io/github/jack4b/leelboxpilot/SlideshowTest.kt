package io.github.jack4b.leelboxpilot

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

/** Pokaz zdjęć i filmów, który ma iść sam, bez zaglądania do telefonu. */
class SlideshowTest : ScreenTest() {
    @get:Rule val tmp = TemporaryFolder()
    private val cast get() = app.graph.mediaCast

    private inner class Gallery(private val photo: java.io.File) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
            MatrixCursor(projection!!).apply { addRow(arrayOf<Any>(uri.lastPathSegment!!, photo.length())) }
        override fun getType(uri: Uri) = if (uri.lastPathSegment!!.endsWith(".mp4")) "video/mp4" else "image/png"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(photo, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    private fun uri(name: String) = Uri.parse("content://com.example.gallery/$name")

    @Before fun gallery() {
        val photo = tmp.newFile("zdjecie.png")
        val bitmap = android.graphics.Bitmap.createBitmap(120, 80, android.graphics.Bitmap.Config.ARGB_8888)
        photo.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val provider = Gallery(photo)
        provider.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "com.example.gallery" })
        ShadowContentResolver.registerProviderInternal("com.example.gallery", provider)
        cast.updateSettings { it.copy(intervalSec = 2) }
        app.connect(tv)
    }

    private fun show(vararg names: String) = runBlocking {
        cast.castUris(names.map(::uri), replace = true)
        withTimeout(10_000) { cast.state.first { it.transport != CastTransport.NONE && !it.isLoading } }
        cast.toggleSlideshow()
    }

    private fun waitFor(name: String, timeoutMs: Long = 15_000) = runBlocking {
        withTimeout(timeoutMs) { cast.state.first { it.current?.name == name && it.transport != CastTransport.NONE && !it.isLoading } }
    }

    @Test fun `pokaz omija zly plik a po wyjsciu na TV nie wraca`() {
        app.castTv.broken = setOf("zepsute")
        show("a.png", "zepsute.png", "c.png")
        assertTrue(cast.state.value.needsAwake)
        waitFor("c.png")
        assertTrue("zły plik nie może otworzyć innego odtwarzacza", tv.commands.none { it.startsWith("am start") })
        assertEquals(1, app.castTv.launches)

        app.castTv.exitFromTv()
        runBlocking {
            withTimeout(5_000) { cast.state.first { !it.isActive } }
            delay(2_500)
        }
        assertFalse(cast.state.value.slideshow)
        assertFalse(cast.state.value.needsAwake)
        assertEquals("pokaz nie może sam wrócić na TV", 1, app.castTv.launches)

        // Przycisk w telefonie nadal uruchamia pokaz od nowa.
        cast.playIndex(0)
        waitFor("a.png")
        assertEquals(2, app.castTv.launches)
    }

    @Test fun `seria nieudanych slajdow konczy pokaz z bledem`() {
        show("a.png", "zle1.png", "zle2.png", "zle3.png")
        app.castTv.broken = setOf("a_v", "a.png", "zle")
        runBlocking { withTimeout(40_000) { cast.state.first { !it.isActive } } }
        assertTrue(cast.state.value.error != null)
    }

    @Test fun `dodanie zdjec do jednego wznawia pokaz`() {
        show("a.png")
        runBlocking { delay(300) }
        cast.castUris(listOf(uri("b.png")))
        waitFor("b.png")
    }

    @Test fun `film przez ADB ustepuje miejsca nastepnemu zdjeciu`() {
        app.castTv; app.closeCast()
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(app, uri("film.mp4")), MediaMetadataRetriever.METADATA_KEY_DURATION, "1000")
        show("a.png", "film.mp4", "c.png")
        assertEquals(CastTransport.ADB, cast.state.value.transport)
        waitFor("film.mp4")
        waitFor("c.png")
        // Ktoś włączył na TV coś innego. Pokaz się kończy i nie naciska w tym żadnych klawiszy.
        runBlocking { delay(1_500) }
        tv.foreground = "ar.tvplayer.tv"
        val keys = tv.commands.count { it.startsWith("input ") }
        runBlocking { withTimeout(10_000) { cast.state.first { !it.isActive } } }
        assertEquals(keys, tv.commands.count { it.startsWith("input ") })
    }

    @Test fun `szybkie zmiany opcji zapisuja sie wszystkie`() = runBlocking {
        repeat(5) { i ->
            cast.updateSettings { it.copy(showClock = i % 2 == 0) }
            cast.updateSettings { it.copy(showMap = i % 2 == 0) }
        }
        withTimeout(5_000) { app.graph.settings.settings.first { it.slideshow.showClock && it.slideshow.showMap } }
        delay(300)
        assertTrue(cast.state.value.settings.run { showClock && showMap })
        assertTrue(app.graph.settings.settings.first().slideshow.run { showClock && showMap })
    }
}
