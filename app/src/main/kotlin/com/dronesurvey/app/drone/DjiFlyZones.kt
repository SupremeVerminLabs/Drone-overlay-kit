package com.dronesurvey.app.drone

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.CustomUnlock
import com.dronesurvey.core.DjiAccount
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.FlyZoneView
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.NoticeKind
import com.dronesurvey.core.ZoneCategory
import com.dronesurvey.core.ZoneNotice
import com.dronesurvey.core.ZonePart
import dji.common.error.DJIError
import dji.common.flightcontroller.flyzone.CustomUnlockZone
import dji.common.flightcontroller.flyzone.FlyZoneDatabaseState
import dji.common.flightcontroller.flyzone.FlyZoneInformation
import dji.common.flightcontroller.flyzone.FlyZoneState
import dji.common.flightcontroller.flyzone.SubFlyZoneShape
import dji.common.flysafe.notification.FlySafeNotification
import dji.common.flysafe.notification.FlySafeNotificationType
import dji.common.model.LocationCoordinate2D
import dji.common.useraccount.UserAccountState
import dji.common.util.CommonCallbacks
import dji.sdk.flightcontroller.FlyZoneManager
import dji.sdk.sdkmanager.DJISDKManager
import dji.sdk.useraccount.UserAccountInformation
import dji.sdk.useraccount.UserAccountManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

/**
 * DJI fly zones (GEO) through MSDK 4.18's FlyZoneManager and UserAccountManager. Used only by [DjiDrone].
 *
 * What it does: reads the zones nearby, passes on every FlySafe message DJI sends, signs the pilot in on DJI's own page,
 * and unlocks a zone only when the screen asks after the pilot confirmed it. What it never does: switch off, hide or work
 * round a DJI limit. Restricted zones can't be unlocked here at all; DJI decides every unlock on its servers and the drone.
 */
internal object DjiFlyZones {
    private const val TAG = "DroneSurvey/GEO"
    private val main = Handler(Looper.getMainLooper())
    private val _view = MutableStateFlow(FlyZoneView())
    val view: StateFlow<FlyZoneView> = _view

    /** Bumped for every new aircraft link, so messages from an older link are dropped (same idea as DjiDrone's session). */
    private val link = AtomicInteger(0)
    @Volatile private var linked = false
    @Volatile private var custom: Map<Int, CustomUnlockZone> = emptyMap()

    private fun fzm(): FlyZoneManager? = runCatching { DJISDKManager.getInstance().flyZoneManager }.getOrNull()
    private fun accounts(): UserAccountManager? = runCatching { UserAccountManager.getInstance() }.getOrNull()
    private fun ui(done: Done, e: String?) = main.post { done(e) }

    /** After DJI accepted the app key: zones can be read (DJI's database is on the phone) and the pilot can sign in. */
    fun onRegistered() {
        val m = fzm()
        _view.update { it.copy(supported = m != null, error = if (m == null) "This drone setup doesn't give fly-zone data to apps." else null) }
        runCatching {
            accounts()?.addUserAccountStateChangeListener { state: UserAccountState?, _: UserAccountInformation? -> setAccount(state) }
            setAccount(accounts()?.userAccountState)
        }.onFailure { Log.w(TAG, "account listener", it) }
        readDatabaseState()
    }

    private fun setAccount(state: UserAccountState?) {
        val a = when (state) {
            UserAccountState.AUTHORIZED -> DjiAccount.SIGNED_IN
            UserAccountState.NOT_AUTHORIZED -> DjiAccount.SIGNED_IN_NOT_AUTHORIZED
            UserAccountState.TOKEN_OUT_OF_DATE -> DjiAccount.EXPIRED
            UserAccountState.NOT_LOGGED_IN -> DjiAccount.NOT_SIGNED_IN
            else -> DjiAccount.UNKNOWN
        }
        _view.update { it.copy(account = a, accountName = if (a == DjiAccount.NOT_SIGNED_IN) null else it.accountName) }
        if (a == DjiAccount.SIGNED_IN || a == DjiAccount.SIGNED_IN_NOT_AUTHORIZED) runCatching {
            accounts()?.getLoggedInDJIUserAccountName(cbWith<String> { name -> _view.update { it.copy(accountName = name) } })
        }
    }

