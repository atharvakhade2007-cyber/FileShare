package com.example.fileshare.nearby

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import com.example.fileshare.prefs.AppPreferences
import com.example.fileshare.transfer.TransferFlowDirection
import kotlinx.coroutines.flow.StateFlow

/**
 * Thin client-side facade over [NearbyTransferManager] so the Phone tab can stay a
 * plain Compose screen. All transfer state lives in the manager, which the foreground
 * service and the UI share.
 */
class NearbyViewModel : ViewModel() {

    val devices: StateFlow<List<NearbyTransferManager.Device>> = NearbyTransferManager.devices
    val transfers: StateFlow<List<NearbyTransferManager.Transfer>> = NearbyTransferManager.transfers
    val incoming: StateFlow<NearbyTransferManager.IncomingRequest?> = NearbyTransferManager.incoming
    val isAdvertising: StateFlow<Boolean> = NearbyTransferManager.isAdvertising
    val isDiscovering: StateFlow<Boolean> = NearbyTransferManager.isDiscovering
    val connectedDevice: StateFlow<String?> = NearbyTransferManager.connectedDevice
    val message: StateFlow<String?> = NearbyTransferManager.message
    val autoAccept: StateFlow<Boolean> = AppPreferences.nearbyAutoAccept
    val displayName: StateFlow<String> = AppPreferences.displayName
    val trustedPeers: StateFlow<List<String>> = AppPreferences.trustedPeers
    val autoHideVisible: StateFlow<Boolean> = AppPreferences.autoHideVisible
    val skipIdenticalFiles: StateFlow<Boolean> = AppPreferences.skipIdenticalFiles

    fun setVisible(context: Context, visible: Boolean) {
        NearbyTransferManager.setVisible(context, visible)
        if (visible) {
            NearbyTransferService.start(context)
        } else if (NearbyTransferManager.transfers.value.none { it.state == NearbyTransferManager.State.ACTIVE }) {
            NearbyTransferService.stop(context)
        }
    }

    fun startSearch(context: Context) {
        NearbyTransferManager.startDiscovery(context)
    }

    fun stopSearch() {
        NearbyTransferManager.stopDiscovery()
    }

    fun sendTo(
        context: Context,
        device: NearbyTransferManager.Device,
        uris: List<Uri>,
        direction: TransferFlowDirection = TransferFlowDirection.Default
    ) {
        NearbyTransferService.start(context)
        NearbyTransferManager.connectAndSend(context, device, uris, direction)
    }

    /** Continues a transfer that was started by touching the two phones together. */
    fun connectFromTap(
        context: Context,
        advertisedName: String,
        direction: TransferFlowDirection,
        uris: List<Uri> = emptyList()
    ) {
        NearbyTransferService.start(context)
        NearbyTransferManager.connectFromTap(context, advertisedName, direction, uris)
    }

    fun accept(context: Context, request: NearbyTransferManager.IncomingRequest) {
        NearbyTransferManager.accept(context, request)
    }

    fun reject(context: Context, request: NearbyTransferManager.IncomingRequest) {
        NearbyTransferManager.reject(context, request)
    }

    fun disconnect() {
        NearbyTransferManager.disconnect()
    }

    fun setAutoAccept(context: Context, enabled: Boolean) {
        AppPreferences.setNearbyAutoAccept(context, enabled)
    }

    fun renameSelf(context: Context, name: String) {
        AppPreferences.setDisplayName(context, name)
        NearbyTransferManager.onLocalNameChanged(context)
    }

    fun setAutoHideVisible(context: Context, enabled: Boolean) {
        AppPreferences.setAutoHideVisible(context, enabled)
    }

    fun setSkipIdenticalFiles(context: Context, enabled: Boolean) {
        AppPreferences.setSkipIdenticalFiles(context, enabled)
    }

    /** Drops finished rows from the Recent list; active transfers stay. */
    fun clearHistory() {
        NearbyTransferManager.clearTransfers()
    }

    fun forgetTrustedPeers(context: Context) {
        AppPreferences.forgetTrustedPeers(context)
    }

    fun showMessage(text: String) {
        NearbyTransferManager.showMessage(text)
    }

    fun clearMessage() {
        NearbyTransferManager.clearMessage()
    }
}
