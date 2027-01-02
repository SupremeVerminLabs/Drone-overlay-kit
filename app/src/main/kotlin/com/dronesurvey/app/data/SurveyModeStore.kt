package com.dronesurvey.app.data

import android.content.Context
import com.dronesurvey.core.CoordFormat
import com.dronesurvey.core.CoordMode
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.SurveyJob
import com.dronesurvey.core.SurveyMode
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.format
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Full survey mode's choices: the survey info, the field tags on offer and those stuck on, and how places are written. */
data class SurveyModeState(
    val job: SurveyJob = SurveyJob(),
    /** Added to every capture until switched off (FieldSurveyCamera's sticky chips). */
    val stickyTags: List<String> = emptyList(),
    /** The chips offered: the starting set plus any the pilot added. */
    val tags: List<String> = SurveyModeStore.STARTING_TAGS,
    val coordMode: CoordMode = CoordMode.DECIMAL,
)

/**
 * Saved Full survey mode choices, in their own small settings file ("survey_mode") so they never touch the flight settings.
 * [stamp] puts them on each new survey record (SurveyLog calls it); nothing here talks to the drone.
 */
class SurveyModeStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _s = MutableStateFlow(load())
    val state: StateFlow<SurveyModeState> = _s

    /** Measure on picture's first line of sight, waiting for the second view (kept until used or the app closes). */
    val firstView = MutableStateFlow<com.dronesurvey.core.ViewRay?>(null)

    /** What the guide card on the flying screen points to (a spot or a photo to repeat); null when off. Not kept across restarts. */
    val guide = MutableStateFlow<com.dronesurvey.core.GuideTarget?>(null)

    private val _night = MutableStateFlow(prefs.getBoolean("night", false))
    /** Night colours: red on black for the whole app (Menu › Settings, and Full survey mode › Tools). Kept across restarts. */
    val night: StateFlow<Boolean> = _night
    fun setNight(on: Boolean) { _night.value = on; prefs.edit().putBoolean("night", on).apply() }

    fun update(f: (SurveyModeState) -> SurveyModeState) {
        val n = f(_s.value).let { it.copy(job = it.job.cleaned(), stickyTags = it.stickyTags.filter { t -> t in it.tags }) }
        _s.value = n
        runCatching { prefs.edit().putString("json", toJson(n).toString()).apply() }
    }

    fun setJob(job: SurveyJob) = update { it.copy(job = job) }

    /** Sticks a tag on or takes it off. */
    fun toggleSticky(tag: String) = update { s -> s.copy(stickyTags = if (tag in s.stickyTags) s.stickyTags - tag else (s.stickyTags + tag).take(SurveyMode.TAGS_PER_RECORD)) }

    /** Adds a tag to the chips (and sticks it on); false when it is empty once tidied or there are already [MAX_TAGS]. */
    fun addTag(raw: String): Boolean {
        val t = SurveyMode.normTag(raw) ?: return false
        if (t !in _s.value.tags && _s.value.tags.size >= MAX_TAGS) return false
        update { s -> s.copy(tags = if (t in s.tags) s.tags else s.tags + t, stickyTags = if (t in s.stickyTags) s.stickyTags else (s.stickyTags + t).take(SurveyMode.TAGS_PER_RECORD)) }
        return true
    }

    fun removeTag(tag: String) = update { s -> s.copy(tags = s.tags - tag, stickyTags = s.stickyTags - tag) }

    fun setCoordMode(m: CoordMode) = update { it.copy(coordMode = m) }

    /** A place as the pilot chose to read it. Files keep decimal degrees. */
    fun coords(p: LatLon): String = CoordFormat.format(_s.value.coordMode, p)

    /** The survey info, next photo number and stuck-on tags for a new record; [records] is everything logged before it. */
    fun stamp(r: SurveyRecord, records: List<SurveyRecord>): SurveyRecord = _s.value.let { SurveyMode.stamp(r, it.job, it.stickyTags, records) }

    private fun load(): SurveyModeState = runCatching {
        val o = JSONObject(prefs.getString("json", null) ?: return SurveyModeState())
        val j = o.optJSONObject("job") ?: JSONObject()
        fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { SurveyMode.normTag(a.optString(it)) }.distinct() }
        val tags = list("tags") ?: STARTING_TAGS
        SurveyModeState(
            job = SurveyJob(j.optString("project"), j.optString("job"), j.optString("surveyor"), j.optString("org")).cleaned(),
            stickyTags = (list("sticky") ?: emptyList()).filter { it in tags },
            tags = tags, coordMode = CoordMode.of(o.optString("coords")),
        )
    }.getOrDefault(SurveyModeState())

    private fun toJson(s: SurveyModeState) = JSONObject()
        .put("job", JSONObject().put("project", s.job.project).put("job", s.job.jobNumber).put("surveyor", s.job.surveyor).put("org", s.job.organisation))
        .put("sticky", JSONArray(s.stickyTags)).put("tags", JSONArray(s.tags)).put("coords", s.coordMode.id)

    companion object {
        const val PREFS = "survey_mode"
        const val MAX_TAGS = 24
        val STARTING_TAGS = listOf("roof", "crack", "damage", "erosion", "access", "hazard", "gcp", "vegetation")
    }
}