    private fun readDatabaseState() = runCatching {
        fzm()?.getPreciseDatabaseState(cbWith<FlyZoneDatabaseState> { s ->
            val words = when (s) {
                FlyZoneDatabaseState.UP_TO_DATE -> "Up to date"
                FlyZoneDatabaseState.OUT_OF_DATE -> "Out of date: connect the phone to the internet so DJI can update it"
                FlyZoneDatabaseState.NO_INTERNET_CONNECTION -> "Couldn't check (no internet)"
                FlyZoneDatabaseState.INITIALIZING -> "Loading…"
                else -> null
            }
            _view.update { it.copy(database = words) }
        })
    }

    /** A new aircraft link: start listening to its fly-zone messages. Old messages are cleared. */
    fun onNewLink(model: DroneModel) {
        val l = link.incrementAndGet()
        linked = true
        _view.update { it.copy(notices = emptyList(), stateText = null) }
        val m = fzm() ?: return
        // DJI's 4.18 reference: FlyZoneManager is "not supported by DJI Air 2S", so say so instead of a read error
        if (model == DroneModel.AIR_2S) { _view.update { it.copy(supported = false, zones = emptyList(), loading = false, error = NO_ZONES_AIR_2S) }; return }
        runCatching {
            m.setFlySafeNotificationCallback { n -> if (l == link.get()) onNotice(n) }
        }.onFailure { Log.w(TAG, "flysafe callback", it) }
        runCatching {
            // marked deprecated in 4.18 but still DJI's running "where am I" summary; the messages above stay the main source
            @Suppress("DEPRECATION")
            m.setFlyZoneStateCallback { st: FlyZoneState? -> if (l == link.get()) _view.update { it.copy(stateText = FlyZones.stateText(st?.name)) } }
        }.onFailure { Log.w(TAG, "fly zone state callback", it) }
        runCatching { _view.update { it.copy(customUnlockSupported = m.isCustomUnlockZoneSupported) } }
        readUnlocked()
    }

    fun onLinkGone() {
        link.incrementAndGet()
        linked = false
        _view.update { it.copy(notices = emptyList(), stateText = null, customUnlocks = emptyList()) }
        // the next drone may give zones again
        if (_view.value.error == NO_ZONES_AIR_2S) _view.update { it.copy(supported = fzm() != null, error = null) }
    }

    const val NO_ZONES_AIR_2S = "DJI's SDK gives apps no fly-zone data for the Air 2S, so none are shown here. Check zones and unlocks in DJI Fly before you fly."

    /** Drops messages DJI stopped repeating. Called about once a second while a drone is linked. */
    fun prune() {
        if (_view.value.notices.isNotEmpty()) _view.update { it.copy(notices = FlyZones.merge(it.notices, null, System.currentTimeMillis())) }
    }

    private fun onNotice(n: FlySafeNotification?) {
        n ?: return
        fun ids(list: List<FlyZoneInformation>?) = list.orEmpty().map { it.flyZoneID }
        val notice = when (n.type) {
            FlySafeNotificationType.SERIOUS_WARNING -> n.seriousWarningInformation?.let {
                ZoneNotice(NoticeKind.SERIOUS, it.event?.name ?: "UNKNOWN", it.description.orEmpty(), it.heightLimit.takeIf { h -> h > 0 }, it.countdown.takeIf { c -> c > 0 }, ids(it.flyZoneInformation))
            }
            FlySafeNotificationType.WARNING -> n.warningInformation?.let {
                ZoneNotice(NoticeKind.WARNING, it.event?.name ?: "UNKNOWN", it.description.orEmpty(), it.heightLimit.takeIf { h -> h > 0 }, null, ids(it.flyZoneInformation))
            }
            FlySafeNotificationType.FLYING_SAFETY_TIP -> n.noticeInformation?.let {
                ZoneNotice(NoticeKind.TIP, it.event?.name ?: "UNKNOWN", it.description.orEmpty(), it.heightLimit.takeIf { h -> h > 0 }, null, ids(it.flyZoneInformation))
            }
            FlySafeNotificationType.RETURN_TO_HOME -> n.returnToHomeInformation?.let {
                ZoneNotice(NoticeKind.RETURN_HOME, it.event?.name ?: "UNKNOWN", it.description.orEmpty())
            }
            else -> null
        } ?: return
        // zones a message names are added to the list, so the warning panel can name them even before the area was read
        val named = (n.seriousWarningInformation?.flyZoneInformation.orEmpty() + n.warningInformation?.flyZoneInformation.orEmpty() +
            n.noticeInformation?.flyZoneInformation.orEmpty()).mapNotNull { toZone(it, emptySet()) }
        _view.update { v ->
            val known = v.zones.map { it.id }.toSet()
            v.copy(notices = FlyZones.merge(v.notices, notice, System.currentTimeMillis()), zones = v.zones + named.filter { it.id !in known }.distinctBy { it.id })
        }
    }

