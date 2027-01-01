package io.github.jack4b.leelboxpilot

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import io.github.jack4b.leelboxpilot.data.SlideFitMode
import io.github.jack4b.leelboxpilot.data.SlideQuality
import io.github.jack4b.leelboxpilot.data.SlideshowSettings
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Kompozytor slajdów 16:9 dla TV (Google Cast, odtwarzacz ADB i przeglądarka):
 * - automatycznie prostuje EXIF i stosuje ręczny obrót 90°,
 * - kadruje zdjęcia pionowe (Rozmyte tło Ambient Blur, Dopasuj, Wypełnij, Dyptyk 2×),
 * - wtapią opcjonalne nakładki EXIF, lokalną mini-mapę GPS offline oraz zegar ramki w bezpiecznych marginesach TV.
 */
object SlideRenderer {
    private const val JPEG_QUALITY_HD = 90
    private const val JPEG_QUALITY_4K = 88

    fun render(
        resolver: ContentResolver,
        primary: CastMediaItem,
        companion: CastMediaItem?,
        settings: SlideshowSettings,
        clockNowMs: Long = System.currentTimeMillis(),
    ): ByteArray? = runCatching {
        val targetW = settings.quality.width
        val targetH = settings.quality.height
        val fastPath = settings.fitMode == SlideFitMode.FIT &&
            !settings.showExif &&
            !settings.showMap &&
            !settings.showClock &&
            primary.rotationDeg % 360 == 0 &&
            companion == null

        val primaryBmp = decodeBitmap(resolver, primary.uri, targetW, primary.rotationDeg) ?: return@runCatching null
        if (fastPath) {
            return@runCatching compressJpeg(primaryBmp, settings.quality).also { primaryBmp.recycle() }
        }
        val companionBmp = if (companion != null && settings.fitMode == SlideFitMode.DIPTYCH) {
            decodeBitmap(resolver, companion.uri, targetW / 2, companion.rotationDeg)
        } else null

        val composed = try {
            composeBitmap(
                primary = primaryBmp,
                companion = companionBmp,
                exif = primary.exif,
                settings = settings,
                clockNowMs = clockNowMs,
            )
        } finally {
            primaryBmp.recycle()
            companionBmp?.recycle()
        }
        try {
            compressJpeg(composed, settings.quality)
        } finally {
            composed.recycle()
        }
    }.getOrNull()

    internal fun composeBitmap(
        primary: Bitmap,
        companion: Bitmap?,
        exif: PhotoExif?,
        settings: SlideshowSettings,
        clockNowMs: Long = System.currentTimeMillis(),
    ): Bitmap {
        val w = settings.quality.width
        val h = settings.quality.height
        val out = createBitmap(w, h)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)

        val effectiveMode = if (settings.fitMode == SlideFitMode.DIPTYCH && companion == null) {
            SlideFitMode.BLUR_BG
        } else {
            settings.fitMode
        }

        when (effectiveMode) {
            SlideFitMode.FIT -> drawFitCentered(canvas, primary, RectF(0f, 0f, w.toFloat(), h.toFloat()), shadow = false)
            SlideFitMode.FILL -> drawCenterCrop(canvas, primary, RectF(0f, 0f, w.toFloat(), h.toFloat()))
            SlideFitMode.BLUR_BG -> {
                val targetAspect = w.toFloat() / h.toFloat()
                val photoAspect = primary.width.toFloat() / primary.height.coerceAtLeast(1).toFloat()
                if (abs(photoAspect - targetAspect) > 0.03f) {
                    drawAmbientBackdrop(canvas, primary, w, h, scrimAlpha = 138)
                    drawFitCentered(canvas, primary, RectF(0f, 0f, w.toFloat(), h.toFloat()), shadow = true)
                } else {
                    drawCenterCrop(canvas, primary, RectF(0f, 0f, w.toFloat(), h.toFloat()))
                }
            }
            SlideFitMode.DIPTYCH -> {
                drawAmbientBackdrop(canvas, primary, w, h, scrimAlpha = 165)
                val padX = w * 0.032f
                val padY = h * 0.042f
                val gap = w * 0.022f
                val slotW = (w - padX * 2f - gap) * 0.5f
                val leftSlot = RectF(padX, padY, padX + slotW, h - padY)
                val rightSlot = RectF(padX + slotW + gap, padY, w - padX, h - padY)
                drawFitCentered(canvas, primary, leftSlot, shadow = true)
                if (companion != null) drawFitCentered(canvas, companion, rightSlot, shadow = true)
            }
        }

        val safeX = w * 0.042f
        val safeY = h * 0.045f

