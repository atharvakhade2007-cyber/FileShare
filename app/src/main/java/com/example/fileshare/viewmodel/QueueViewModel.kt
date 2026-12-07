package com.example.fileshare.viewmodel

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fileshare.model.QueuedItem
import com.example.fileshare.network.NetworkMonitor
import com.example.fileshare.prefs.AppPreferences
import com.example.fileshare.repository.TransferQueueRepository
import com.example.fileshare.service.FileShareServerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for the share queue and the embedded Ktor server.
 *
 * The queue, PIN and server-running flag live in [TransferQueueRepository] so the
 * foreground service, this ViewModel and the UI always observe the same state.
 */
class QueueViewModel : ViewModel() {

    private companion object {
        const val TAG = "QueueViewModel"
        const val SERVER_PORT = FileShareServerService.PORT
    }

    val queue: StateFlow<List<QueuedItem>> = TransferQueueRepository.queue
    val sessionPin: StateFlow<String> = TransferQueueRepository.sessionPin
    val isServerRunning: StateFlow<Boolean> = TransferQueueRepository.serverRunning
    val autoStartServer: StateFlow<Boolean> = AppPreferences.autoStartServer
    val keepAfterDownload: StateFlow<Boolean> = AppPreferences.keepAfterDownload

    private val _connectionStatus = MutableStateFlow(NetworkMonitor.ConnectionStatus())
    val connectionStatus: StateFlow<NetworkMonitor.ConnectionStatus> = _connectionStatus.asStateFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var connectivityManager: ConnectivityManager? = null

    /**
     * Replaces the old 5 second polling loop: the platform tells us when the network
     * appears or disappears, so the address and banner update immediately.
     */
    fun startNetworkMonitoring(context: Context) {
        if (networkCallback != null) return
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        if (manager == null) {
            refreshConnection(appContext)
            return
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshConnection(appContext)
            }

            override fun onLost(network: Network) {
                refreshConnection(appContext)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                refreshConnection(appContext)
            }
        }

        connectivityManager = manager
        try {
            manager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Could not register network callback", e)
        }
        refreshConnection(appContext)
    }

    /** Re-reads the network state once; safe to call from the UI's Refresh button. */
    fun refreshConnection(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                NetworkMonitor(appContext).currentStatus()
            }
            _connectionStatus.value = status
        }
    }

    /** Reads metadata from a content URI and adds the file to the queue. */
    fun enqueue(context: Context, uri: Uri, mimeType: String?) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val item = withContext(Dispatchers.IO) {
                readMetadata(appContext, uri, mimeType)
            }
            TransferQueueRepository.enqueue(item)
        }
    }

    fun clearQueue() {
        TransferQueueRepository.clear()
    }

    /**
     * Starts the server on app launch when the user has auto-start enabled
     * (the default). Doing nothing here leaves the server stopped.
     */
    fun startServerIfAutoStart(context: Context) {
        AppPreferences.ensureLoaded(context)
        if (!AppPreferences.autoStartServer.value) return
        if (TransferQueueRepository.serverRunning.value) return
        Log.d(TAG, "Auto-starting server")
        startServer(context)
    }

    fun setAutoStartServer(context: Context, enabled: Boolean) {
        AppPreferences.setAutoStartServer(context, enabled)
    }

    fun setKeepAfterDownload(context: Context, enabled: Boolean) {
        AppPreferences.setKeepAfterDownload(context, enabled)
    }

    fun startServer(context: Context) {
        val intent = Intent(context, FileShareServerService::class.java)
            .setAction(FileShareServerService.ACTION_START)
        ContextCompat.startForegroundService(context.applicationContext, intent)
    }

    fun stopServer(context: Context) {
        val intent = Intent(context, FileShareServerService::class.java)
            .setAction(FileShareServerService.ACTION_STOP)
        try {
            context.applicationContext.startService(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Could not stop service", e)
        }
        TransferQueueRepository.setServerRunning(false)
    }

    fun regeneratePin() {
        TransferQueueRepository.regeneratePin()
    }

    /** Builds the browser URL the PC should open, or null when not reachable. */
    fun serverUrl(status: NetworkMonitor.ConnectionStatus): String? {
        val ip = status.ipAddress ?: return null
        return "http://$ip:$SERVER_PORT"
    }

    private fun readMetadata(context: Context, uri: Uri, mimeType: String?): QueuedItem {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = 0L

        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        cursor.getString(nameIndex)?.let { name = it }
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read metadata for $uri", e)
        }

        val type = mimeType
            ?: try {
                context.contentResolver.getType(uri)
            } catch (e: Exception) {
                null
            }
            ?: "application/octet-stream"

        return QueuedItem(
            fileName = name,
            mimeType = type,
            sizeBytes = size,
            contentUri = uri
        )
    }

    override fun onCleared() {
        val callback = networkCallback
        if (callback != null) {
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
        networkCallback = null
        connectivityManager = null
        super.onCleared()
    }
}
