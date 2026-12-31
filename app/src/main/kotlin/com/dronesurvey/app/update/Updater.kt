package com.dronesurvey.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.core.Release
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * In-app updates from the public releases repo (BuildConfig.UPDATE_REPO, owner/name). The source code stays in a private
 * repo; only the APK and its SHA256SUMS are published there. No token is built into the app.
 *
 * Steps: read the repo's Latest release, refuse anything not newer than this build, download the APK over https into the
 * app's own folder, check its SHA-256 against the release's SHA256SUMS and its package name and version code against this
 * app, then hand it to Android's installer, which asks the person to confirm. Nothing installs by itself.
 */
class Updater(private val context: Context) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val latest: Int) : State
        data class Available(val build: Int, val apkUrl: String, val sha256: String) : State
        data class Downloading(val build: Int, val percent: Int) : State
        data class Ready(val build: Int, val file: File) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    val configured: Boolean get() = BuildConfig.UPDATE_REPO.matches(Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+"))

    private val dir get() = File(context.filesDir, "updates").apply { mkdirs() }

    suspend fun check() = withContext(Dispatchers.IO) {
        if (!configured) { _state.value = State.Failed("Updates aren't set up for this build."); return@withContext }
        _state.value = State.Checking
        _state.value = try {
            val rel = JSONObject(getText("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest", 256 * 1024))
            val build = Release.buildNumber(rel.optString("tag_name"), rel.optString("name"))
                ?: throw UpdateException("The latest release has no build number.")
            if (build <= BuildConfig.VERSION_CODE) State.UpToDate(build)
            else {
                val assets = rel.getJSONArray("assets")
                var apk: String? = null; var sums: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i); val n = a.optString("name"); val u = a.optString("browser_download_url")
                    if (n == Release.APK_NAME) apk = u
                    if (n == Release.SUMS_NAME) sums = u
                }
                if (apk == null || sums == null) throw UpdateException("The latest release is missing its APK or SHA256SUMS.")
                val sha = Release.shaFor(getText(sums, 16 * 1024), Release.APK_NAME) ?: throw UpdateException("SHA256SUMS doesn't list ${Release.APK_NAME}.")
                State.Available(build, apk, sha)
            }
        } catch (e: UpdateException) { State.Failed(e.message ?: "Update check failed.") }
        catch (e: Exception) { State.Failed("Couldn't check for updates: ${e.message ?: e.javaClass.simpleName}") }
    }

    suspend fun download(a: State.Available) = withContext(Dispatchers.IO) {
        val out = File(dir, "DroneSurvey-${a.build}.apk")
        _state.value = try {
            dir.listFiles()?.forEach { if (it != out) it.delete() }   // keep only the one being fetched
            val md = MessageDigest.getInstance("SHA-256")
            val conn = open(a.apkUrl)
            try {
                if (conn.responseCode != 200) throw UpdateException("Download failed (HTTP ${conn.responseCode}).")
                val total = conn.contentLengthLong
                if (total > MAX_APK_BYTES) throw UpdateException("The download is too big.")
                var done = 0L; var lastPct = -1
                conn.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf); if (r < 0) break
                            done += r; if (done > MAX_APK_BYTES) throw UpdateException("The download is too big.")
                            md.update(buf, 0, r); o.write(buf, 0, r)
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            if (pct != lastPct) { lastPct = pct; _state.value = State.Downloading(a.build, pct) }
                        }
                    }
                }
            } finally { conn.disconnect() }
            val got = md.digest().joinToString("") { "%02x".format(it) }
            if (!got.equals(a.sha256, ignoreCase = true)) throw UpdateException("The download didn't match its checksum, so it was thrown away.")
            // the file must be this same app, and newer, before Android is even asked
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageArchiveInfo(out.path, 0) ?: throw UpdateException("The download isn't a readable APK.")
            if (info.packageName != context.packageName) throw UpdateException("The download is a different app (${info.packageName}).")
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            if (code <= BuildConfig.VERSION_CODE) throw UpdateException("The download isn't newer than this build.")
            // Android only installs an update signed with the same key; say so plainly instead of its "conflict" error
            if (signedDifferently(out)) throw UpdateException(KEY_CHANGED)
            State.Ready(a.build, out)
        } catch (e: UpdateException) { out.delete(); State.Failed(e.message ?: "Download failed.") }
        catch (e: Exception) { out.delete(); State.Failed("Download failed: ${e.message ?: e.javaClass.simpleName}") }
    }

    /**
     * True when the downloaded APK is signed with a different key than this installed app, so Android would refuse it.
     * False when it matches, or when either certificate can't be read (then Android decides, as before).
     */
    private fun signedDifferently(apk: File): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val mine = certs(runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull())
        val theirs = certs(runCatching { pm.getPackageArchiveInfo(apk.path, flags) }.getOrNull())
        if (mine.isEmpty() || theirs.isEmpty()) return false
        return mine.intersect(theirs).isEmpty()
    }

    /** SHA-256 of each signing certificate the package is signed with now, as hex. */
    private fun certs(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") info.signatures
        return sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    /** True when Android lets this app hand APKs to the installer; otherwise [openInstallPermission] shows the switch. */
    fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens Android's installer for the checked file. Android asks the person to confirm. */
    fun install(r: State.Ready) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", r.file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun reset() { _state.value = State.Idle }

    private fun open(url: String): HttpURLConnection {
        com.dronesurvey.app.data.LocalData.blocked("Update checks and downloads")?.let { throw UpdateException(it) }
        val u = URL(url)
        if (u.protocol != "https") throw UpdateException("Refused a non-https link.")
        return (u.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
            setRequestProperty("User-Agent", "DroneSurvey-updater")
        }
    }

    private fun getText(url: String, max: Int): String {
        val c = open(url)
        try {
            if (c.responseCode == 404) throw UpdateException("No release found in ${BuildConfig.UPDATE_REPO} yet.")
            if (c.responseCode != 200) throw UpdateException("Update check failed (HTTP ${c.responseCode}).")
            val bytes = c.inputStream.use { it.readNBytesCompat(max + 1) }
            if (bytes.size > max) throw UpdateException("The reply was too big.")
            return String(bytes, Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); var left = n
        while (left > 0) { val r = read(buf, 0, minOf(buf.size, left)); if (r < 0) break; out.write(buf, 0, r); left -= r }
        return out.toByteArray()
    }

    companion object {
        const val MAX_APK_BYTES = 300L * 1024 * 1024
        /** Shown in the About panel when the update's signing key differs from the installed app's (docs/SIGNING.md). */
        const val KEY_CHANGED = "This update is signed with a new key, so Android won't install it over the app on this phone. " +
            "To move to it, save or share anything you want to keep, uninstall DroneSurvey, then install the latest build. " +
            "Uninstalling removes the app's settings, missions, survey records and logs from the phone. Updates after that install as usual."
    }
}

class UpdateException(message: String) : Exception(message)
