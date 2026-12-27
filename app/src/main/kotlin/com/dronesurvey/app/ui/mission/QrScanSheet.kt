package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.dronesurvey.core.MissionQr
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.camera.CameraSettings

/**
 * Scan from planner (docs/MISSION_TRANSFER.md): the in-app scanner, a centre sheet like every other, so the flight actions,
 * warnings and battery stay in sight. The phone's back camera looks for the planner's code in a target frame; a series fills
 * a progress ring part by part, in any order. The camera runs only while this sheet is on screen and the app is in front,
 * and is released when the sheet closes. Display only: what each code means is decided in [QrScanFeatures].
 */
@Composable
fun QrScanSheet(modifier: Modifier, view: QrScanFeatures.View, onCode: (String) -> Unit, onStartOver: () -> Unit, onKeep: () -> Unit,
                onCameraFailed: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    var torch by remember { mutableStateOf(false) }
    MSheet("Scan from planner", onClose, modifier.testTag("qr-scan-panel"), icon = MIcons.Qr, tag = "ON THE GROUND",
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton(if (torch) "Light off" else "Light on", Modifier.weight(1f).testTag("qr-torch"), kind = if (torch) MKind.OUTLINE else MKind.SECONDARY) { torch = !torch }
                MButton("Close", Modifier.weight(1f).testTag("qr-close"), icon = MIcons.Left, onClick = onClose)
            }
        }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(232.dp).height(174.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black).testTag("qr-camera")) {
                QrCamera(torch, onCode, onCameraFailed)
                TargetFrame(Modifier.fillMaxSize(), p.accent)
            }
            Column(Modifier.weight(1f)) {
                Text("Point at the QR code on your PC", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                if (view.total > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProgressRing(view.fraction, Modifier.size(52.dp), p.accent, p.border)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Parts ${view.have} of ${view.total}", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("qr-progress"))
                            view.name?.let { Text(it, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    if (view.missing.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("Still to come: ${MissionQr.missingText(view.missing)}", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("qr-missing"))
                        Text("Keep holding still. The codes repeat until every part is in.", color = p.secondary, fontSize = 12.sp)
                    }
                } else {
                    Text("Hold the phone about 2 ft from the screen. A big mission shows as a series of codes; keep pointing until every part is in.",
                        color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (view.skipped > 0 && view.error == null) {
                    Spacer(Modifier.height(4.dp))
                    Text("Skipped ${view.skipped} code${if (view.skipped == 1) "" else "s"} that didn't read cleanly. Keep holding still.",
                        color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("qr-skipped"))
                }
                view.error?.let { Spacer(Modifier.height(6.dp)); MNote(it, tone = MTone.CAUTION, modifier = Modifier.testTag("qr-error")) }
                view.other?.let { o ->
                    Spacer(Modifier.height(6.dp))
                    MNote("That's a different mission", "You have ${o.have} of ${o.total} parts of ${view.name ?: "this one"}. Start over with ${o.part.name}?",
                        tone = MTone.CAUTION, modifier = Modifier.testTag("qr-other"))
                    Spacer(Modifier.height(6.dp))
                    MPair(a = { m -> MButton("Start over", m.testTag("qr-start-over"), kind = MKind.WARN, onClick = onStartOver) },
                        b = { m -> MButton("Keep this one", m.testTag("qr-keep"), onClick = onKeep) })
                }
            }
        }
    }
}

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
