package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Overlap

/**
 * Photo overlap (pack 03 L01/L02): how much of the last photo's patch the camera still covers, with a mark at 70%.
 * Above it: "Wait for 70%". At or under it: "Take next photo". It only tells the pilot; it never takes a photo. Auto
 * shutter stays off in this build: it needs checking on both drones first.
 */
@Composable
fun OverlapBar(fraction: Double, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    val density = LocalDensity.current.density
    val pct = Math.round(fraction * 100)
    val take = fraction <= Overlap.PROMPT
    val color = if (take) pal.caution else pal.accent
    val words = "≈$pct% · " + if (take) "Take next photo" else "Wait for ${Math.round(Overlap.PROMPT * 100)}%"
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(pal.surface.copy(alpha = 0.94f)).border(1.5.dp, if (take) pal.caution else pal.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 16.dp, vertical = 8.dp).testTag("overlap-bar").semantics { contentDescription = "Photo overlap $words" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(words, color = color, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text("Auto shutter · not in this build", color = pal.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(pal.raised, size = size, cornerRadius = r)
            drawRoundRect(color, size = Size((size.width * fraction.toFloat()).coerceAtLeast(size.height), size.height), cornerRadius = r)
            val x = size.width * Overlap.PROMPT.toFloat()
            drawLine(pal.caution, Offset(x, -3f * density), Offset(x, size.height + 3f * density), 3f * density)
        }
    }
}
