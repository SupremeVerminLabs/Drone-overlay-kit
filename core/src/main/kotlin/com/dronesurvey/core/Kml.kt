package com.dronesurvey.core

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

/** How a KML height is meant. KML's default is clampToGround: the height is ignored and the shape sits on the ground. */
enum class AltitudeMode { CLAMP_TO_GROUND, RELATIVE_TO_GROUND, ABSOLUTE;
    companion object {
        fun of(s: String?): AltitudeMode = when (s?.trim()) {
            "relativeToGround", "relativeToSeaFloor" -> RELATIVE_TO_GROUND
            "absolute" -> ABSOLUTE
            else -> CLAMP_TO_GROUND
        }
    }
}

/** One coordinate from a KML file. [altM] is null when the file gave none. */
data class KmlCoord(val lat: Double, val lon: Double, val altM: Double?) { val latLon get() = LatLon(lat, lon) }

sealed class KmlGeometry {
    data class Point(val coord: KmlCoord) : KmlGeometry()
    data class Line(val coords: List<KmlCoord>) : KmlGeometry()
    data class Polygon(val outer: List<KmlCoord>) : KmlGeometry()
}

/** A placemark: a name, its folder path, its note, and one or more shapes (a MultiGeometry gives several). */
data class KmlPlacemark(
    val name: String,
    val description: String?,
    val folder: String?,
    val altitudeMode: AltitudeMode,
    val geometries: List<KmlGeometry>,
    /** Colour from the placemark's style, as #RRGGBB, when the file has one. */
    val colorHex: String? = null,
    /** ExtendedData name/value pairs (feature fork: site marks keep their type as siteType). */
    val data: Map<String, String> = emptyMap(),
) {
    /** The point an AR pin uses: the placemark's Point, else the middle of its first shape. */
    val anchor: KmlCoord? get() {
        geometries.firstNotNullOfOrNull { (it as? KmlGeometry.Point)?.coord }?.let { return it }
        val cs = geometries.firstNotNullOfOrNull { g -> when (g) { is KmlGeometry.Line -> g.coords; is KmlGeometry.Polygon -> g.outer; else -> null } } ?: return null
        if (cs.isEmpty()) return null
        return KmlCoord(cs.sumOf { it.lat } / cs.size, cs.sumOf { it.lon } / cs.size, null)
    }
}

data class KmlDocument(val name: String?, val placemarks: List<KmlPlacemark>) {
    val pointCount: Int get() = placemarks.count { p -> p.geometries.any { it is KmlGeometry.Point } }
}

class KmlException(message: String) : Exception(message)

/** Reads Google Earth / My Maps / CalTopo KML and KMZ. Points, lines and polygons; everything else is skipped. */
object Kml {
    /** Largest KML text read from a file or from inside a KMZ, so a bad file can't use up the phone's memory. */
    const val MAX_BYTES = 30L * 1024 * 1024
    /** Most entries (files and folders) read from a KMZ. Real KMZs hold a KML and some icons. */
    const val MAX_KMZ_ENTRIES = 10_000

