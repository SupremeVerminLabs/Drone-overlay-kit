package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.ZoomFlow

/*
 * Digital zoom (Astra pack 06 frames 01-07, 33 and 37; pack 07 frames 01, 04 and 05): the 1x / 2x / 4x strip and the zoom
 * source tile are in FlightShell.kt (ZoomStrip, ZoomSource); this file keeps the camera tile's text.
 */

/** The camera button's two lines: the zoom factor, and the format (or the recording time while recording). */
@Composable
fun CameraTileText(cam: CameraState, line2: String) {
    val p = LocalPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val z = ZoomFlow.label(cam)
        val zoomed = ZoomFlow.factor(cam)?.let { it > 1.0 } == true
        Text(if (cam.zoom.pending != null) "… " + CamLabels.label(CamKey.ZOOM, cam.zoom.pending!!) else z,
            color = if (cam.zoom.pending != null) p.caution else if (zoomed) p.accent else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        com.dronesurvey.app.ui.CutText(line2, color = p.text, fontSize = if (line2.length > 8) 9.sp else 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
