package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.FlightTrackCsv
import com.dronesurvey.core.LinkPoint
import com.dronesurvey.core.PastLink
import com.dronesurvey.core.RadioLive
import com.dronesurvey.core.WeakLink
import com.dronesurvey.core.SurveyGround
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TrackEvent
import com.dronesurvey.core.TrackRecorder
import java.io.File
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The flight log's detailed track for Airdata: one file per flight in files/tracks/ (Litchi V2 CSV, see core
 * FlightTrackCsv), lines appended five times a second while the motors run. Never uploaded; the flight log's detail page
 * saves a flight's file where the pilot picks. Read only: nothing here talks to the drone.
 */
class FlightTracks(context: Context) {
    private val dir = File(context.filesDir, "tracks").apply { mkdirs() }
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    // one writer at a time, in order
    private val io = CoroutineScope(SupervisorJob() + writer)
    private val recorder = TrackRecorder({ UUID.randomUUID().toString().take(8) })
    private var openFile: File? = null
    private var openStartMs = 0L
    private val _recentLink = MutableStateFlow<List<LinkPoint>>(emptyList())
    /** This flight's link, one recorded point a second, as far back as its trend needs. */
    val recentLink: StateFlow<List<LinkPoint>> = _recentLink

    /** Main thread, five times a second. */
    fun tick(t: Telemetry, ageMs: Long?, ground: SurveyGround, pilot: com.dronesurvey.core.LatLon? = null) =
        handle(recorder.observe(System.currentTimeMillis(), t, ageMs, ground, pilot))

    /** The shown drone changed (demo on or off): the open track belongs to the old one. */
    fun sourceChanged() = handle(listOfNotNull(recorder.end()))

    private fun handle(events: List<TrackEvent>) {
        if (events.isEmpty()) return
        for (e in events) if (e is TrackEvent.Point) {
            val pct = RadioLive.pct(e.point.uplinkPct, e.point.downlinkPct)
            val at = e.point.epochMs
            if (pct != null && at - (_recentLink.value.lastOrNull()?.atMs ?: 0L) >= 1_000) _recentLink.value = _recentLink.value.filter { at - it.atMs <= RadioLive.KEEP_MS } + LinkPoint(at, pct)
        } else _recentLink.value = emptyList()
        io.launch {
            for (e in events) try {
                when (e) {
                    is TrackEvent.Started -> {
                        openStartMs = e.startEpochMs
                        openFile = File(dir, "${e.startEpochMs}-${e.id}.csv").also { it.writeText(FlightTrackCsv.headerLine()) }
                    }
                    is TrackEvent.Point -> openFile?.appendText(FlightTrackCsv.line(e.point, openStartMs, ZoneId.systemDefault()))
                    is TrackEvent.Ended -> openFile = null
                }
            } catch (ex: Exception) {
                // a full phone loses track points, never anything else; the next flight tries again
                Log.w("DroneSurvey/Track", "track write", ex)
            }
        }
    }

    /**
     * The Airdata file name and text for the flight log's flight from [startMs] to [endMs]: the track that started closest
     * before take-off (the motors start a little earlier) and no later than the landing. Null when no track was recorded.
     */
    suspend fun forFlight(startMs: Long, endMs: Long): Pair<String, String>? = withContext(writer) {
        val f = dir.listFiles { f -> f.name.endsWith(".csv") }.orEmpty()
            .mapNotNull { f -> f.name.substringBefore('-').toLongOrNull()?.let { it to f } }
            .filter { (t, _) -> t in (startMs - MATCH_BEFORE_MS)..endMs }.maxByOrNull { it.first } ?: return@withContext null
        FlightTrackCsv.exportName(f.first, ZoneId.systemDefault()) to f.second.readText()
    }

    /** The link records of saved flights flown from near [near], newest flights first, without the one being recorded. */
    suspend fun linksNear(near: com.dronesurvey.core.LatLon): List<PastLink> {
        val open = withContext(writer) { openFile }
        return withContext(Dispatchers.IO) {
            dir.listFiles { f -> f.name.endsWith(".csv") }.orEmpty().filter { it != open }
                .mapNotNull { f -> f.name.substringBefore('-').toLongOrNull()?.let { it to f } }
                .filter { System.currentTimeMillis() - it.first <= WeakLink.MAX_AGE_MS }.sortedByDescending { it.first }.take(MAX_LINK_TRACKS)
                .flatMap { (at, f) -> runCatching { f.useLines { FlightTrackCsv.links(it, at, near) } }.getOrDefault(emptyList()) }
        }
    }

    companion object {
        private const val MAX_LINK_TRACKS = 60
        /** The motors can run this long on the ground before the flight log sees a take-off. */
        const val MATCH_BEFORE_MS = 10 * 60_000L
    }
}
