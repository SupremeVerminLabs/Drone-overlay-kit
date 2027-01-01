package com.dronesurvey.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import com.dronesurvey.core.QueuedWarning
import com.dronesurvey.core.Warning
import com.dronesurvey.core.WarningQueue

/*
 * The flagship warning queue's look (Astra pack 13, r1 section 4 and frames 01, 05), shown while the Flight instruments are on.
 * The band, the list, Accept and every warning's action stay exactly as they are; this adds where each warning comes from and
 * how long it has been showing, and reads a warning out once when it appears or gets worse. The ordering and the "once" are
 * decided in core/WarningQueue.kt; nothing here adds, hides or softens a warning, and nothing touches the drone.
 */

/** "Drone · For 3 min": after the level on a warning's row in the list ("CAUTION · Drone · For 3 min"). */
fun warningMetaLine(q: QueuedWarning, nowMs: Long): String = q.source.label + " · " + WarningQueue.age(q.sinceMs, nowMs)

/**
 * Reads [w] out through TalkBack once (the queue gives it only on the frame it appears or rises). No sound or flashing of its
 * own: the band's colour, icon and words are already on screen.
 */
@Composable
fun WarningAnnouncer(w: Warning?) {
    val view = LocalView.current
    if (w != null) SideEffect { view.announceForAccessibility(WarningQueue.announcement(w)) }
}
