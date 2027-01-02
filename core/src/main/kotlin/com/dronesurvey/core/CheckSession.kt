package com.dronesurvey.core

import java.util.Locale

/*
 * A saved flight check (docs/FLIGHT_CHECK.md), kept on the phone, and the copy of it the pilot may share. What is saved holds no
 * place, no operator ID, no serial number, no Wi-Fi name, no file name and no picture. Nothing reads a saved check to decide
 * anything about flying, and it is separate from the pilot's own Pass, Fail and Skip answers ([FlightTests]).
 */

enum class CheckKind(val label: String) { GROUND("Ground check"), REPLAY("Replay"), FLOWN("Flown by hand") }

/** Where the readings came from. Made-up, demo and simulator data never pass for a real drone's. */
enum class DataFrom(val label: String, val real: Boolean) {
    REAL("As reported by the drone", true), SIMULATOR("DJI simulator, not a flight", false),
    DEMO("As reported by the demo drone", false), MADE_UP("Made-up data", false);

    companion object {
        fun of(t: Telemetry) = when { t.model == DroneModel.DEMO -> DEMO; t.simulatorActive -> SIMULATOR; else -> REAL }
    }
}

data class CheckSession(
    /** When it began (the phone's date and time). Also its file's name. */
    val id: Long,
    val kind: CheckKind, val from: DataFrom,
    val drone: String?, val app: String,
    val durationMs: Long,
    /** Null when it ran to its end. */
    val cause: StopCause? = null,
    val ground: Map<GroundItem, GroundFinding> = emptyMap(),
    /** Null when photos weren't part of it. */
    val photo: PhotoSeen? = null,
    val samples: List<TraceSample> = emptyList(),
    /** The pilot's own words. Left out of a shared copy unless the pilot adds them. */
    val note: String = "",
) {
    val complete: Boolean get() = cause == null
    val measures: TraceMeasures by lazy { TraceMeasures.of(samples, durationMs, complete) }

    /** "Ran its 30 s", "Ended after 12 s: the link was lost". */
    val ending: String get() = cause?.let { "Ended after ${durationMs / 1000} s: ${it.label}" } ?: if (kind == CheckKind.GROUND) "Watched for ${durationMs / 1000} s" else "Ran its ${durationMs / 1000} s"
}

/** One line of a result. [known] false: the value says it is unknown. */
data class MeasureLine(val label: String, val value: String, val known: Boolean = true, val why: String? = null)

/** One field of a shared copy: its name in the file, what it is, and its value as shown to the pilot and as written. */
data class ExportField(val key: String, val label: String, val shown: String, val json: String)

object CheckSessions {
    const val NOTE_MAX = 300
    /** A shared copy is never this big. */
    const val MAX_EXPORT_BYTES = 30_000_000

    private fun metres(v: Double) = String.format(Locale.US, "%.1f ft (%.2f m)", v * 3.28084, v)

    /** What a recording measured, in plain words. */
    fun lines(s: CheckSession): List<MeasureLine> {
        val m = s.measures
        fun len(label: String, v: Double?, why: String?) = MeasureLine(label, v?.let(::metres) ?: "Unknown", v != null, why)
        fun count(label: String, n: Int?) = MeasureLine(label, n?.toString() ?: "Unknown", n != null, if (n == null) "The drone's reports carry no time of their own." else null)
        return listOfNotNull(
            len("End offset", m.endOffsetM, m.endWhy), len("Peak height change", m.peakHeightM, m.heightWhy),
            MeasureLine("Largest gap", m.largestGapMs?.let { "$it ms" } ?: "Unknown", m.largestGapMs != null),
            count("Repeated readings", m.repeats), count("Out of order", m.outOfOrder),
            MeasureLine("Source restarts", if (m.readings == 0) "Unknown" else "${m.restarts}", m.readings > 0),
            s.photo?.let { MeasureLine("Photo", it.label, it == PhotoSeen.FILE) },
        )
    }

    // ---------------------------------------------------------------- the shared copy

    /** What a shared copy never holds, as the privacy page says it. */
    val LEFT_OUT = listOf("Where you flew: a check never saves it", "The date and time", "Operator ID, serial numbers and Wi-Fi names: never saved",
        "Photos, video and their file names")

