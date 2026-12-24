package com.dronesurvey.core

/**
 * Spots marked during a flight ("My spots"): where the drone was, or where the middle of the camera picture met the ground.
 * Kept as a plain KML file so the app's own KML reader shows them as map pins and AR pins, and so Google Earth, My Maps
 * and CalTopo can open the saved copy.
 */
data class Spot(val name: String, val position: LatLon, val note: String, /** Feature fork: a site mark's type id (SiteType), kept in ExtendedData. */ val type: String? = null)

object Spots {
    const val FILE_NAME = "My spots"

    /** The spots as one KML document, oldest first. Coordinates are clamped to legal ranges and names escaped. */
    fun toKml(spots: List<Spot>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>""").append(esc(FILE_NAME)).append("</name>\n")
        sb.append("""<Style id="spot"><IconStyle><color>ff47daff</color></IconStyle></Style>""").append('\n')
        for (s in spots) {
            val lat = s.position.lat.coerceIn(-90.0, 90.0); val lon = s.position.lon.coerceIn(-180.0, 180.0)
            sb.append("<Placemark><name>").append(esc(s.name)).append("</name>")
            if (s.note.isNotBlank()) sb.append("<description>").append(esc(s.note)).append("</description>")
            if (s.type != null) sb.append("<ExtendedData><Data name=\"siteType\"><value>").append(esc(s.type)).append("</value></Data></ExtendedData>")
            sb.append("<styleUrl>#spot</styleUrl><Point><coordinates>")
            sb.append("%.7f,%.7f,0".format(java.util.Locale.US, lon, lat))
            sb.append("</coordinates></Point></Placemark>\n")
        }
        sb.append("</Document></kml>\n")
        return sb.toString()
    }

    /** Reads spots back from a document written by [toKml] (point placemarks only). */
    fun fromDocument(doc: KmlDocument): List<Spot> = doc.placemarks.mapNotNull { p ->
        val c = p.geometries.firstNotNullOfOrNull { (it as? KmlGeometry.Point)?.coord } ?: return@mapNotNull null
        Spot(p.name, c.latLon, p.description ?: "", p.data["siteType"]?.takeIf { it.isNotBlank() })
    }

    /** "Spot 3" for the next spot when there are already two. */
    fun nextName(existing: List<Spot>, prefix: String = "Spot"): String {
        var n = existing.size + 1
        val names = existing.map { it.name }.toSet()
        while ("$prefix $n" in names) n++
        return "$prefix $n"
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
