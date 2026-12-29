package com.dronesurvey.core

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

class PhoneMapException(message: String) : Exception(message)

/** A phone map's description (docs/PHONE_MAP.md). [corners]: top-left, top-right, bottom-right, bottom-left. */
data class PhoneMapInfo(
    val name: String,
    val source: String,
    val date: String?,
    val width: Int,
    val height: Int,
    val metresPerPixel: Double,
    val corners: List<LatLon>,
) {
    val box: GeoBox get() = GeoBox(corners.minOf { it.lat }, corners.minOf { it.lon }, corners.maxOf { it.lat }, corners.maxOf { it.lon })
    val centre: LatLon get() = box.centre
}

/** Reads a .dsmap from the planner's Models: the overhead picture to show on the phone's map. Looking only. */
object PhoneMapReader {
    const val FORMAT = "dronesurvey-map"
    const val EXTENSION = "dsmap"
    const val MAX_BYTES = 64L * 1024 * 1024
    const val MAX_SIDE = 8192
    /** Widest a map may be: a survey, not a country. */
    const val MAX_SPAN_M = 20_000.0
    private const val MAX_JSON_BYTES = 256L * 1024

    /** The description and the picture's bytes; throws [PhoneMapException] with a plain reason. */
    fun read(file: File): Pair<PhoneMapInfo, ByteArray> {
        if (file.length() > MAX_BYTES) throw PhoneMapException("That file is bigger than a phone map can be (64 MB).")
        val zip = try { ZipFile(file) } catch (e: Exception) { throw PhoneMapException("That isn't a phone map (not a .dsmap zip).") }
        zip.use { z ->
            val j = z.getEntry("map.json") ?: throw PhoneMapException("That isn't a phone map: map.json is missing.")
            val (info, imageName) = z.getInputStream(j).use { parse(String(capped(it, MAX_JSON_BYTES), Charsets.UTF_8)) }
            val e = z.getEntry(imageName)?.takeIf { !it.isDirectory } ?: throw PhoneMapException("The map's picture isn't in the file.")
            val img = z.getInputStream(e).use { capped(it, MAX_BYTES) }
            if (!looksLikePicture(img)) throw PhoneMapException("The map's picture isn't a WebP, PNG or JPEG.")
            return info to img
        }
    }

    /** map.json to its description and the picture's entry name. */
    fun parse(text: String): Pair<PhoneMapInfo, String> {
        val o = (try { MissionJson.parse(text) } catch (e: Exception) { null }) as? Map<*, *> ?: throw PhoneMapException("map.json doesn't read.")
        if (o["format"] != FORMAT) throw PhoneMapException("That isn't a phone map (format is not $FORMAT).")
        val major = (o["version"] as? Number)?.toInt() ?: throw PhoneMapException("map.json has no version.")
        if (major > 1) throw PhoneMapException("This map was made by a newer planner (version $major). Update the app to open it.")
        if (major < 1) throw PhoneMapException("map.json has an unknown version.")
        val corners = (o["corners"] as? List<*>).orEmpty().map { c ->
            val m = c as? Map<*, *>
            val lat = (m?.get("lat") as? Number)?.toDouble(); val lon = (m?.get("lon") as? Number)?.toDouble()
            if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite() || lat !in -85.0..85.0 || lon !in -180.0..180.0) throw PhoneMapException("map.json has a corner that isn't on the map.")
            LatLon(lat, lon)
        }
        if (corners.size != 4) throw PhoneMapException("map.json needs four corners.")
        for (i in 0 until 4) for (k in i + 1 until 4) if (Geo.distanceM(corners[i], corners[k]) > MAX_SPAN_M) throw PhoneMapException("This map covers more than 20 km, which isn't a survey.")
        if (Geo.distanceM(corners[0], corners[1]) < 0.5 || Geo.distanceM(corners[0], corners[3]) < 0.5) throw PhoneMapException("This map has no area.")
        val w = (o["width"] as? Number)?.toInt() ?: 0; val h = (o["height"] as? Number)?.toInt() ?: 0
        if (w !in 1..MAX_SIDE || h !in 1..MAX_SIDE) throw PhoneMapException("The map's picture size is missing or over $MAX_SIDE pixels.")
        val image = (o["image"] as? String)?.takeIf { Regex("[A-Za-z0-9_.-]{1,40}").matches(it) && !it.startsWith(".") } ?: throw PhoneMapException("map.json doesn't name its picture.")
        val name = (o["name"] as? String)?.trim()?.take(80)?.ifBlank { null } ?: "Phone map"
        return PhoneMapInfo(name, (o["source"] as? String)?.take(120) ?: "", (o["date"] as? String)?.take(10),
            w, h, (o["metresPerPixel"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: 0.0, corners) to image
    }

    private fun looksLikePicture(b: ByteArray): Boolean {
        fun at(o: Int, s: String) = b.size >= o + s.length && s.indices.all { b[o + it] == s[it].code.toByte() }
        return (at(0, "RIFF") && at(8, "WEBP")) || at(1, "PNG") || (b.size > 3 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8)
    }

    private fun capped(input: InputStream, cap: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val r = input.read(buf); if (r < 0) break
            total += r; if (total > cap) throw PhoneMapException("That phone map is too big.")
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }
}
