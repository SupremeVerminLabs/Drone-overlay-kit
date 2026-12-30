package com.dronesurvey.app

import android.content.Context
import com.dronesurvey.core.CrashScrub
import io.sentry.Sentry
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.Device
import java.io.File

/**
 * Crash reports (docs/PREFLIGHT.md). Off until the pilot says yes, and never on in a build with no Sentry address. A report
 * holds the crash, the app version, and the phone's model and Android version; no location, names, account or file paths.
 */
object CrashReports {
    val available: Boolean get() = BuildConfig.SENTRY_DSN.isNotEmpty()

    /** Takes effect straight away. Turning it off also deletes reports that haven't been sent. */
    fun set(context: Context, on: Boolean) {
        if (!on) {
            Sentry.close()
            File(context.cacheDir, "sentry").deleteRecursively()
            return
        }
        // Local data mode: nothing is sent; reports not sent yet stay on the phone for when it's off again
        if (com.dronesurvey.app.data.LocalData.on.value) { Sentry.close(); return }
        if (!available || Sentry.isEnabled()) return
        SentryAndroid.init(context) { o ->
            o.dsn = BuildConfig.SENTRY_DSN
            o.isSendDefaultPii = false
            o.isAttachScreenshot = false
            o.isAttachViewHierarchy = false
            o.isAttachServerName = false
            o.isEnableAutoSessionTracking = false
            o.isSendClientReports = false
            o.enableAllAutoBreadcrumbs(false)
            o.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { b, _ ->
                b.message = b.message?.let(CrashScrub::text)
                b.data.keys.toList().forEach { b.removeData(it) }
                b
            }
            o.beforeSend = SentryOptions.BeforeSendCallback { e, _ ->
                e.user = null
                e.serverName = null
                // only the make and model are kept: Sentry's own list has the phone's name, an id, its time zone and language
                val d = e.contexts.device
                e.contexts.setDevice(Device().apply { manufacturer = d?.manufacturer; model = d?.model })
                e.contexts.remove("culture")
                e.message?.let { m -> m.message = m.message?.let(CrashScrub::text); m.formatted = m.formatted?.let(CrashScrub::text); m.params = null }
                e.exceptions?.forEach { x -> x.value = x.value?.let(CrashScrub::text) }
                e
            }
        }
    }
}
