package io.github.jack4b.leelboxpilot

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Odczytane lokalnie metadane EXIF zdjęcia (data, aparat, parametry ekspozycji, wymiary i GPS). */
data class PhotoExif(
    val takenAtEpochMs: Long? = null,
    val takenDisplay: String? = null,
    val camera: String? = null,
    val focalLength: String? = null,
    val aperture: String? = null,
    val shutter: String? = null,
    val iso: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationLabel: String? = null,
) {
    val hasLocation: Boolean get() = latitude != null && longitude != null
    val isPortrait: Boolean get() = height > width && width > 0

    /** Zwięzły wiersz parametrów zdjęcia, np. `24 mm · f/1.8 · 1/250 s · ISO 100`. */
    val exposureLine: String
        get() = listOfNotNull(focalLength, aperture, shutter, iso).joinToString(" · ")

    /** Nagłówek na belkę TV: data i model aparatu. */
    val headlineLine: String
        get() = listOfNotNull(takenDisplay, camera).joinToString(" · ")

    val hasAnyInfo: Boolean
        get() = takenDisplay != null || camera != null || exposureLine.isNotEmpty() || hasLocation || (width > 0 && height > 0)

    fun resolutionText(): String? = if (width > 0 && height > 0) "$width × $height px" else null

    fun coordinatesText(): String? =
        if (latitude != null && longitude != null) OfflineGeoMap.formatCoords(latitude, longitude) else null

    /** Link `geo:` do otwarcia w aplikacji Map na telefonie (Kanapilot sam nie łączy się z mapami). */
    fun geoUri(fallbackName: String = ""): String? {
        val lat = latitude ?: return null
        val lon = longitude ?: return null
        val label = (locationLabel ?: fallbackName).trim()
        val coords = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return if (label.isNotEmpty()) {
            val encoded = URLEncoder.encode(label, "UTF-8")
            "geo:$coords?q=$coords($encoded)"
        } else {
            "geo:$coords?q=$coords"
        }
    }
}