    /** A KMZ is a zip; its main KML is doc.kml, or else the first .kml at the top level, or else any .kml. */
    fun parseAny(bytes: ByteArray): KmlDocument =
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) parse(kmlFromKmz(bytes)) else parse(bytes)

    fun kmlFromKmz(bytes: ByteArray): ByteArray {
        val found = LinkedHashMap<String, ByteArray>()
        // The limit counts every KML inside the zip together, so many large KML files can't add up past it (pack 02, M03).
        var total = 0L
        var entries = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++entries > MAX_KMZ_ENTRIES) throw KmlException("This KMZ has too many files inside to open.")
                if (e.isDirectory || !e.name.lowercase().endsWith(".kml")) continue
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = z.read(buf); if (r < 0) break
                    total += r; if (total > MAX_BYTES) throw KmlException("The KML inside this KMZ is too large to open (over 30 MB).")
                    out.write(buf, 0, r)
                }
                found[e.name] = out.toByteArray()
            }
        }
        if (found.isEmpty()) throw KmlException("This KMZ has no KML file inside.")
        val key = found.keys.firstOrNull { it.equals("doc.kml", true) } ?: found.keys.firstOrNull { !it.contains('/') } ?: found.keys.first()
        return found.getValue(key)
    }

    fun parse(bytes: ByteArray): KmlDocument {
        if (bytes.size > MAX_BYTES) throw KmlException("This KML is too large to open (over 30 MB).")
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // No outside files or DTDs: a KML is data, never a reason to fetch anything.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        val doc = try { f.newDocumentBuilder().parse(ByteArrayInputStream(bytes)) } catch (e: Exception) {
            throw KmlException("This file isn't readable KML (${e.message?.take(80) ?: "parse error"}).")
        }
        val root = doc.documentElement ?: throw KmlException("This file is empty.")
        if (local(root) != "kml" && local(root) != "Document" && local(root) != "Folder") throw KmlException("This file isn't KML.")
        val styles = readStyles(root)
        val out = ArrayList<KmlPlacemark>()
        walk(root, emptyList(), styles, out)
        val docName = children(root, "Document").firstOrNull()?.let { childText(it, "name") } ?: childText(root, "name")
        return KmlDocument(docName, out)
    }

    private fun walk(el: Element, folders: List<String>, styles: Map<String, String>, out: MutableList<KmlPlacemark>) {
        for (c in children(el)) when (local(c)) {
            "Folder", "Document" -> {
                val nm = childText(c, "name")
                walk(c, if (local(c) == "Folder" && nm != null) folders + nm else folders, styles, out)
            }
            "Placemark" -> placemark(c, folders, styles)?.let { out += it }
        }
    }

    private fun placemark(p: Element, folders: List<String>, styles: Map<String, String>): KmlPlacemark? {
        val geoms = ArrayList<KmlGeometry>(); var mode: AltitudeMode? = null
        fun geom(g: Element) {
            when (local(g)) {
                "Point" -> { coords(g).firstOrNull()?.let { geoms += KmlGeometry.Point(it) }; mode = mode ?: altMode(g) }
                "LineString", "LinearRing" -> { coords(g).takeIf { it.size >= 2 }?.let { geoms += KmlGeometry.Line(it) }; mode = mode ?: altMode(g) }
                "Polygon" -> {
                    val outer = children(g, "outerBoundaryIs").firstOrNull()?.let { ob -> children(ob, "LinearRing").firstOrNull() }
                    outer?.let { coords(it) }?.takeIf { it.size >= 3 }?.let { geoms += KmlGeometry.Polygon(it) }
                    mode = mode ?: altMode(g)
                }
                "MultiGeometry" -> children(g).forEach { geom(it) }
                // gx:Track: a GPS track; keep it as a line of its gx:coord points
                "Track" -> {
                    val cs = children(g).filter { local(it) == "coord" }.mapNotNull { parseSpaceCoord(it.textContent) }
                    if (cs.size >= 2) geoms += KmlGeometry.Line(cs)
                }
            }
        }
        children(p).forEach { geom(it) }
        if (geoms.isEmpty()) return null
        val name = childText(p, "name")?.trim()?.takeIf { it.isNotEmpty() } ?: "Unnamed"
        val desc = childText(p, "description")?.let { stripHtml(it) }?.takeIf { it.isNotBlank() }
        val color = childText(p, "styleUrl")?.trim()?.removePrefix("#")?.let { styles[it] } ?: inlineColor(p)
        val data = children(p, "ExtendedData").flatMap { children(it, "Data") }.mapNotNull { d ->
            val k = d.getAttribute("name").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            k to (childText(d, "value")?.trim() ?: "")
        }.toMap()
        return KmlPlacemark(name, desc, folders.joinToString(" / ").ifEmpty { null }, mode ?: AltitudeMode.CLAMP_TO_GROUND, geoms, color, data)
    }

    /** Style id to #RRGGBB, from IconStyle (pins) or LineStyle colours; StyleMaps follow their "normal" pair. */
    private fun readStyles(root: Element): Map<String, String> {
        val m = HashMap<String, String>()
        val all = root.getElementsByTagNameNS("*", "Style")
        for (i in 0 until all.length) {
            val s = all.item(i) as Element; val id = s.getAttribute("id").takeIf { it.isNotEmpty() } ?: continue
            styleColor(s)?.let { m[id] = it }
        }
        val maps = root.getElementsByTagNameNS("*", "StyleMap")
        for (i in 0 until maps.length) {
            val s = maps.item(i) as Element; val id = s.getAttribute("id").takeIf { it.isNotEmpty() } ?: continue
            for (pair in children(s, "Pair")) if (childText(pair, "key")?.trim() == "normal") childText(pair, "styleUrl")?.trim()?.removePrefix("#")?.let { m[it] }?.let { m[id] = it }
        }
        return m
    }

    private fun inlineColor(p: Element): String? = children(p, "Style").firstOrNull()?.let { styleColor(it) }

    private fun styleColor(s: Element): String? {
        for (k in listOf("IconStyle", "LineStyle", "PolyStyle")) {
            val c = children(s, k).firstOrNull()?.let { childText(it, "color") }?.trim() ?: continue
            kmlColor(c)?.let { return it }
        }
        return null
    }

    /** KML colours are aabbggrr. */
    fun kmlColor(abgr: String): String? {
        val h = abgr.trim().removePrefix("#")
        if (h.length != 8 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return "#" + (h.substring(6, 8) + h.substring(4, 6) + h.substring(2, 4)).uppercase()
    }

    private fun altMode(g: Element): AltitudeMode? = (childText(g, "altitudeMode") ?: childText(g, "altitudeMode"))?.let { AltitudeMode.of(it) }

    /** "lon,lat[,alt] lon,lat[,alt] ..." */
    fun parseCoordinates(text: String): List<KmlCoord> = text.trim().split(Regex("\\s+")).mapNotNull { t ->
        val p = t.split(',')
        if (p.size < 2) return@mapNotNull null
        val lon = p[0].toDoubleOrNull() ?: return@mapNotNull null
        val lat = p[1].toDoubleOrNull() ?: return@mapNotNull null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
        KmlCoord(lat, lon, p.getOrNull(2)?.toDoubleOrNull())
    }

    private fun parseSpaceCoord(text: String): KmlCoord? {
        val p = text.trim().split(Regex("\\s+"))
        val lon = p.getOrNull(0)?.toDoubleOrNull() ?: return null; val lat = p.getOrNull(1)?.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return KmlCoord(lat, lon, p.getOrNull(2)?.toDoubleOrNull())
    }

    private fun coords(g: Element): List<KmlCoord> = childText(g, "coordinates")?.let { parseCoordinates(it) } ?: emptyList()

    private fun stripHtml(s: String): String = s.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").trim().take(2000)

    private fun local(n: Node): String = n.localName ?: n.nodeName.substringAfter(':')
    private fun children(e: Element): List<Element> = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
    private fun children(e: Element, name: String): List<Element> = children(e).filter { local(it) == name }
    private fun childText(e: Element, name: String): String? = children(e, name).firstOrNull()?.textContent
}
