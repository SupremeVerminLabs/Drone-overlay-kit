package com.dronesurvey.core

enum class ReturnState { CLEAR, CLOSE, BELOW, UNKNOWN }

/**
 * Pack 03 I, "Terrain to home": bare-earth heights along the straight line from home to the drone, against one nominal
 * height. A sketch only: it can't predict the real return path (the drone may climb, turn or avoid things), trees and
 * buildings aren't in lidar bare earth, and nothing here changes a setting or starts a return.
 */
data class ReturnCheck(
    /** The return-home height the drone reported, metres above takeoff; null when it couldn't be read. */
    val returnSettingM: Int?,
    /** The height compared with the ground: the return setting, or the drone's height if it's already higher. */
    val nominalAboveHomeM: Double?,
    /** Ground heights (metres above sea level) from home (0) to the drone (1); null where lidar had no answer. */
    val profile: List<Pair<Double, Double?>>,
    val homeGroundM: Double?,
    /** Smallest gap between the nominal height and the ground; negative means ground above it. */
    val minClearanceM: Double?,
    val worstAt: Double?,
    val state: ReturnState,
    /** True when some of the line had no ground height, so the answer covers only part of it. */
    val partial: Boolean = false,
    val lengthM: Double? = null,
)

object ReturnSketch {
    /** Under this much spare height the sketch says "close". */
    const val CLOSE_M = 15.0

    fun check(returnSettingM: Int?, heightAboveHomeM: Double?, homeGroundM: Double?, profile: List<Pair<Double, Double?>>, lengthM: Double? = null): ReturnCheck {
        val nominal = when {
            returnSettingM == null -> null
            heightAboveHomeM != null -> maxOf(returnSettingM.toDouble(), heightAboveHomeM)
            else -> returnSettingM.toDouble()
        }
        val known = profile.mapNotNull { (f, g) -> g?.let { f to it } }
        val partial = known.size < profile.size
        if (nominal == null || homeGroundM == null || known.size < 3 || known.size * 2 < profile.size) {
            return ReturnCheck(returnSettingM, nominal, profile, homeGroundM, null, null, ReturnState.UNKNOWN, partial, lengthM)
        }
        val lineAlt = homeGroundM + nominal
        val (worstF, worstG) = known.maxByOrNull { it.second }!!
        val gap = lineAlt - worstG
        val state = when { gap < 0 -> ReturnState.BELOW; gap < CLOSE_M -> ReturnState.CLOSE; else -> ReturnState.CLEAR }
        return ReturnCheck(returnSettingM, nominal, profile, homeGroundM, gap, worstF, state, partial, lengthM)
    }
}
