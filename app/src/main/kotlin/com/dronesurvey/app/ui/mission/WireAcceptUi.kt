package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.PowerLineReview

/**
 * The phone's own acceptance of an under-pass of a wire the pilot didn't measure (code check finding 1, issue 169): tick
 * and type the word, as in the planner. The file's bypass flag is never enough on its own, because a file can be passed on
 * or reopened later. MissionFeatures.start() refuses the route until this is done; it is asked again each time a mission opens.
 */
@Composable
fun WireAcceptance(accepted: Boolean, onAccept: () -> Unit) {
    val p = LocalPalette.current
    if (accepted) {
        MNote("Power line under-pass accepted", "For this flight only. It is asked again at the next start and each time the mission is opened.",
            tone = MTone.CAUTION, icon = MIcons.Triangle, modifier = Modifier.testTag("wire-accepted"))
        return
    }
    var ticked by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().testTag("wire-accept")) {
        MNote("Accept the power line under-pass", PowerLineReview.ACCEPT_TEXT, tone = MTone.DANGER, icon = MIcons.Triangle)
        Gap(4.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ticked, { ticked = it }, Modifier.testTag("wire-accept-tick"))
            Text("I've checked the wire height and accept flying under it", color = p.text, fontSize = 13.sp)
        }
        OutlinedTextField(typed, { typed = it.take(20) }, Modifier.fillMaxWidth().testTag("wire-accept-word"), singleLine = true,
            label = { Text("Type ${PowerLineReview.ACCEPT_WORD}") })
        Gap(4.dp)
        MButton("Accept under-pass", Modifier.fillMaxWidth().testTag("wire-accept-button"), kind = MKind.OUTLINE,
            enabled = ticked && typed.trim().equals(PowerLineReview.ACCEPT_WORD, ignoreCase = true), onClick = onAccept)
    }
}
