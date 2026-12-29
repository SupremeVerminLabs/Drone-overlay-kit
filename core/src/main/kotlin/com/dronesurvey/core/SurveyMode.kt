package com.dronesurvey.core

import java.util.Locale

/**
 * Survey info saved with each capture (FieldSurveyCamera's Settings › Survey info): the project, job number, who surveyed
 * and for whom. Typed by the pilot; blank parts are left out of the files.
 */
data class SurveyJob(val project: String = "", val jobNumber: String = "", val surveyor: String = "", val organisation: String = "") {
    val isEmpty: Boolean get() = project.isBlank() && jobNumber.isBlank() && surveyor.isBlank() && organisation.isBlank()

    /** Trimmed, one line each, at most [MAX] characters. */
    fun cleaned(): SurveyJob = SurveyJob(clean(project), clean(jobNumber), clean(surveyor), clean(organisation))

    /** "Hillside mine · Job 24-118 · A. Lee", for one line on screen. */
    fun summary(): String = listOfNotNull(project.ifBlank { null }, jobNumber.ifBlank { null }?.let { "Job $it" }, surveyor.ifBlank { null },
        organisation.ifBlank { null }).joinToString(" · ")

    companion object {
        const val MAX = 60
        private fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim().take(MAX)
    }
}

/**
 * Full survey mode's bookkeeping for the survey log: photo numbers (P-001, P-002... per project, as FieldSurveyCamera gives
 * them), sticky field tags added to the next captures, and the search that finds records by number, tag, project or file.
 */
object SurveyMode {
    const val TAG_MAX = 24
    const val TAGS_PER_RECORD = 8

    /** "P-007". Three digits until 999, then as many as it needs. */
    fun label(n: Int): String = "P-" + String.format(Locale.US, "%03d", n)

    /** The menu row's note, so a tag left on or the next number shows without opening the panel: "#roof · P-014 next". */
    fun menuNote(job: SurveyJob, sticky: List<String>, records: List<SurveyRecord>): String? {
        val parts = sticky.map { "#$it" } + listOfNotNull(if (job.isEmpty) null else label(nextNumber(records, job.project)) + " next")
        return parts.joinToString(" · ").ifEmpty { null }
    }

    /** The number for the next photo of [project]: one above the highest already given in it (gaps are left alone). */
    fun nextNumber(records: List<SurveyRecord>, project: String): Int =
        (records.filter { sameProject(it.job?.project ?: "", project) }.mapNotNull { it.photoNumber }.maxOrNull() ?: 0) + 1

    private fun sameProject(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

    /** A tag as stored: lower case, spaces as dashes, letters, digits, - and _ only; null when nothing is left. */
    fun normTag(s: String): String? =
        s.trim().lowercase(Locale.US).replace(Regex("\\s+"), "-").filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(TAG_MAX).ifEmpty { null }

    /**
     * The record with the job, the next photo number (photos only, and only when a job or tags are in use, so plain logging
     * is unchanged) and the sticky tags. [records] is everything logged so far.
     */
    fun stamp(r: SurveyRecord, job: SurveyJob, tags: Collection<String>, records: List<SurveyRecord>): SurveyRecord {
        val j = job.cleaned()
        val t = tags.mapNotNull { normTag(it) }.distinct().take(TAGS_PER_RECORD)
        if (j.isEmpty && t.isEmpty()) return r
        val number = if (r.kind == CaptureKind.PHOTO && !j.isEmpty) nextNumber(records, j.project) else null
        return r.copy(job = j.takeUnless { it.isEmpty }, photoNumber = number, tags = t)
    }

    /**
     * Whether [r] fits the search [query]: every word must match. "tag:roof" needs that tag; "P-12" or "p012" the photo
     * number; any other word is looked for in the tags, the job and the drone's file names. An empty query matches all.
     */
    fun matches(r: SurveyRecord, query: String): Boolean {
        val words = query.trim().lowercase(Locale.US).split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.all { w ->
            when {
                w.startsWith("tag:") -> normTag(w.removePrefix("tag:"))?.let { it in r.tags } ?: true
                Regex("p-?0*(\\d+)").matches(w) -> r.photoNumber == Regex("p-?0*(\\d+)").matchEntire(w)!!.groupValues[1].toIntOrNull()
                else -> {
                    val hay = (r.tags + listOfNotNull(r.job?.project, r.job?.jobNumber, r.job?.surveyor, r.job?.organisation) +
                        r.droneFiles.map { SurveyRecords.baseName(it) }).joinToString(" ").lowercase(Locale.US)
                    w in hay
                }
            }
        }
    }

    /** Tags in use, most used first, for the tag chips. */
    fun tagCounts(records: List<SurveyRecord>): List<Pair<String, Int>> =
        records.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
}
