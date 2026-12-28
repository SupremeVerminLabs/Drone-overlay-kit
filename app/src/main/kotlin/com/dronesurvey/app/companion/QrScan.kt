package com.dronesurvey.app.companion

import android.content.Context
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Scans the main phone's pairing QR with Google's code scanner (Google Play services shows its own camera screen; this app
 * needs no camera permission and never sees the camera picture). Typing the address and code is the fallback.
 */
object QrScan {
    fun scan(context: Context, onCode: (String) -> Unit, onError: (String) -> Unit) {
        runCatching {
            val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
            GmsBarcodeScanning.getClient(context, opts).startScan()
                .addOnSuccessListener { b -> b.rawValue?.let(onCode) ?: onError("That code had no text.") }
                .addOnFailureListener { e -> onError("The QR scanner isn't available on this phone (${e.message ?: "Google Play services"}). Type the address and code instead.") }
        }.onFailure { onError("The QR scanner isn't available on this phone. Type the address and code instead.") }
    }
}
