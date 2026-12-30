package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One check from docs/FLIGHT_TESTS.md: [id] as the file numbers it ("B3", "4a", or "•2" for a bullet), its bold title and text. */
data class FlightCheck(val id: String, val title: String, val text: String) {
    /** The key results are kept under: the section and the check, so renumbering another section keeps them. */
    fun key(section: String) = "$section|$id"
}

data class FlightCheckSection(val title: String, val checks: List<FlightCheck>)

enum class CheckResult(val label: String) { PASS("Pass"), FAIL("Fail"), SKIP("Skip") }

data class CheckAnswer(val result: CheckResult, val note: String = "", val epochMs: Long = 0)

/**
 * The real-drone checks in docs/FLIGHT_TESTS.md, walked through in the app (FieldSurveyCamera's guided hardware test
 * mode): each check gets Pass, Fail or Skip and a note, kept on the phone, and the answers are shared as a Markdown report.
 * The file in the app is the one the build was made from, so the list always matches the code.
 */
object FlightTests {
    private val ITEM = Regex("""^(\d+[a-z]?|[A-Z]{1,2}\d+[a-z]?)\.\s+(.+)""")
    private val BULLET = Regex("""^[-*]\s+(.+)""")
    private val BOLD = Regex("""^\*\*(.+?)\*\*:?\s*(.*)""")

    /** The sections that have checks, in file order. "### " headings become sections of their own under their "## ". */
    fun parse(md: String): List<FlightCheckSection> {
        val out = ArrayList<FlightCheckSection>()
        var section: String? = null
        var parent: String? = null
        val checks = ArrayList<FlightCheck>()
        var cur: Pair<String, StringBuilder>? = null
        var bullets = 0
        fun endCheck() {
            val c = cur ?: return
            val body = c.second.toString().replace(Regex("\\s+"), " ").trim()
            val m = BOLD.find(body)
            val title = m?.groupValues?.get(1)?.trimEnd(':', '.') ?: body.take(60).let { if (body.length > 60) it.substringBeforeLast(' ') + "…" else it }
            checks += FlightCheck(c.first, title, m?.groupValues?.get(2)?.ifBlank { null } ?: body)
            cur = null
        }
        fun endSection() {
            endCheck()
            if (section != null && checks.isNotEmpty()) out += FlightCheckSection(section!!, checks.toList())
            checks.clear(); bullets = 0
        }
        for (raw in md.lines()) {
            val line = raw.trimEnd()
            when {
                line.startsWith("## ") -> { endSection(); parent = line.removePrefix("## ").trim(); section = parent }
                line.startsWith("### ") -> { endSection(); section = (parent?.let { "$it › " } ?: "") + line.removePrefix("### ").trim() }
                section == null -> {}
                ITEM.matches(line) -> { endCheck(); val m = ITEM.find(line)!!; cur = m.groupValues[1] to StringBuilder(m.groupValues[2]) }
                BULLET.matches(line) -> { endCheck(); bullets++; cur = "•$bullets" to StringBuilder(BULLET.find(line)!!.groupValues[1]) }
                line.isBlank() -> endCheck()
                raw.startsWith(" ") || raw.startsWith("\t") -> cur?.second?.append(' ')?.append(line.trim())
                else -> endCheck()
            }
        }
        endSection()
        return out
    }

    /** Answers as a Markdown report: counts, then every answered check with its note, failures first. */
    fun report(sections: List<FlightCheckSection>, answers: Map<String, CheckAnswer>, appVersion: String?, drone: String?, nowMs: Long): String {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneOffset.UTC)
        val all = sections.flatMap { s -> s.checks.map { s to it } }
        val got = all.mapNotNull { (s, c) -> answers[c.key(s.title)]?.let { Triple(s, c, it) } }
        val n = CheckResult.entries.associateWith { r -> got.count { it.third.result == r } }
        return buildString {
            append("# DroneSurvey flight tests\n\n")
            append("App ${appVersion ?: "?"}, ${drone ?: "no drone named"}, written ${f.format(Instant.ofEpochMilli(nowMs))} UTC.\n\n")
            append("${got.size} of ${all.size} checks answered: ${n[CheckResult.PASS]} pass, ${n[CheckResult.FAIL]} fail, ${n[CheckResult.SKIP]} skipped.\n")
            for (r in listOf(CheckResult.FAIL, CheckResult.PASS, CheckResult.SKIP)) {
                val these = got.filter { it.third.result == r }
                if (these.isEmpty()) continue
                append("\n## ${r.label}\n\n")
                for ((s, c, a) in these) {
                    append("- **${c.id} ${c.title}** (${s.title}, ${f.format(Instant.ofEpochMilli(a.epochMs))} UTC)")
                    if (a.note.isNotBlank()) append(": ").append(a.note.replace('\n', ' '))
                    append('\n')
                }
            }
        }
    }

    fun answersToJson(a: Map<String, CheckAnswer>): String = a.entries.sortedBy { it.key }.joinToString(",", "{", "}") { (k, v) ->
        SurveyRecords.jsonString(k) + ":{\"r\":" + SurveyRecords.jsonString(v.result.name) + ",\"note\":" + SurveyRecords.jsonString(v.note) + ",\"at\":${v.epochMs}}"
    }

    fun answersFromJson(s: String): Map<String, CheckAnswer> = runCatching {
        @Suppress("UNCHECKED_CAST") val m = MiniJson.parse(s) as Map<String, Any?>
        m.mapNotNull { (k, v) ->
            val o = v as? Map<*, *> ?: return@mapNotNull null
            val r = CheckResult.entries.firstOrNull { it.name == o["r"] } ?: return@mapNotNull null
            k to CheckAnswer(r, o["note"] as? String ?: "", (o["at"] as? Number)?.toLong() ?: 0)
        }.toMap()
    }.getOrDefault(emptyMap())
}