object PhotoMetadata {
    /** Odczytuje EXIF ze strumienia `content://` przy użyciu wbudowanego w system `android.media.ExifInterface`. */
    fun read(resolver: ContentResolver, uri: Uri): PhotoExif? = runCatching {
        var rawW = 0
        var rawH = 0
        var orientation = ExifInterface.ORIENTATION_NORMAL
        var epochMs: Long? = null
        var takenDisplay: String? = null
        var camera: String? = null
        var focal: String? = null
        var aperture: String? = null
        var shutter: String? = null
        var iso: String? = null
        var lat: Double? = null
        var lon: Double? = null

        resolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val rawDate = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            epochMs = rawDate?.let(::parseExifDate)
            takenDisplay = epochMs?.let(::formatDateTime)
            camera = formatCamera(
                exif.getAttribute(ExifInterface.TAG_MAKE),
                exif.getAttribute(ExifInterface.TAG_MODEL),
            )
            val focal35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
            focal = if (focal35 > 0) "$focal35 mm" else formatFocalLength(exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH))
            aperture = formatAperture(exif.getAttribute(ExifInterface.TAG_F_NUMBER))
            shutter = formatShutter(exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME))
            iso = formatIso(
                @Suppress("DEPRECATION")
                exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)
                    ?: exif.getAttribute("PhotographicSensitivity"),
            )
            rawW = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
                .takeIf { it > 0 } ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            rawH = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                .takeIf { it > 0 } ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
            orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)

            val latLon = FloatArray(2)
            @Suppress("DEPRECATION")
            val hasGps = exif.getLatLong(latLon)
            lat = latLon[0].toDouble().takeIf { hasGps && isValidCoord(it, latLon[1].toDouble()) }
            lon = latLon[1].toDouble().takeIf { lat != null }
        }

        if (rawW <= 0 || rawH <= 0) {
            runCatching {
                resolver.openInputStream(uri)?.use { boundsStream ->
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(boundsStream, null, opts)
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        rawW = opts.outWidth
                        rawH = opts.outHeight
                    }
                }
            }.let {}
        }

        val swapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val width = if (swapped) rawH else rawW
        val height = if (swapped) rawW else rawH
        val location = if (lat != null && lon != null) OfflineGeoMap.resolve(lat, lon).label else null

        PhotoExif(
            takenAtEpochMs = epochMs,
            takenDisplay = takenDisplay,
            camera = camera,
            focalLength = focal,
            aperture = aperture,
            shutter = shutter,
            iso = iso,
            width = width,
            height = height,
            latitude = lat,
            longitude = lon,
            locationLabel = location,
        ).takeIf { it.hasAnyInfo }
    }.getOrNull()

    internal fun isValidCoord(lat: Double, lon: Double): Boolean {
        if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        // (0, 0) to typowy pusty wpis GPS w niektórych edytorach zdjęć.
        if (abs(lat) < 0.0001 && abs(lon) < 0.0001) return false
        return true
    }

    internal fun parseExifDate(raw: String): Long? {
        val clean = raw.trim().take(19)
        if (clean.length < 19) return null
        return runCatching {
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply { isLenient = false }.parse(clean)?.time
        }.getOrNull()
    }

    internal fun formatDateTime(epochMs: Long): String =
        SimpleDateFormat("dd.MM.yyyy · HH:mm", Locale.getDefault()).format(Date(epochMs))

    internal fun formatCamera(make: String?, model: String?): String? {
        val cleanMake = make?.trim().orEmpty()
        val cleanModel = model?.trim().orEmpty()
        return when {
            cleanModel.isEmpty() && cleanMake.isEmpty() -> null
            cleanModel.isEmpty() -> cleanMake
            cleanMake.isEmpty() -> cleanModel
            cleanModel.startsWith(cleanMake, ignoreCase = true) -> cleanModel
            cleanMake.equals("Apple", ignoreCase = true) && cleanModel.startsWith("iPhone", ignoreCase = true) -> cleanModel
            else -> "$cleanMake $cleanModel"
        }
    }

    internal fun formatFocalLength(raw: String?): String? {
        val value = parseRational(raw) ?: return null
        if (value <= 0.0 || value > 2000.0) return null
        return if (abs(value - value.roundToInt()) < 0.05) "${value.roundToInt()} mm"
        else String.format(Locale.US, "%.1f mm", value)
    }

    internal fun formatAperture(raw: String?): String? {
        val value = parseRational(raw) ?: return null
        if (value <= 0.0 || value > 64.0) return null
        return if (abs(value - value.roundToInt()) < 0.05) "f/${value.roundToInt()}"
        else String.format(Locale.US, "f/%.1f", value)
    }

    internal fun formatShutter(raw: String?): String? {
        val value = parseRational(raw) ?: return null
        if (value <= 0.0) return null
        return when {
            value >= 1.0 -> if (abs(value - value.roundToInt()) < 0.05) "${value.roundToInt()} s" else String.format(Locale.US, "%.1f s", value)
            value >= 0.4 -> String.format(Locale.US, "%.1f s", value)
            else -> "1/${(1.0 / value).roundToInt().coerceAtLeast(1)} s"
        }
    }

    internal fun formatIso(raw: String?): String? {
        val digits = raw?.trim()?.substringBefore(',')?.substringBefore(' ')?.toIntOrNull() ?: return null
        return if (digits > 0) "ISO $digits" else null
    }

    internal fun parseRational(raw: String?): Double? {
        val clean = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if ('/' in clean) {
            val parts = clean.split('/')
            if (parts.size != 2) return null
            val num = parts[0].trim().toDoubleOrNull() ?: return null
            val den = parts[1].trim().toDoubleOrNull() ?: return null
            if (den == 0.0) return null
            return num / den
        }
        return clean.toDoubleOrNull()
    }
}