    /** Reads the zones within about 20 km of [at]. Works before a drone is linked too, from DJI's database on the phone. */
    fun refresh(at: LatLon) {
        val m = fzm() ?: return
        if (!at.valid) return
        _view.update { it.copy(loading = true, loadedAt = at, loadedMs = System.currentTimeMillis()) }
        runCatching {
            m.getFlyZonesInSurroundingArea(at.lat, at.lon, object : CommonCallbacks.CompletionCallbackWith<ArrayList<FlyZoneInformation>> {
                override fun onSuccess(list: ArrayList<FlyZoneInformation>?) {
                    val unlocked = _view.value.zones.filter { it.unlocked }.associate { it.id to it.unlockedUntil }
                    val zones = list.orEmpty().mapNotNull { toZone(it, emptySet()) }.map { z -> unlocked[z.id]?.let { z.copy(unlockedUntil = it) } ?: z }
                    _view.update { it.copy(loading = false, error = null, zones = zones) }
                    readUnlocked()
                    readDatabaseState()
                }
                override fun onFailure(e: DJIError?) { _view.update { it.copy(loading = false, error = "Couldn't read fly zones: ${e?.description ?: "no answer"}") } }
            })
        }.onFailure { t -> _view.update { it.copy(loading = false, error = "Couldn't read fly zones: ${t.message}") } }
    }

    /** Which zones DJI has unlocked for this drone (from the drone itself). Needs a linked drone. */
    private fun readUnlocked() {
        if (!linked) return
        val m = fzm() ?: return
        runCatching {
            m.getUnlockedFlyZonesForAircraft(cbWith<List<FlyZoneInformation>> { list ->
                val until = list.orEmpty().associate { it.flyZoneID to (it.unlockEndTime?.takeIf { s -> s.isNotBlank() } ?: "unlocked") }
                _view.update { v -> v.copy(zones = v.zones.map { z -> z.copy(unlockedUntil = until[z.id]) }) }
            })
        }.onFailure { Log.w(TAG, "unlocked zones", it) }
    }

    fun unlock(zoneId: Int, done: Done) {
        val v = _view.value
        val z = v.zones.firstOrNull { it.id == zoneId }
        when {
            z == null -> { done("That zone isn't in the list any more. Refresh the zones and try again."); return }
            !z.selfUnlockable -> { done("DJI doesn't let a pilot unlock a ${z.category.label.lowercase()} from an app."); return }
            v.account == DjiAccount.NOT_SIGNED_IN || v.account == DjiAccount.EXPIRED -> { done("Sign in to your DJI account first."); return }
            !linked -> { done("Connect the drone first: the unlock is loaded onto the drone."); return }
        }
        val m = fzm() ?: run { done("DJI's fly-zone service isn't available."); return }
        val after: (DJIError?) -> Unit = { e ->
            if (e == null) { readUnlocked(); v.loadedAt?.let { refresh(it) } }
            ui(done, e?.description)
        }
        runCatching {
            // Newer drones (Mini 2, Mavic Air 2) take one zone at a time; older ones take a list. Fall back only if DJI says
            // the first way isn't supported, so a real refusal is never retried another way.
            m.unlockAuthorizationFlyZone(zoneId, CommonCallbacks.CompletionCallback<DJIError> { e ->
                if (e != null && e.description.orEmpty().contains("support", ignoreCase = true)) {
                    runCatching { m.unlockFlyZones(arrayListOf(zoneId), CommonCallbacks.CompletionCallback<DJIError> { e2 -> after(e2) }) }.onFailure { ui(done, it.message) }
                } else after(e)
            })
        }.onFailure { ui(done, it.message) }
    }

    fun signIn(activity: Activity, done: Done) {
        val a = accounts() ?: run { done("DJI's account service isn't available."); return }
        runCatching {
            a.logIntoDJIUserAccount(activity, object : CommonCallbacks.CompletionCallbackWith<UserAccountState> {
                override fun onSuccess(state: UserAccountState?) { setAccount(state); ui(done, null) }
                override fun onFailure(e: DJIError?) { ui(done, e?.description ?: "Sign-in didn't finish.") }
            })
        }.onFailure { done(it.message) }
    }

    fun signOut(done: Done) {
        val a = accounts() ?: run { done(null); return }
        runCatching {
            a.logoutOfDJIUserAccount(CommonCallbacks.CompletionCallback<DJIError> { e -> if (e == null) setAccount(UserAccountState.NOT_LOGGED_IN); ui(done, e?.description) })
        }.onFailure { done(it.message) }
    }

