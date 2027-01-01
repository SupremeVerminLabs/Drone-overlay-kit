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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
        // only when really opened: Android can rebuild this screen mid-flight (a theme change) and hands it the same "remote
        // plugged in" intent again, which must not ask for the remote a second time
        if (savedInstanceState == null) handleUsb(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                // a phone joined to another phone as its second phone shows that screen instead of the flying screen
                val second by app.companionClient.view.collectAsState()
                // first run (docs/FIRST_RUN.md) on a new install only, and never over a real drone that's already flying
                val firstRun by androidx.compose.runtime.remember { com.dronesurvey.app.ui.firstRunShown(app) }
                    .collectAsState(initial = com.dronesurvey.core.FirstRun.show(app.settings.settings.value.firstRunDone, false))
                when {
                    second.active -> com.dronesurvey.app.ui.WithPalette(app) { com.dronesurvey.app.companion.CompanionScreen(app) }
                    firstRun -> com.dronesurvey.app.ui.WithPalette(app) { com.dronesurvey.app.ui.FirstRunScreen(app) }
                    else -> FlyScreen(app)
                }
            }
        }
    }

    // A Bluetooth game controller's buttons work the camera (core/Gamepad.kt); a keyboard's keys and other devices are left alone.
    private var hatY = 0f

    private fun fromPad(source: Int) = source and android.view.InputDevice.SOURCE_GAMEPAD == android.view.InputDevice.SOURCE_GAMEPAD ||
        source and android.view.InputDevice.SOURCE_JOYSTICK == android.view.InputDevice.SOURCE_JOYSTICK

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val a = if (fromPad(event.source)) com.dronesurvey.core.Gamepad.action(event.keyCode) else null
        if (a == null) return super.dispatchKeyEvent(event)
        // D-pad keys run on release: Android swallows the first D-pad press after a touch to leave touch mode, never the release
        val dpad = event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP || event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN
        val fire = if (dpad) event.action == android.view.KeyEvent.ACTION_UP else event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0
        if (fire) app.gamepad.tryEmit(a)
        return true
    }

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (fromPad(event.source) && event.action == android.view.MotionEvent.ACTION_MOVE) {
            val y = event.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y)
            com.dronesurvey.core.Gamepad.hat(hatY, y)?.let { app.gamepad.tryEmit(it) }
            hatY = y
        }
        return super.dispatchGenericMotionEvent(event)
    }

    // Switching to DJI Fly and back: let go of the remote when this app leaves the screen, take it back when it returns.
    override fun onStart() {
        super.onStart()
        app.sticks.appBack()
        app.source.value.back()
        DjiDrone.setOnScreen(true)
        app.phoneGps.start()
    }

    // a system dialog or the notification shade taking focus also stops an automated move (pack 05)
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        app.sticks.focusChanged(hasFocus)
    }

    override fun onStop() {
        super.onStop()
        // automated sticks never run while the app isn't on screen (stops and locks on the next tick)
        if (!isChangingConfigurations) app.sticks.appLeft()
        // nor does a second phone keep the camera while this app is off screen (docs/COMPANION.md)
        if (!isChangingConfigurations) app.companion.appLeft()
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
