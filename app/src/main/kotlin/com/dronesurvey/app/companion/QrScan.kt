package com.dronesurvey.app.companion

import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanIntentResult
import com.journeyapps.barcodescanner.ScanOptions

/**
 * Scans the main phone's pairing QR with the scanner built into this app (ZXing, the same one Scan from planner uses), so it
 * works on any phone with a camera: no Google Play services and no module to download first. Its screen asks for the camera
 * itself if the app hasn't been allowed it yet. Typing the address and code is the fallback.
 */
object QrScan {
    val options: ScanOptions get() = ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        .setPrompt("Point at the QR code on the main phone")
        .setBeepEnabled(false)
        .setOrientationLocked(false)

    /** Launch with `launch(QrScan.options)`. A press of Back gives nothing; a refused camera gives [onError]. */
    @Composable
    fun rememberScanner(onCode: (String) -> Unit, onError: (String) -> Unit): ManagedActivityResultLauncher<ScanOptions, ScanIntentResult> {
        val code by rememberUpdatedState(onCode)
        val error by rememberUpdatedState(onError)
        return rememberLauncherForActivityResult(ScanContract()) { r ->
            when {
                r.contents != null -> code(r.contents)
                r.originalIntent?.hasExtra(com.google.zxing.client.android.Intents.Scan.MISSING_CAMERA_PERMISSION) == true ->
                    error("Scanning needs the phone's camera. Allow it in Android's settings for this app, or type the address and code.")
            }
        }
    }
}