    /** Exactly the fields of the shared copy, in order. [exportJson] writes these and nothing else. */
    fun exportFields(s: CheckSession, withNote: Boolean): List<ExportField> {
        val q = SurveyRecords::jsonString
        val m = s.measures
        return listOfNotNull(
            ExportField("check", "Kind of check", s.kind.label, q(s.kind.label)),
            ExportField("data_from", "Data from", s.from.label, q(s.from.label)),
            ExportField("drone_model", "Drone model", s.drone ?: "Unknown", s.drone?.let(q) ?: "null"),
            ExportField("app_version", "App version", s.app, q(s.app)),
            ExportField("length_ms", "Length", "${s.durationMs / 1000} s", "${s.durationMs}"),
            ExportField("ended", "How it ended", s.cause?.label ?: "ran to its end", q(s.cause?.label ?: "ran to its end")),
            if (s.kind != CheckKind.GROUND) null else ExportField("checks", "The six checks", GroundWatch.summary(s.ground),
                GroundItem.entries.joinToString(",", "{", "}") { q(it.label) + ":" + q((s.ground[it]?.state ?: GroundState.UNKNOWN).word) }),
            if (s.kind == CheckKind.GROUND) null else ExportField("measures", "Measured", lines(s).joinToString(", ") { it.label.lowercase(Locale.US) },
                "{\"end_offset_m\":${num(m.endOffsetM)},\"peak_height_change_m\":${num(m.peakHeightM)},\"largest_gap_ms\":${m.largestGapMs}," +
                    "\"repeats\":${m.repeats},\"out_of_order\":${m.outOfOrder},\"source_restarts\":${if (m.readings == 0) null else m.restarts}," +
                    "\"photo\":${s.photo?.let { q(it.label) }}}"),
            if (s.kind == CheckKind.GROUND) null else ExportField("readings", "Readings", "${s.samples.size}, in metres from the first one", samplesJson(s.samples)),
            if (!withNote || s.note.isBlank()) null else ExportField("note", "Your note", s.note, q(s.note)),
        )
    }

    fun exportJson(s: CheckSession, withNote: Boolean): String = exportFields(s, withNote).joinToString(",\n", "{\n", "\n}\n") { "${SurveyRecords.jsonString(it.key)}: ${it.json}" }

    /** "4 KB", rounded up. */
    fun size(bytes: Int): String = if (bytes < 1000) "$bytes bytes" else "${(bytes + 999) / 1000} KB"

    // ---------------------------------------------------------------- the file on the phone

    fun toJson(s: CheckSession): String {
        val q = SurveyRecords::jsonString
        return "{\"v\":1,\"id\":${s.id},\"kind\":${q(s.kind.name)},\"from\":${q(s.from.name)},\"drone\":${s.drone?.let(q)},\"app\":${q(s.app)}," +
            "\"ms\":${s.durationMs},\"cause\":${s.cause?.let { q(it.name) }}," +
            "\"ground\":" + s.ground.entries.joinToString(",", "{", "}") { (k, f) -> q(k.name) + ":[" + q(f.state.name) + "," + q(f.detail) + "]" } +
            ",\"photo\":${s.photo?.let { q(it.name) }},\"note\":${q(s.note)},\"samples\":${samplesJson(s.samples)}}"
    }

    /** Null for a damaged file, never a guess. */
    fun fromJson(text: String): CheckSession? = runCatching {
        val o = MiniJson.parse(text) as Map<*, *>
        CheckSession(
            id = (o["id"] as Number).toLong(), kind = CheckKind.valueOf(o["kind"] as String), from = DataFrom.valueOf(o["from"] as String),
            drone = o["drone"] as String?, app = o["app"] as String, durationMs = (o["ms"] as Number).toLong(),
            cause = (o["cause"] as String?)?.let(StopCause::valueOf),
            ground = (o["ground"] as Map<*, *>).entries.associate { (k, v) ->
                val f = v as List<*>
                GroundItem.valueOf(k as String) to GroundFinding(GroundState.valueOf(f[0] as String), f[1] as String)
            },
            photo = (o["photo"] as String?)?.let(PhotoSeen::valueOf), note = o["note"] as String,
            samples = (o["samples"] as List<*>).map { r ->
                val v = (r as List<*>).map { it as Number? }
                TraceSample(v[0]!!.toLong(), v[1]?.toDouble(), v[2]?.toDouble(), v[3]?.toDouble(), v[4]?.toLong(), v[5]!!.toInt())
            },
        )
    }.getOrNull()

    /** Each reading as [arrived ms, east m, north m, up m, its own time ms, source number]. */
    private fun samplesJson(l: List<TraceSample>) =
        l.joinToString(",", "[", "]") { "[${it.atMs},${num(it.eastM)},${num(it.northM)},${num(it.upM)},${it.sampleMs},${it.source}]" }

    private fun num(v: Double?): String = v?.takeIf { it.isFinite() }?.let { SurveyRecords.fmt(it, 3) } ?: "null"
}