    fun loadCustom(done: Done) {
        val m = fzm() ?: run { done("DJI's fly-zone service isn't available."); return }
        if (!linked) { done("Connect the drone first."); return }
        if (!_view.value.customUnlockSupported) { done("This drone doesn't take custom unlocks through apps."); return }
        runCatching {
            m.reloadUnlockedZoneGroupsFromServer(CommonCallbacks.CompletionCallback<DJIError> { e ->
                if (e != null) ui(done, "Couldn't fetch from DJI: ${e.description}")
                else m.syncUnlockedZoneGroupToAircraft(CommonCallbacks.CompletionCallback<DJIError> { e2 ->
                    if (e2 != null) ui(done, "Couldn't load them onto the drone: ${e2.description}") else readCustom(done)
                })
            })
        }.onFailure { done(it.message) }
    }

    private fun readCustom(done: Done) {
        val m = fzm() ?: return
        m.getCustomUnlockZonesFromAircraft(object : CommonCallbacks.CompletionCallbackWith<List<CustomUnlockZone>> {
            override fun onSuccess(list: List<CustomUnlockZone>?) {
                val l = list.orEmpty()
                custom = l.associateBy { it.id }
                _view.update { v -> v.copy(customUnlocks = l.map { CustomUnlock(it.id, it.name ?: "Custom unlock ${it.id}", it.isEnabled, it.isExpired, it.startTime.orEmpty(), it.endTime.orEmpty()) }) }
                readUnlocked()
                ui(done, null)
            }
            override fun onFailure(e: DJIError?) { ui(done, e?.description ?: "Couldn't read custom unlocks.") }
        })
    }

    fun setCustom(id: Int, on: Boolean, done: Done) {
        val m = fzm() ?: run { done("DJI's fly-zone service isn't available."); return }
        val zone = custom[id]
        if (on && zone == null) { done("Load the custom unlocks again first."); return }
        if (on && zone!!.isExpired) { done("That custom unlock has expired. Ask DJI for a new one."); return }
        runCatching {
            // null switches off the one that's on (DJI allows one at a time)
            m.enableCustomUnlockZone(if (on) zone else null, CommonCallbacks.CompletionCallback<DJIError> { e -> if (e != null) ui(done, e.description) else readCustom(done) })
        }.onFailure { done(it.message) }
    }

    private fun LocationCoordinate2D?.toLatLon(): LatLon? = this?.let { LatLon(it.latitude, it.longitude) }?.takeIf { it.valid }

    private fun toZone(i: FlyZoneInformation, unlocked: Set<Int>): FlyZone? = runCatching {
        val parts = i.subFlyZones.orEmpty().mapNotNull { s ->
            val h = s.maxFlightHeight.takeIf { it > 0 }
            when (s.shape) {
                SubFlyZoneShape.POLYGON -> ZonePart(polygon = s.vertices.orEmpty().mapNotNull { it.toLatLon() }, maxHeightM = h).takeIf { it.isPolygon }
                SubFlyZoneShape.CYLINDER -> s.center.toLatLon()?.let { ZonePart(center = it, radiusM = s.radius, maxHeightM = h) }
                else -> null
            }
        }
        val category = when (i.category?.name) {
            "RESTRICTED" -> ZoneCategory.RESTRICTED
            "AUTHORIZATION" -> ZoneCategory.AUTHORIZATION
            "ENHANCED_WARNING" -> ZoneCategory.ENHANCED_WARNING
            "WARNING" -> ZoneCategory.WARNING
            else -> ZoneCategory.UNKNOWN
        }
        val reason = FlyZones.reasonText(i.reason?.name)
        FlyZone(
            id = i.flyZoneID, name = i.name?.takeIf { it.isNotBlank() } ?: reason.ifBlank { "Fly zone ${i.flyZoneID}" }, category = category, reason = reason,
            center = i.coordinate.toLatLon(), radiusM = i.radius, parts = parts,
            unlockedUntil = if (i.flyZoneID in unlocked) "unlocked" else null,
            startTime = i.startTime.orEmpty(), endTime = i.endTime.orEmpty(),
        ).takeIf { it.center != null || it.parts.isNotEmpty() }
    }.getOrNull()

    private fun <T> cbWith(ok: (T?) -> Unit) = object : CommonCallbacks.CompletionCallbackWith<T> {
        override fun onSuccess(v: T?) { runCatching { ok(v) }.onFailure { Log.w(TAG, "callback", it) } }
        override fun onFailure(e: DJIError?) { Log.w(TAG, "DJI said: ${e?.description}") }
    }
}
