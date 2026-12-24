package com.dronesurvey.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.app.ui.FlyScreen

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { app.phoneLocation(); app.phoneGps.start() }

    private val app: AppState get() = holder ?: AppState(applicationContext).also { holder = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Use the whole screen in landscape, under a punch-hole camera too, like DJI Fly. The fly screen pads its controls by
        // the display-cutout insets, so nothing important sits under the hole; only the map or video runs behind it. Without
        // this, Android shrinks the window by the cutout's width in landscape (and does so unpredictably on the emulator).
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        askPermissions()
        handleUsb(intent)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { FlyScreen(app) } }
    }

    // Switching to DJI Fly and back: let go of the remote when this app leaves the screen, take it back when it returns.
    override fun onStart() {
        super.onStart()
        app.sticks.appBack()
        app.source.value.back()
        DjiDrone.setOnScreen(true)
        app.phoneGps.start()
    }

    // feature fork: a system dialog or the notification shade taking focus also revokes an automated run (pack 05)
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        app.sticks.focusChanged(hasFocus)
    }

    override fun onStop() {
        super.onStop()
        // feature fork: automated sticks never run while the app isn't on screen (stops and locks on the next tick)
        if (!isChangingConfigurations) app.sticks.appLeft()
        // off screen the app never asks for the remote, so it can't take it from DJI Fly
        DjiDrone.setOnScreen(false)
        // the phone's GPS is only needed while the app is on screen; onStart turns it back on
        if (!isChangingConfigurations) app.phoneGps.stop()
        // the app's own file picker or permission screen also stops this activity; that is not a switch to DJI Fly
        val own = ownScreenOpen; ownScreenOpen = false
        // nor is the screen turning off (power button, timeout) while the drone is on the bench or in the air
        val screenOn = (getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive
        if (!isChangingConfigurations && !own && screenOn && app.settings.settings.value.freeRemoteOnLeave) app.source.value.leave()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsb(intent)
    }

    /** The DJI remote was plugged in: tell the SDK to look for it. */
    private fun handleUsb(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) DjiDrone.reconnect()
    }

    private fun askPermissions() {
        val want = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (want.isNotEmpty()) permissions.launch(want.toTypedArray()) else app.phoneLocation()
    }

    companion object {
        private var holder: AppState? = null
        /** Set just before this app opens a screen of its own (file picker), so onStop keeps the remote. */
        @Volatile var ownScreenOpen = false
    }
}
