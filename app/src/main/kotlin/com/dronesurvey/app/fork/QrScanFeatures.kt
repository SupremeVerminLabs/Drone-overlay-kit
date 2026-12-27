package com.dronesurvey.app.fork

import com.dronesurvey.core.MissionQr
import com.dronesurvey.core.MissionQrCollector
import com.dronesurvey.core.MissionTransfer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Scan from planner (docs/MISSION_TRANSFER.md): what the in-app scanner screen does with each code the camera reads.
 * A DSQ1 code (the mission in one code, or one part of a series) goes to the collector; when every part is in and the file
 * passed its size and SHA-256 check it opens in the usual review. A Wi-Fi link code goes to the existing download
 * ([MissionFeatures.openScanned]). Nothing here talks to the drone. Feed it from the main thread.
 */
class QrScanFeatures(private val missions: MissionFeatures) {
    /** A code for another mission came in while more than one part of this one was collected. */
    data class OtherMission(val part: MissionQr.Part, val have: Int, val total: Int)

    data class View(
        /** Parts collected and the series length (0 until the first code of ours is read). */
        val have: Int = 0, val total: Int = 0,
        /** Part numbers still to come. */
        val missing: List<Int> = emptyList(),
        /** The mission's name from the codes. */
        val name: String? = null,
        /** The last problem worth telling the pilot (not ours, newer, too big, failed its check). Cleared by the next good part. */
        val error: String? = null,
        val other: OtherMission? = null,
        /** Codes that looked like ours but didn't read cleanly: skipped, never guessed. */
        val skipped: Int = 0,
        /** The camera couldn't start; nothing will be read until the sheet is opened again. */
        val cameraDown: Boolean = false,
        /** True once the scan handed a mission (or a Wi-Fi link) to the review: the screen closes. */
        val finished: Boolean = false,
        /** The whole file failed its size or SHA-256 check: the copy was thrown away and nothing opened (pack 08 frame 13). */
        val stopped: Boolean = false,
    ) {
        val fraction: Float get() = if (total <= 0) 0f else have.toFloat() / total
    }

    private val collector = MissionQrCollector()
    /** Distinct skipped texts (the camera reads the same code many times a second; each counts once). */
    private val skippedTexts = HashSet<String>()
    private val _view = MutableStateFlow(View())
    val view: StateFlow<View> = _view

    /** A fresh scan (the screen opened). */
    fun begin() { collector.reset(); skippedTexts.clear(); _view.value = View() }

    /** One text from the camera. Repeats arrive many times a second; they change nothing. */
    fun onScanned(raw: String) {
        if (_view.value.finished) return
        val text = raw.trim()
        if (!MissionQr.looksLikeOurs(text) && (text.startsWith("http://", true) || text.startsWith("https://", true))) {
            when (val c = MissionTransfer.check(text)) {
                is MissionTransfer.Check.Bad -> _view.value = _view.value.copy(error = c.message)
                is MissionTransfer.Check.Ok -> { missions.openScanned(text); _view.value = _view.value.copy(finished = true) }
            }
            return
        }
        handle(collector.offer(text), text)
    }

    /** The pilot chose to start over with the other mission's codes. */
    fun startOver() {
        val o = _view.value.other ?: return
        _view.value = _view.value.copy(other = null)
        handle(collector.startOver(o.part))
    }

    /** The phone's camera couldn't start: the sheet stays up with the reason, so the pilot sees it. */
    fun cameraFailed() { _view.value = _view.value.copy(error = CAMERA_FAILED, cameraDown = true) }

    /** The pilot chose to keep collecting the mission already started. */
    fun keepCurrent() { _view.value = _view.value.copy(other = null) }

    private fun handle(e: MissionQrCollector.Event, text: String? = null) {
        val v = _view.value
        _view.value = when (e) {
            MissionQrCollector.Event.Repeat -> return
            MissionQrCollector.Event.Skipped ->
                if (text == null || skippedTexts.size >= 999 || !skippedTexts.add(text)) return else v.copy(skipped = skippedTexts.size)
            is MissionQrCollector.Event.Refused -> v.copy(error = e.message)
            is MissionQrCollector.Event.OtherMission -> v.copy(other = OtherMission(e.part, e.have, e.total))
            is MissionQrCollector.Event.Progress -> v.copy(have = e.have, total = e.total, missing = e.missing, name = collector.name, error = if (v.cameraDown) v.error else null, stopped = false)
            is MissionQrCollector.Event.Failed -> { skippedTexts.clear(); View(error = e.message, stopped = true) }
            is MissionQrCollector.Event.Done -> {
                // the same reader and review as a file from storage; the review says it came from the planner and was checked
                missions.openReceived(e.text, e.fileName)
                v.copy(have = collector.total, total = collector.total, missing = emptyList(), name = collector.name, error = null, other = null, finished = true)
            }
        }
    }

    companion object {
        /** Shown instead of opening the scanner while the drone is flying (the scanner is a ground-only screen). */
        const val GROUND_ONLY = "Scan from planner is for use on the ground. Land first, then scan the code on your PC."
        const val NEEDS_CAMERA = "Scan from planner needs the phone's camera. You can still open a saved mission file."
        const val CAMERA_FAILED = "The phone's camera couldn't start. Close other camera apps and try again, or open a saved mission file."
    }
}