        if (settings.showClock) {
            drawClockPill(canvas, w, h, safeX, safeY, clockNowMs)
        }
        val mapLat = exif?.latitude
        val mapLon = exif?.longitude
        val mapShown = settings.showMap && mapLat != null && mapLon != null
        if (mapShown) {
            val mapW = w * 0.215f
            val mapH = h * 0.26f
            val mapRect = RectF(w - safeX - mapW, h - safeY - mapH, w - safeX, h - safeY)
            OfflineGeoMap.drawMiniMap(canvas, mapRect, mapLat, mapLon, exif.locationLabel)
        }
        if (settings.showExif && exif != null && exif.hasAnyInfo) {
            val maxBadgeW = if (mapShown) w * 0.62f else w * 0.80f
            drawExifPill(canvas, h, safeX, safeY, maxBadgeW, exif, includeLocation = !mapShown)
        }
        return out
    }

    private fun decodeBitmap(resolver: ContentResolver, uri: Uri, maxEdge: Int, rotationDeg: Int): Bitmap? {
        val source = ImageDecoder.createSource(resolver, uri)
        val raw = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > maxEdge) {
                val scale = maxEdge.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        return rotateBitmap(raw, rotationDeg)
    }

    internal fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return src
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (rotated !== src) src.recycle()
        return rotated
    }

    private fun drawAmbientBackdrop(canvas: Canvas, source: Bitmap, w: Int, h: Int, scrimAlpha: Int) {
        val smallW = 64
        val smallH = 36
        val tiny = source.scale(smallW, smallH)
        val blurred = try {
            fastBoxBlur(tiny, radius = 4, passes = 2)
        } finally {
            if (tiny !== source) tiny.recycle()
        }
        try {
            val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(blurred, null, Rect(0, 0, w, h), filterPaint)
            canvas.drawColor(Color.argb(scrimAlpha, 6, 10, 9))
        } finally {
            blurred.recycle()
        }
    }

    private fun drawFitCentered(canvas: Canvas, bitmap: Bitmap, slot: RectF, shadow: Boolean) {
        val scale = min(slot.width() / bitmap.width.coerceAtLeast(1), slot.height() / bitmap.height.coerceAtLeast(1))
        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale
        val left = slot.left + (slot.width() - drawW) * 0.5f
        val top = slot.top + (slot.height() - drawH) * 0.5f
        val dst = RectF(left, top, left + drawW, top + drawH)
        if (shadow) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(110, 0, 0, 0)
            }
            val spread = (slot.height() * 0.014f).coerceAtLeast(6f)
            canvas.drawRect(dst.left - spread * 0.5f, dst.top + spread * 0.35f, dst.right + spread * 0.5f, dst.bottom + spread * 0.85f, shadowPaint)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, null, dst, paint)
    }

    private fun drawCenterCrop(canvas: Canvas, bitmap: Bitmap, dst: RectF) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = max(dst.width() / bw, dst.height() / bh)
        val cropW = (dst.width() / scale).roundToInt().coerceIn(1, bitmap.width)
        val cropH = (dst.height() / scale).roundToInt().coerceIn(1, bitmap.height)
        val sx = ((bitmap.width - cropW) / 2).coerceAtLeast(0)
        val sy = ((bitmap.height - cropH) / 2).coerceAtLeast(0)
        val src = Rect(sx, sy, sx + cropW, sy + cropH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, src, dst, paint)
    }

    private fun drawClockPill(canvas: Canvas, w: Int, h: Int, safeX: Float, safeY: Float, nowMs: Long) {
        val date = Date(nowMs)
        val timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
        val dateText = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(date)

        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = h * 0.044f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(205, 210, 226, 221)
            textSize = h * 0.021f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val padH = h * 0.024f
        val padV = h * 0.016f
        val gap = h * 0.008f
        val contentW = max(timePaint.measureText(timeText), datePaint.measureText(dateText))
        val timeFm = timePaint.fontMetrics
        val dateFm = datePaint.fontMetrics
        val timeH = timeFm.descent - timeFm.ascent
        val dateH = dateFm.descent - dateFm.ascent
        val boxW = contentW + padH * 2f
        val boxH = timeH + gap + dateH + padV * 2f
        val rect = RectF(w - safeX - boxW, safeY, w - safeX, safeY + boxH)

        drawGlassPill(canvas, rect, h * 0.022f)
        val timeX = rect.right - padH - timePaint.measureText(timeText)
        val timeY = rect.top + padV - timeFm.ascent
        val dateX = rect.right - padH - datePaint.measureText(dateText)
        val dateY = rect.top + padV + timeH + gap - dateFm.ascent
        canvas.drawText(timeText, timeX, timeY, timePaint)
        canvas.drawText(dateText, dateX, dateY, datePaint)
    }

    private fun drawExifPill(
        canvas: Canvas,
        h: Int,
        safeX: Float,
        safeY: Float,
        maxWidth: Float,
        exif: PhotoExif,
        includeLocation: Boolean,
    ) {
        val line1 = buildList {
            exif.takenDisplay?.let(::add)
            exif.camera?.let(::add)
            if (isEmpty()) exif.resolutionText()?.let(::add)
        }.joinToString(" · ")
        val line2 = buildList {
            if (exif.exposureLine.isNotEmpty()) add(exif.exposureLine)
            if (includeLocation && !exif.locationLabel.isNullOrBlank()) add(exif.locationLabel)
        }.joinToString(" · ")
        if (line1.isEmpty() && line2.isEmpty()) return

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = h * 0.024f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 175, 232, 214)
            textSize = h * 0.019f
            typeface = Typeface.MONOSPACE
        }
        val padH = h * 0.024f
        val padV = h * 0.016f
        val gap = h * 0.008f
        val textMaxW = (maxWidth - padH * 2f).coerceAtLeast(100f)
        val shown1 = fitText(line1, titlePaint, textMaxW)
        val shown2 = fitText(line2, subPaint, textMaxW)

        val fm1 = titlePaint.fontMetrics
        val fm2 = subPaint.fontMetrics
        val h1 = if (shown1.isNotEmpty()) fm1.descent - fm1.ascent else 0f
        val h2 = if (shown2.isNotEmpty()) fm2.descent - fm2.ascent else 0f
        val textW = max(
            if (shown1.isNotEmpty()) titlePaint.measureText(shown1) else 0f,
            if (shown2.isNotEmpty()) subPaint.measureText(shown2) else 0f,
        )
        val boxW = min(maxWidth, textW + padH * 2f)
        val boxH = h1 + h2 + (if (shown1.isNotEmpty() && shown2.isNotEmpty()) gap else 0f) + padV * 2f
        val rect = RectF(safeX, h - safeY - boxH, safeX + boxW, h - safeY)

        drawGlassPill(canvas, rect, h * 0.022f)
        var cursorY = rect.top + padV
        if (shown1.isNotEmpty()) {
            canvas.drawText(shown1, rect.left + padH, cursorY - fm1.ascent, titlePaint)
            cursorY += h1 + gap
        }
        if (shown2.isNotEmpty()) {
            canvas.drawText(shown2, rect.left + padH, cursorY - fm2.ascent, subPaint)
        }
    }

    private fun drawGlassPill(canvas: Canvas, rect: RectF, radius: Float) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(188, 10, 16, 15)
            style = Paint.Style.FILL
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(44, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = (radius * 0.08f).coerceAtLeast(1.5f)
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, stroke)
    }

    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text, 0, end) + paint.measureText("…") > maxWidth) {
            end--
        }
        return text.substring(0, end).trimEnd() + "…"
    }

    /** Szybkie, w pełni przenośne rozmycie pudełkowe (bez przestarzałego RenderScript) na małej kopii tła. */
    private fun fastBoxBlur(src: Bitmap, radius: Int, passes: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        src.getPixels(pix, 0, w, 0, 0, w, h)
        repeat(passes) {
            // Poziomo
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var r = 0
                    var g = 0
                    var b = 0
                    var count = 0
                    for (dx in -radius..radius) {
                        val nx = (x + dx).coerceIn(0, w - 1)
                        val c = pix[row + nx]
                        r += (c ushr 16) and 0xff
                        g += (c ushr 8) and 0xff
                        b += c and 0xff
                        count++
                    }
                    tmp[row + x] = (0xff shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
                }
            }
            // Pionowo
            for (x in 0 until w) {
                for (y in 0 until h) {
                    var r = 0
                    var g = 0
                    var b = 0
                    var count = 0
                    for (dy in -radius..radius) {
                        val ny = (y + dy).coerceIn(0, h - 1)
                        val c = tmp[ny * w + x]
                        r += (c ushr 16) and 0xff
                        g += (c ushr 8) and 0xff
                        b += c and 0xff
                        count++
                    }
                    pix[y * w + x] = (0xff shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
                }
            }
        }
        return createBitmap(w, h).apply { setPixels(pix, 0, w, 0, 0, w, h) }
    }

    private fun compressJpeg(bitmap: Bitmap, quality: SlideQuality): ByteArray {
        val q = if (quality == SlideQuality.UHD_4K) JPEG_QUALITY_4K else JPEG_QUALITY_HD
        return ByteArrayOutputStream(256 * 1024).also { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, out)
        }.toByteArray()
    }
}
