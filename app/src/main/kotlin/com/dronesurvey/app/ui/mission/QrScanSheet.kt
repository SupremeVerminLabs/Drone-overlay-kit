package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dronesurvey.app.fork.QrScanFeatures
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Pack08
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.camera.CameraSettings

/**
 * Scan planner QR (docs/MISSION_TRANSFER.md, pack 08 frames 04-07, 11-13, 57): the in-app scanner. The phone's back camera on
 * the left with its corner frame and the torch; on the right what the scan knows: aim at the code, a series' ring of parts
 * collected (any order) with the numbers still missing, damaged or foreign codes (good parts are kept), a different mission
 * (the first one is kept unless the pilot discards it), and a file that failed its check (thrown away, nothing opened). Kept as
 * a centre sheet, so the status strip, battery and flight actions stay in sight; ground only (the fly screen closes it if the
 * drone takes off). The camera runs only while this sheet is on screen and is released when it closes. Display only: what each
 * code means is decided in [QrScanFeatures]. Nothing here talks to the drone.
 */
@Composable
fun QrScanSheet(modifier: Modifier, view: QrScanFeatures.View, onCode: (String) -> Unit, onStartOver: () -> Unit, onKeep: () -> Unit,
                onCameraFailed: () -> Unit, onClose: () -> Unit, onFresh: () -> Unit = {}, onImport: () -> Unit = {}) {
    val p = LocalPalette.current
    var torch by remember { mutableStateOf(false) }
    var missingOpen by remember { mutableStateOf(false) }
    val series = view.total > 1
    // the missing-parts page only while parts are still missing
    val showMissing = missingOpen && view.missing.isNotEmpty()
    val (title, tag) = when {
        view.stopped -> "Transfer stopped" to "NO MISSION OPENED"
        view.other != null -> "Different mission" to "${(view.name ?: "This mission").uppercase()} / ${view.other.have} OF ${view.other.total} KEPT"
        showMissing -> "Missing parts" to "${view.have} COLLECTED / ${view.missing.size} TO GO"
        series -> (view.name ?: "Code series") to "CODE SERIES / NO NETWORK NEEDED"
        view.cameraDown -> "Scan planner QR" to "GROUND ONLY / CAMERA OFF"
        else -> "Scan planner QR" to "GROUND ONLY / CAMERA READY"
    }
    MSheet(title, onClose, modifier.testTag("qr-scan-panel"), icon = MIcons.Qr, tag = tag,
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton("Close", Modifier.weight(1f).testTag("qr-close"), icon = MIcons.Left, onClick = onClose)
                when {
                    view.stopped -> MButton("Scan a fresh code", Modifier.weight(1.6f).testTag("qr-fresh"), kind = MKind.PRIMARY, icon = MIcons.Undo, onClick = onFresh)
                    view.other != null -> MButton("Continue ${view.name ?: "this one"}", Modifier.weight(1.6f).testTag("qr-keep"), kind = MKind.PRIMARY, icon = MIcons.Qr, onClick = onKeep)
                    showMissing -> MButton("Back to scanner", Modifier.weight(1.6f).testTag("qr-missing-back"), kind = MKind.PRIMARY, icon = MIcons.Qr) { missingOpen = false }
                    series && view.missing.isNotEmpty() -> MButton("View missing parts", Modifier.weight(1.6f).testTag("qr-missing-open"), icon = MIcons.Missions) { missingOpen = true }
                    else -> MButton("Import a file instead", Modifier.weight(1.6f).testTag("qr-import"), icon = MIcons.File, onClick = onImport)
                }
            }
        }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(232.dp).height(174.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black).testTag("qr-camera")) {
                QrCamera(torch, onCode, onCameraFailed)
                TargetFrame(Modifier.fillMaxSize(), p.accent)
                // what the picture is, and the torch, over the camera like frame 04
                Row(Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(p.surface.copy(alpha = 0.85f))
                    .border(1.dp, p.border, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MIcons.Phone, null, Modifier.size(14.dp), tint = p.text); Spacer(Modifier.width(6.dp))
                    Text("Phone rear camera", color = p.text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Row(Modifier.align(Alignment.BottomEnd).padding(6.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(7.dp))
                    .background(if (torch) p.selected else p.surface.copy(alpha = 0.9f)).border(1.dp, if (torch) p.accent else p.border, RoundedCornerShape(7.dp))
                    .clickable { torch = !torch }.padding(horizontal = 12.dp).testTag("qr-torch"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MIcons.Torch, null, Modifier.size(18.dp), tint = if (torch) p.accent else p.text); Spacer(Modifier.width(6.dp))
                    Text(if (torch) "Torch on" else "Torch off", color = if (torch) p.accent else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f)) {
                when {
                    view.stopped -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(MIcons.Triangle, null, Modifier.size(28.dp), tint = p.caution); Spacer(Modifier.width(10.dp))
                            Text("File failed its check", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("qr-stopped"))
                        }
                        Spacer(Modifier.height(6.dp))
                        view.error?.let { Text(it, color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("qr-error")) }
                        Text("The received copy was thrown away. Show a fresh code on the PC.", color = p.secondary, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("Your saved missions are unchanged.", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    view.other != null -> {
                        Text("${view.other.part.name ?: "That code"} is a different plan.", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("qr-other"))
                        Text("Keep collecting ${view.name ?: "this one"}, or discard its ${view.other.have} parts and start ${view.other.part.name ?: "the other one"}.",
                            color = p.secondary, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("No parts were mixed.", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        MButton("Discard and switch", Modifier.fillMaxWidth().testTag("qr-start-over"), kind = MKind.WARN, onClick = onStartOver)
                    }
                    showMissing -> {
                        // frame 06: every missing number as its own box
                        val shown = view.missing.take(MAX_BOXES)
                        Column(Modifier.testTag("qr-missing-grid"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (row in shown.chunked(5)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (n in row) Box(Modifier.size(width = 40.dp, height = 36.dp).clip(RoundedCornerShape(6.dp))
                                    .border(1.2.dp, p.caution, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                    Text("$n", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                        if (view.missing.size > MAX_BOXES) Text("and ${view.missing.size - MAX_BOXES} more", color = p.secondary, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("The series repeats.", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Try Slower on the PC, or pause on a missing number.", color = p.secondary, fontSize = 12.sp)
                    }
                    series -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                                ProgressRing(view.fraction, Modifier.fillMaxSize(), p.accent, p.border)
                                Text("${view.have} / ${view.total}", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("${view.have} part${if (view.have == 1) "" else "s"} collected", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.testTag("qr-progress"))
                                if (view.missing.isNotEmpty()) {
                                    Text("${view.missing.size} still missing", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    com.dronesurvey.app.ui.CutText(Pack08.missingPreview(view.missing), color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("qr-missing"))
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        if (view.error == null) {
                            Text("Keep holding still.", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("The codes repeat in any order.", color = p.secondary, fontSize = 12.sp)
                        }
                    }
                    else -> {
                        Text("Point at the QR on your PC.", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("Open Send to phone in the planner. Fit the entire white square inside the four corners, about 2 ft away.",
                            color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.clip(RoundedCornerShape(7.dp)).border(1.dp, p.accent, RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(MIcons.Series, null, Modifier.size(18.dp), tint = p.accent); Spacer(Modifier.width(6.dp))
                            Text("Single codes or a series", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (view.skipped > 0 && view.error == null && !view.stopped) {
                    Spacer(Modifier.height(4.dp))
                    Text("Skipped ${view.skipped} code${if (view.skipped == 1) "" else "s"} that didn't read cleanly. Keep holding still.",
                        color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("qr-skipped"))
                }
                // frames 07, 11, 14, 52: a code or file that can't be used; parts already collected stay
                if (!view.stopped && view.other == null) view.error?.let {
                    Spacer(Modifier.height(6.dp))
                    MNote(it, if (view.have > 0) "Your ${view.have} good part${if (view.have == 1) " is" else "s are"} kept." else null,
                        tone = MTone.CAUTION, modifier = Modifier.testTag("qr-error"))
                }
            }
        }
    }
}

private const val MAX_BOXES = 20

/** The phone's back camera, decoding QR codes continuously. Paused with the app, released when it leaves the screen. */
@Composable
private fun QrCamera(torch: Boolean, onCode: (String) -> Unit, onCameraFailed: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val code by rememberUpdatedState(onCode)
    val failed by rememberUpdatedState(onCameraFailed)
    val barcode = remember {
        BarcodeView(ctx).apply {
            decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            cameraSettings = CameraSettings().apply { isContinuousFocusEnabled = true; isAutoFocusEnabled = true }
        }
    }
    DisposableEffect(barcode, owner) {
        val listener = object : CameraPreview.StateListener {
            override fun previewSized() {}
            override fun previewStarted() {}
            override fun previewStopped() {}
            override fun cameraError(error: Exception?) { failed() }
            override fun cameraClosed() {}
        }
        barcode.addStateListener(listener)
        barcode.decodeContinuous(object : BarcodeCallback {
            override fun barcodeResult(result: BarcodeResult?) { result?.text?.let { code(it) } }
        })
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> barcode.resume()
                Lifecycle.Event.ON_PAUSE -> barcode.pause()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) barcode.resume()
        onDispose {
            owner.lifecycle.removeObserver(obs)
            barcode.stopDecoding()
            barcode.setTorch(false)
            barcode.pause() // releases the camera
        }
    }
    DisposableEffect(torch) { barcode.setTorch(torch); onDispose {} }
    AndroidView({ barcode }, Modifier.fillMaxSize())
}

/** Corner brackets round the middle of the picture, where the code should go. */
@Composable
private fun TargetFrame(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val side = minOf(size.width, size.height) * 0.8f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val arm = side * 0.18f
        val w = 4.dp.toPx()
        val corners = listOf(Offset(left, top) to Offset(1f, 1f), Offset(left + side, top) to Offset(-1f, 1f),
            Offset(left, top + side) to Offset(1f, -1f), Offset(left + side, top + side) to Offset(-1f, -1f))
        for ((c, d) in corners) {
            drawLine(Color.Black.copy(alpha = 0.6f), c, Offset(c.x + d.x * arm, c.y), w + 3.dp.toPx(), StrokeCap.Round)
            drawLine(Color.Black.copy(alpha = 0.6f), c, Offset(c.x, c.y + d.y * arm), w + 3.dp.toPx(), StrokeCap.Round)
            drawLine(color, c, Offset(c.x + d.x * arm, c.y), w, StrokeCap.Round)
            drawLine(color, c, Offset(c.x, c.y + d.y * arm), w, StrokeCap.Round)
        }
        drawRoundRect(Color.White.copy(alpha = 0.25f), Offset(left, top), Size(side, side), CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
    }
}

/** A ring filling clockwise from the top with the share of parts collected. */
@Composable
private fun ProgressRing(fraction: Float, modifier: Modifier, color: Color, track: Color) {
    Canvas(modifier.padding(3.dp)) {
        val w = 6.dp.toPx()
        drawArc(track, 0f, 360f, false, style = Stroke(w))
        drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, style = Stroke(w, cap = StrokeCap.Round))
    }
}
