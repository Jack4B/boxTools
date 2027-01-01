package io.github.jack4b.leelboxpilot

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.withClip
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Całkowicie lokalna (offline) mini-mapa wektorowa i baza miejscowości dla współrzędnych GPS ze zdjęć EXIF.
 * Nigdy nie łączy się z internetem ani nie wysyła lokalizacji poza urządzenie.
 */
object OfflineGeoMap {
    enum class Region(val minLat: Double, val maxLat: Double, val minLon: Double, val maxLon: Double) {
        POLAND(48.6, 55.2, 13.7, 24.6),
        EUROPE(34.5, 71.5, -11.5, 42.0),
        WORLD(-60.0, 78.0, -170.0, 180.0),
    }

    data class City(val name: String, val country: String, val lat: Double, val lon: Double)

    data class ResolvedLocation(
        val label: String,
        val region: Region,
        val nearestCity: City?,
        val distanceKm: Double,
    )

    fun chooseRegion(lat: Double, lon: Double): Region = when {
        lat in 48.8..55.0 && lon in 14.0..24.3 -> Region.POLAND
        lat in 35.0..71.0 && lon in -10.8..41.0 -> Region.EUROPE
        else -> Region.WORLD
    }

    /** Wyznacza najbliższą znaną miejscowość i czytelny podpis 100% offline. */
    fun resolve(lat: Double, lon: Double): ResolvedLocation {
        val region = chooseRegion(lat, lon)
        var best: City? = null
        var bestKm = Double.MAX_VALUE
        for (city in CITIES) {
            val d = haversineKm(lat, lon, city.lat, city.lon)
            if (d < bestKm) {
                bestKm = d
                best = city
            }
        }
        val label = when {
            best != null && bestKm <= 40.0 -> "${best.name}, ${best.country}"
            best != null && bestKm <= 160.0 -> "~${bestKm.roundToInt()} km · ${best.name}"
            else -> formatCoords(lat, lon)
        }
        return ResolvedLocation(label, region, best, bestKm)
    }

