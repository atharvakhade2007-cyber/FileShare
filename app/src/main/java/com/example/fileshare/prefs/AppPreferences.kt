package com.example.fileshare.prefs

import android.content.Context
import com.example.fileshare.transfer.TransferFlowDirection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

    /**
     * Persisted user settings, backed by SharedPreferences and exposed as StateFlows
     * so the UI reacts without polling.
     *
     * The phone-to-phone path is Wi-Fi-first when the phones are reachable over Wi-Fi,
     * with Nearby Connections as the fallback. NFC is only the tap intro.
     */
    object AppPreferences {

    private const val FILE_NAME = "fileshare_prefs"
    private const val KEY_AUTO_START = "auto_start_server"
    private const val KEY_KEEP_AFTER_DOWNLOAD = "keep_after_download"
    private const val KEY_NEARBY_AUTO_ACCEPT = "nearby_auto_accept"
    private const val KEY_FLOW_DIRECTION = "flow_direction"
    private const val KEY_OVERLAY_ANIMATION = "overlay_animation"

    /** Server starts by default so the PC can connect without an extra tap. */
    private val _autoStartServer = MutableStateFlow(true)
    val autoStartServer: StateFlow<Boolean> = _autoStartServer.asStateFlow()

    /** When on, a downloaded file stays in the queue instead of being removed. */
    private val _keepAfterDownload = MutableStateFlow(false)
    val keepAfterDownload: StateFlow<Boolean> = _keepAfterDownload.asStateFlow()

    /** When on, incoming phone-to-phone transfers are accepted without a prompt. */
    private val _nearbyAutoAccept = MutableStateFlow(false)
    val nearbyAutoAccept: StateFlow<Boolean> = _nearbyAutoAccept.asStateFlow()

    /** Last direction chosen on the dial, reused by the NFC tap flow. */
    private val _flowDirection = MutableStateFlow(TransferFlowDirection.Default)
    val flowDirection: StateFlow<TransferFlowDirection> = _flowDirection.asStateFlow()

    /** When on, transfers animate on top of other apps (needs overlay permission). */
    private val _overlayAnimation = MutableStateFlow(true)
    val overlayAnimation: StateFlow<Boolean> = _overlayAnimation.asStateFlow()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val prefs = prefs(context)
        _autoStartServer.value = prefs.getBoolean(KEY_AUTO_START, true)
        _keepAfterDownload.value = prefs.getBoolean(KEY_KEEP_AFTER_DOWNLOAD, false)
        _nearbyAutoAccept.value = prefs.getBoolean(KEY_NEARBY_AUTO_ACCEPT, false)
        _flowDirection.value = TransferFlowDirection.fromWire(prefs.getString(KEY_FLOW_DIRECTION, null))
        _overlayAnimation.value = prefs.getBoolean(KEY_OVERLAY_ANIMATION, true)
        loaded = true
    }

    fun setAutoStartServer(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_START, enabled).apply()
        _autoStartServer.value = enabled
        loaded = true
    }

    fun setKeepAfterDownload(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_AFTER_DOWNLOAD, enabled).apply()
        _keepAfterDownload.value = enabled
        loaded = true
    }

    fun setNearbyAutoAccept(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NEARBY_AUTO_ACCEPT, enabled).apply()
        _nearbyAutoAccept.value = enabled
        loaded = true
    }

    fun setFlowDirection(context: Context, direction: TransferFlowDirection) {
        prefs(context).edit().putString(KEY_FLOW_DIRECTION, direction.wire).apply()
        _flowDirection.value = direction
        loaded = true
    }

    fun setOverlayAnimation(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_OVERLAY_ANIMATION, enabled).apply()
        _overlayAnimation.value = enabled
        loaded = true
    }

    /** Synchronous read, safe to call from the server thread. */
    fun keepAfterDownload(context: Context): Boolean {
        ensureLoaded(context)
        return _keepAfterDownload.value
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
}
