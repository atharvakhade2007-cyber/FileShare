package com.example.fileshare.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.fileshare.model.QueuedItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ThreadLocalRandom

/**
 * Singleton repository that owns the single source of truth for the shared file queue,
 * the shared session PIN and the server running flag.
 *
 * The Ktor service, the ViewModel and the Compose UI all run in the same process and
 * observe the same StateFlows, so they always see identical state.
 *
 * The queue is persisted to a small JSON file so it survives the activity or process
 * being killed, and shared content URIs are granted persistable read permission.
 */
object TransferQueueRepository {

    private const val TAG = "TransferQueueRepository"
    private const val QUEUE_FILE = "queue.json"

    private val _queue = MutableStateFlow<List<QueuedItem>>(emptyList())
    val queue: StateFlow<List<QueuedItem>> = _queue.asStateFlow()

    private val _sessionPin = MutableStateFlow(generatePin())
    val sessionPin: StateFlow<String> = _sessionPin.asStateFlow()

    private val _serverRunning = MutableStateFlow(false)
    val serverRunning: StateFlow<Boolean> = _serverRunning.asStateFlow()

    /** Bumped on every visible change so the PC web UI can poll cheaply with an ETag. */
    @Volatile
    var revision: Long = 0L
        private set

    @Volatile
    private var appContext: Context? = null

    /** Loads the persisted queue. Safe to call more than once. */
    fun init(context: Context) {
        if (appContext != null) return
        val ctx = context.applicationContext
        appContext = ctx
        restore(ctx)
    }

    /** Adds an item to the queue and persists it. */
    @Synchronized
    fun enqueue(item: QueuedItem) {
        persistPermission(item.contentUri)
        _queue.value = _queue.value + item
        bump()
    }

    /** Removes a single item by ID (e.g. after it has been sent). */
    @Synchronized
    fun remove(id: String) {
        val updated = _queue.value.filterNot { it.id == id }
        if (updated.size == _queue.value.size) return
        _queue.value = updated
        bump()
    }

    /** Clears the entire queue. */
    @Synchronized
    fun clear() {
        if (_queue.value.isEmpty()) return
        _queue.value = emptyList()
        bump()
    }

    /** Updates one item's transfer status. */
    @Synchronized
    fun markStatus(id: String, status: String) {
        var changed = false
        val updated = _queue.value.map { item ->
            if (item.id == id && item.status != status) {
                changed = true
                item.copy(status = status)
            } else {
                item
            }
        }
        if (!changed) return
        _queue.value = updated
        bump()
    }

    /** Replaces the session PIN with a fresh random one and returns it. */
    @Synchronized
    fun regeneratePin(): String {
        val pin = generatePin()
        _sessionPin.value = pin
        return pin
    }

    fun setServerRunning(running: Boolean) {
        if (_serverRunning.value == running) return
        _serverRunning.value = running
        revision++
    }

    private fun bump() {
        revision++
        persist()
    }

    /**
     * Keeps the URI readable after this process restarts. Not every provider allows
     * persistable grants, so a refusal is handled quietly.
     */
    private fun persistPermission(uri: Uri) {
        val ctx = appContext ?: return
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            Log.d(TAG, "Provider does not allow persistable access for $uri")
        } catch (e: Exception) {
            Log.d(TAG, "Could not persist access for $uri", e)
        }
    }

    private fun persist() {
        val ctx = appContext ?: return
        try {
            val array = JSONArray()
            for (item in _queue.value) {
                array.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("fileName", item.fileName)
                        .put("mimeType", item.mimeType)
                        .put("sizeBytes", item.sizeBytes)
                        .put("uri", item.contentUri.toString())
                        .put("status", item.status)
                )
            }
            File(ctx.filesDir, QUEUE_FILE).writeText(array.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Could not persist the queue", e)
        }
    }

    private fun restore(context: Context) {
        try {
            val file = File(context.filesDir, QUEUE_FILE)
            if (!file.exists()) return
            val array = JSONArray(file.readText())
            val items = ArrayList<QueuedItem>(array.length())
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val uri = obj.optString("uri").takeIf { it.isNotBlank() } ?: continue
                items += QueuedItem(
                    id = obj.optString("id").takeIf { it.isNotBlank() }
                        ?: java.util.UUID.randomUUID().toString(),
                    fileName = obj.optString("fileName", "file"),
                    mimeType = obj.optString("mimeType", "application/octet-stream"),
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    contentUri = Uri.parse(uri),
                    // A transfer cannot survive a restart, so nothing stays "downloading".
                    status = when (obj.optString("status")) {
                        QueuedItem.STATUS_SENT -> QueuedItem.STATUS_SENT
                        QueuedItem.STATUS_RECEIVED -> QueuedItem.STATUS_RECEIVED
                        else -> QueuedItem.STATUS_QUEUED
                    }
                )
                persistPermission(Uri.parse(uri))
            }
            if (items.isNotEmpty()) {
                _queue.value = items
                revision++
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not restore the queue", e)
        }
    }

    private fun generatePin(): String = ThreadLocalRandom.current()
        .nextInt(1000, 10_000)
        .toString()
}