    fun formatCoords(lat: Double, lon: Double): String {
        val ns = if (lat >= 0) "N" else "S"
        val ew = if (lon >= 0) "E" else "W"
        return String.format(Locale.US, "%.2f°%s, %.2f°%s", kotlin.math.abs(lat), ns, kotlin.math.abs(lon), ew)
    }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLon = (lon2 - lon1) * PI / 180.0
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) *
            sin(dLon / 2) * sin(dLon / 2)
        return r * 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    }

    fun polygonsFor(region: Region): List<FloatArray> = when (region) {
        Region.POLAND -> listOf(POLAND_POLY)
        Region.EUROPE -> EUROPE_POLYS
        Region.WORLD -> WORLD_POLYS
    }

    /**
     * Rysuje półprzezroczystą kartę mini-mapy GPS w zadanym prostokącie (zarówno na slajdzie 16:9 dla TV,
     * jak i w podglądzie EXIF na telefonie).
     */
    fun drawMiniMap(
        canvas: Canvas,
        bounds: RectF,
        lat: Double,
        lon: Double,
        locationLabel: String? = null,
        opaqueCard: Boolean = false,
    ) {
        val info = resolve(lat, lon)
        val region = info.region
        val radius = (bounds.width() * 0.08f).coerceAtLeast(12f)
        val pad = bounds.width() * 0.06f
        val footerH = bounds.height() * 0.30f
        val mapRect = RectF(bounds.left + pad, bounds.top + pad, bounds.right - pad, bounds.bottom - footerH)

        // Półprzezroczyste ciemne szkło na TV lub pełny grafit w arkuszu na telefonie (ostry kontrast w jasnym motywie)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (opaqueCard) Color.rgb(15, 22, 20) else Color.argb(196, 12, 18, 17)
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = (bounds.width() * 0.005f).coerceAtLeast(1.5f)
        }
        canvas.drawRoundRect(bounds, radius, radius, bgPaint)
        canvas.drawRoundRect(bounds, radius, radius, borderPaint)

        // Delikatna siatka współrzędnych w polu mapy
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(26, 126, 231, 200)
            strokeWidth = (bounds.width() * 0.003f).coerceAtLeast(1f)
        }
        for (i in 1..2) {
            val gx = mapRect.left + mapRect.width() * (i / 3f)
            val gy = mapRect.top + mapRect.height() * (i / 3f)
            canvas.drawLine(gx, mapRect.top, gx, mapRect.bottom, gridPaint)
            canvas.drawLine(mapRect.left, gy, mapRect.right, gy, gridPaint)
        }

        // Projekcja z korekcją cos(środek szerokości), by Polska i Europa zachowały naturalne proporcje
        val midLatRad = ((region.minLat + region.maxLat) * 0.5) * PI / 180.0
        val lonScale = cos(midLatRad).coerceAtLeast(0.45)
        val spanLon = (region.maxLon - region.minLon) * lonScale
        val spanLat = region.maxLat - region.minLat
        val scale = minOf(mapRect.width() / spanLon.toFloat(), mapRect.height() / spanLat.toFloat())
        val drawnW = spanLon.toFloat() * scale
        val drawnH = spanLat.toFloat() * scale
        val ox = mapRect.left + (mapRect.width() - drawnW) * 0.5f
        val oy = mapRect.top + (mapRect.height() - drawnH) * 0.5f

        fun projectX(pLon: Double): Float = ox + ((pLon - region.minLon) * lonScale).toFloat() * scale
        fun projectY(pLat: Double): Float = oy + (region.maxLat - pLat).toFloat() * scale

        val landFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 126, 231, 200)
            style = Paint.Style.FILL
        }
        val landStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 126, 231, 200)
            style = Paint.Style.STROKE
            strokeWidth = (bounds.width() * 0.006f).coerceAtLeast(1.5f)
            strokeJoin = Paint.Join.ROUND
        }

        canvas.withClip(mapRect) {
            for (poly in polygonsFor(region)) {
                if (poly.size < 6) continue
                val path = Path()
                path.moveTo(projectX(poly[1].toDouble()), projectY(poly[0].toDouble()))
                var i = 2
                while (i + 1 < poly.size) {
                    path.lineTo(projectX(poly[i + 1].toDouble()), projectY(poly[i].toDouble()))
                    i += 2
                }
                path.close()
                drawPath(path, landFill)
                drawPath(path, landStroke)
            }

            // Pinezka GPS z poświatą
            val px = projectX(lon).coerceIn(mapRect.left + 8f, mapRect.right - 8f)
            val py = projectY(lat).coerceIn(mapRect.top + 8f, mapRect.bottom - 8f)
            val pinR = (bounds.width() * 0.022f).coerceIn(4f, 16f)
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(75, 114, 239, 204)
                style = Paint.Style.FILL
            }
            val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(114, 239, 204)
                style = Paint.Style.FILL
            }
            val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            drawCircle(px, py, pinR * 2.5f, haloPaint)
            drawCircle(px, py, pinR * 1.25f, pinPaint)
            drawCircle(px, py, pinR * 0.55f, corePaint)
        }

        // Podpis miejscowości + współrzędne na dole karty
        val titleText = ellipsize(locationLabel?.takeIf(String::isNotBlank) ?: info.label, 24)
        val coordsText = formatCoords(lat, lon)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (footerH * 0.36f).coerceIn(11f, 44f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 205, 224, 219)
            textSize = (footerH * 0.27f).coerceIn(9f, 34f)
            typeface = Typeface.MONOSPACE
        }
        val textX = bounds.left + pad
        val titleY = mapRect.bottom + footerH * 0.44f
        val subY = mapRect.bottom + footerH * 0.82f
        canvas.drawText(titleText, textX, titleY, titlePaint)
        canvas.drawText(coordsText, textX, subY, subPaint)
    }

    private fun ellipsize(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take(maxChars - 1) + "…"

    // Kontury wektorowe (pary lat, lon) — lekkie, czytelne i całkowicie offline.
    private val POLAND_POLY = floatArrayOf(
        53.92f, 14.22f, 54.45f, 16.30f, 54.83f, 18.30f, 54.40f, 18.65f, 54.45f, 19.65f,
        54.36f, 22.79f, 53.96f, 23.50f, 53.10f, 23.90f, 52.10f, 23.60f, 51.20f, 23.95f,
        50.45f, 24.15f, 49.02f, 22.86f, 49.40f, 21.20f, 49.18f, 20.08f, 49.55f, 18.85f,
        50.00f, 18.10f, 50.25f, 17.00f, 50.75f, 15.65f, 50.90f, 14.82f, 51.60f, 14.70f,
        52.60f, 14.55f, 53.30f, 14.20f,
    )

    private val EUROPE_POLYS = listOf(
        // Europa kontynentalna
        floatArrayOf(
            36.1f, -5.4f, 37.0f, -9.0f, 43.0f, -9.3f, 43.5f, -1.8f, 48.5f, -4.5f, 51.0f, 2.0f,
            53.5f, 6.0f, 55.5f, 8.2f, 57.7f, 10.6f, 54.6f, 10.2f, 54.0f, 14.2f, 54.8f, 18.3f,
            55.0f, 21.0f, 59.5f, 24.8f, 60.2f, 30.0f, 65.5f, 25.0f, 69.5f, 31.0f, 70.5f, 40.0f,
            47.0f, 40.0f, 45.0f, 36.5f, 46.5f, 30.8f, 41.2f, 29.0f, 40.5f, 23.0f, 36.5f, 22.5f,
            40.5f, 19.5f, 45.5f, 13.7f, 42.0f, 15.5f, 38.0f, 16.0f, 40.8f, 14.2f, 44.4f, 8.9f,
            43.3f, 5.4f, 42.4f, 3.2f, 36.7f, -2.5f,
        ),
        // Skandynawia
        floatArrayOf(
            58.0f, 7.0f, 60.5f, 5.0f, 63.5f, 8.5f, 68.5f, 15.0f, 71.1f, 25.8f, 70.0f, 31.0f,
            66.0f, 25.5f, 60.0f, 24.5f, 60.0f, 19.0f, 56.0f, 15.5f, 55.4f, 12.8f, 59.0f, 11.2f,
        ),
        // Wielka Brytania
        floatArrayOf(
            50.1f, -5.5f, 51.4f, -3.5f, 53.5f, -3.1f, 58.6f, -5.0f, 58.6f, -3.0f, 56.0f, -2.5f,
            52.7f, 1.7f, 51.1f, 1.4f,
        ),
        // Irlandia
        floatArrayOf(51.5f, -9.8f, 54.4f, -9.9f, 55.2f, -6.2f, 52.2f, -6.4f),
        // Islandia
        floatArrayOf(63.5f, -22.5f, 66.2f, -23.5f, 66.4f, -14.5f, 64.2f, -14.0f),
        // Sycylia + Sardynia + Kreta
        floatArrayOf(38.2f, 12.5f, 38.2f, 15.6f, 36.7f, 15.1f, 37.5f, 12.6f),
        floatArrayOf(41.2f, 8.2f, 41.2f, 9.7f, 39.0f, 9.5f, 39.0f, 8.3f),
        floatArrayOf(35.5f, 23.5f, 35.5f, 26.3f, 34.9f, 26.2f, 35.0f, 23.6f),
    )

    private val WORLD_POLYS = listOf(
        // Ameryka Północna
        floatArrayOf(
            70f, -162f, 70f, -95f, 60f, -64f, 45f, -60f, 25f, -80f, 15f, -84f, 8f, -78f,
            18f, -104f, 32f, -117f, 50f, -128f, 60f, -145f, 62f, -166f,
        ),
        // Ameryka Południowa
        floatArrayOf(
            11f, -75f, 6f, -52f, -6f, -35f, -23f, -43f, -40f, -62f, -55f, -68f,
            -42f, -74f, -18f, -71f, -5f, -81f, 6f, -77f,
        ),
        // Europa + Azja
        floatArrayOf(
            36f, -9f, 48f, -4f, 55f, 8f, 70f, 26f, 73f, 85f, 70f, 170f, 55f, 160f, 35f, 140f,
            22f, 114f, 10f, 106f, 1f, 103f, 22f, 88f, 8f, 77f, 25f, 67f, 13f, 44f, 31f, 35f,
            37f, 27f, 45f, 13f, 43f, 3f,
        ),
        // Afryka
        floatArrayOf(
            36f, -6f, 37f, 11f, 31f, 32f, 12f, 51f, -10f, 40f, -35f, 20f, -18f, 12f,
            4f, 9f, 5f, -8f, 15f, -17f, 28f, -13f,
        ),
        // Australia
        floatArrayOf(-12f, 130f, -12f, 142f, -28f, 153f, -38f, 145f, -34f, 115f, -21f, 114f),
    )

    private val CITIES = listOf(
        // Polska — miasta, morze, góry, Mazury
        City("Warszawa", "Polska", 52.23, 21.01),
        City("Kraków", "Polska", 50.06, 19.94),
        City("Wrocław", "Polska", 51.11, 17.04),
        City("Poznań", "Polska", 52.41, 16.93),
        City("Gdańsk", "Polska", 54.35, 18.65),
        City("Gdynia", "Polska", 54.52, 18.53),
        City("Sopot", "Polska", 54.44, 18.56),
        City("Szczecin", "Polska", 53.43, 14.55),
        City("Łódź", "Polska", 51.76, 19.46),
        City("Katowice", "Polska", 50.26, 19.02),
        City("Lublin", "Polska", 51.25, 22.57),
        City("Białystok", "Polska", 53.13, 23.16),
        City("Bydgoszcz", "Polska", 53.12, 18.01),
        City("Toruń", "Polska", 53.01, 18.60),
        City("Rzeszów", "Polska", 50.04, 22.00),
        City("Olsztyn", "Polska", 53.78, 20.49),
        City("Kielce", "Polska", 50.87, 20.63),
        City("Opole", "Polska", 50.67, 17.92),
        City("Zielona Góra", "Polska", 51.94, 15.51),
        City("Gorzów Wlkp.", "Polska", 52.73, 15.24),
        City("Częstochowa", "Polska", 50.81, 19.12),
        City("Radom", "Polska", 51.40, 21.15),
        City("Bielsko-Biała", "Polska", 49.82, 19.04),
        City("Zakopane", "Polska", 49.30, 19.95),
        City("Karpacz", "Polska", 50.77, 15.74),
        City("Szklarska Poręba", "Polska", 50.83, 15.52),
        City("Krynica-Zdrój", "Polska", 49.42, 20.96),
        City("Solina", "Polska", 49.40, 22.45),
        City("Hel", "Polska", 54.61, 18.80),
        City("Władysławowo", "Polska", 54.79, 18.40),
        City("Łeba", "Polska", 54.76, 17.56),
        City("Ustka", "Polska", 54.58, 16.86),
        City("Kołobrzeg", "Polska", 54.18, 15.58),
        City("Międzyzdroje", "Polska", 53.93, 14.45),
        City("Świnoujście", "Polska", 53.91, 14.25),
        City("Mikołajki", "Polska", 53.80, 21.57),
        City("Giżycko", "Polska", 54.04, 21.77),
        City("Augustów", "Polska", 53.84, 22.98),
        City("Kazimierz Dolny", "Polska", 51.32, 21.95),
        City("Sandomierz", "Polska", 50.68, 21.75),
        City("Zamość", "Polska", 50.72, 23.25),
        City("Malbork", "Polska", 54.04, 19.03),
        // Europa
        City("Berlin", "DE", 52.52, 13.40),
        City("Monachium", "DE", 48.14, 11.58),
        City("Hamburg", "DE", 53.55, 9.99),
        City("Frankfurt", "DE", 50.11, 8.68),
        City("Drezno", "DE", 51.05, 13.74),
        City("Praga", "CZ", 50.08, 14.44),
        City("Brno", "CZ", 49.20, 16.61),
        City("Wiedeń", "AT", 48.21, 16.37),
        City("Salzburg", "AT", 47.80, 13.05),
        City("Innsbruck", "AT", 47.27, 11.40),
        City("Bratysława", "SK", 48.15, 17.11),
        City("Budapeszt", "HU", 47.50, 19.04),
        City("Paryż", "FR", 48.86, 2.35),
        City("Nicea", "FR", 43.71, 7.26),
        City("Lyon", "FR", 45.76, 4.84),
        City("Marsylia", "FR", 43.30, 5.37),
        City("Londyn", "UK", 51.51, -0.13),
        City("Edynburg", "UK", 55.95, -3.19),
        City("Manchester", "UK", 53.48, -2.24),
        City("Dublin", "IE", 53.35, -6.26),
        City("Amsterdam", "NL", 52.37, 4.90),
        City("Bruksela", "BE", 50.85, 4.35),
        City("Zurych", "CH", 47.37, 8.54),
        City("Genewa", "CH", 46.20, 6.14),
        City("Rzym", "IT", 41.90, 12.50),
        City("Mediolan", "IT", 45.46, 9.19),
        City("Wenecja", "IT", 45.44, 12.32),
        City("Florencja", "IT", 43.77, 11.26),
        City("Neapol", "IT", 40.85, 14.27),
        City("Palermo", "IT", 38.12, 13.36),
        City("Katania", "IT", 37.50, 15.09),
        City("Bari", "IT", 41.12, 16.87),
        City("Madryt", "ES", 40.42, -3.70),
        City("Barcelona", "ES", 41.39, 2.17),
        City("Walencja", "ES", 39.47, -0.38),
        City("Malaga", "ES", 36.72, -4.42),
        City("Alicante", "ES", 38.35, -0.49),
        City("Palma de Mallorca", "ES", 39.57, 2.65),
        City("Teneryfa", "ES", 28.29, -16.63),
        City("Gran Canaria", "ES", 27.96, -15.59),
        City("Lizbona", "PT", 38.72, -9.14),
        City("Porto", "PT", 41.16, -8.63),
        City("Faro", "PT", 37.02, -7.93),
        City("Madera", "PT", 32.67, -16.92),
        City("Ateny", "GR", 37.98, 23.73),
        City("Saloniki", "GR", 40.64, 22.94),
        City("Heraklion", "GR", 35.34, 25.14),
        City("Rodos", "GR", 36.43, 28.22),
        City("Korfu", "GR", 39.62, 19.92),
        City("Santorini", "GR", 36.39, 25.46),
        City("Split", "HR", 43.51, 16.44),
        City("Dubrownik", "HR", 42.65, 18.09),
        City("Zadar", "HR", 44.12, 15.23),
        City("Zagrzeb", "HR", 45.81, 15.98),
        City("Lublana", "SI", 46.06, 14.51),
        City("Kotor", "ME", 42.42, 18.77),
        City("Tirana", "AL", 41.33, 19.82),
        City("Sofia", "BG", 42.70, 23.32),
        City("Warna", "BG", 43.21, 27.92),
        City("Burgas", "BG", 42.50, 27.47),
        City("Bukareszt", "RO", 44.43, 26.10),
        City("Kopenhaga", "DK", 55.68, 12.57),
        City("Sztokholm", "SE", 59.33, 18.07),
        City("Oslo", "NO", 59.91, 10.75),
        City("Bergen", "NO", 60.39, 5.32),
        City("Tromsø", "NO", 69.65, 18.96),
        City("Helsinki", "FI", 60.17, 24.94),
        City("Reykjavík", "IS", 64.15, -21.94),
        City("Tallinn", "EE", 59.44, 24.75),
        City("Ryga", "LV", 56.95, 24.11),
        City("Wilno", "LT", 54.69, 25.28),
        City("Lwów", "UA", 49.84, 24.03),
        City("Kijów", "UA", 50.45, 30.52),
        City("Valletta", "MT", 35.90, 14.51),
        City("Pafos", "CY", 34.78, 32.42),
        City("Larnaka", "CY", 34.92, 33.62),
        // Świat i popularne kierunki wakacyjne
        City("Stambuł", "TR", 41.01, 28.98),
        City("Antalya", "TR", 36.90, 30.71),
        City("Bodrum", "TR", 37.03, 27.43),
        City("Hurghada", "EG", 27.26, 33.81),
        City("Sharm el-Sheikh", "EG", 27.92, 34.33),
        City("Kair", "EG", 30.04, 31.24),
        City("Marrakesz", "MA", 31.63, -7.98),
        City("Tunis", "TN", 36.81, 10.18),
        City("Dubaj", "AE", 25.20, 55.27),
        City("Abu Zabi", "AE", 24.45, 54.38),
        City("Doha", "QA", 25.29, 51.53),
        City("Bangkok", "TH", 13.76, 100.50),
        City("Phuket", "TH", 7.88, 98.39),
        City("Bali", "ID", -8.41, 115.19),
        City("Singapur", "SG", 1.35, 103.82),
        City("Tokio", "JP", 35.68, 139.65),
        City("Kioto", "JP", 35.01, 135.77),
        City("Seul", "KR", 37.57, 126.98),
        City("Nowy Jork", "US", 40.71, -74.01),
        City("Miami", "US", 25.76, -80.19),
        City("Los Angeles", "US", 34.05, -118.24),
        City("San Francisco", "US", 37.77, -122.42),
        City("Chicago", "US", 41.88, -87.63),
        City("Toronto", "CA", 43.65, -79.38),
        City("Cancún", "MX", 21.16, -86.85),
        City("Punta Cana", "DO", 18.56, -68.37),
        City("Rio de Janeiro", "BR", -22.91, -43.17),
        City("Kapsztad", "ZA", -33.92, 18.42),
        City("Zanzibar", "TZ", -6.16, 39.20),
        City("Sydney", "AU", -33.87, 151.21),
    )
}
