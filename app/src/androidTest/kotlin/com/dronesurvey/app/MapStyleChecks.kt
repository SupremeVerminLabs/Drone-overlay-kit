package com.dronesurvey.app

import com.dronesurvey.core.LayerGroup
import com.dronesurvey.core.MapLayers
import kotlin.math.abs

/** M01 checks on the live MapLibre style, shared by the hosted-MapPanel test and the whole-app test. */
internal object MapStyleChecks {
    /** The overlay layers MapPanel.styleJson() adds above the picture layers, by their real ids. */
    val CUSTOM = listOf("kml-fill", "kml-line", "kml-point", "kml-label", "track", "fp-fill", "fp-line", "fp-aim", "fp-centre",
        "home", "home-label", "stale", "drone")
    val CUSTOM_SOURCES = listOf("kml", "track", "footprint", "home", "stale", "drone")

    /** Every problem with the style against the settings [baseId] and [lidar] (id to opacity); empty when it matches. */
    fun problems(where: String, layers: List<Mk.LayerInfo>, sources: List<String>, baseId: String, lidar: Map<String, Float>): List<String> {
        val p = ArrayList<String>()
        val ids = layers.map { it.id }
        ids.groupingBy { it }.eachCount().filter { it.value > 1 }.let { if (it.isNotEmpty()) p += "$where: layer ids repeated $it" }
        sources.groupingBy { it }.eachCount().filter { it.value > 1 }.let { if (it.isNotEmpty()) p += "$where: source ids repeated $it" }
        for (s in CUSTOM_SOURCES) if (s !in sources) p += "$where: source $s missing"
        for (l in MapLayers.all) {
            val n = ids.count { it == l.id }
            if (n != 1) p += "$where: picture layer ${l.id} appears $n times"
        }
        for (c in CUSTOM) {
            val n = ids.count { it == c }
            if (n != 1) p += "$where: custom layer $c appears $n times"
        }
        val topPicture = MapLayers.all.maxOfOrNull { ids.indexOf(it.id) } ?: -1
        val lowCustom = CUSTOM.map { ids.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: -1
        if (lowCustom <= topPicture) p += "$where: custom layer ${ids.getOrNull(lowCustom)} (#$lowCustom) is not above the top picture layer ${ids.getOrNull(topPicture)} (#$topPicture)"
        for (c in CUSTOM) layers.firstOrNull { it.id == c }?.let { if (!it.visible) p += "$where: custom layer $c is hidden" }
        for (l in MapLayers.all) {
            val info = layers.firstOrNull { it.id == l.id } ?: continue
            val want = if (l.group == LayerGroup.BASE) l.id == baseId else lidar.containsKey(l.id)
            if (info.visible != want) p += "$where: ${l.id} visible=${info.visible}, expected $want (base $baseId, lidar ${lidar.keys})"
            if (want) {
                val op = if (l.group == LayerGroup.BASE) 1f else lidar.getValue(l.id)
                val got = info.rasterOpacity
                if (got == null || abs(got - op) > 0.005f) p += "$where: ${l.id} raster-opacity $got, expected $op"
            }
        }
        // quick USGS imagery sits just under the sharp NAIP background, shown only with it
        val under = layers.indexOfFirst { it.id == com.dronesurvey.app.ui.UNDER_IMAGERY }
        if (under < 0 || under != ids.indexOf("base:imagery") - 1) p += "$where: the quick imagery under NAIP is at #$under, expected just under base:imagery"
        else if (layers[under].visible != (baseId == "base:imagery")) p += "$where: quick imagery under NAIP visible=${layers[under].visible} with base $baseId"
        val visibleBases = MapLayers.bases.filter { b -> layers.firstOrNull { it.id == b.id }?.visible == true }.map { it.id }
        if (visibleBases != listOf(baseId)) p += "$where: visible backgrounds $visibleBases, expected exactly [$baseId]"
        return p
    }
}
