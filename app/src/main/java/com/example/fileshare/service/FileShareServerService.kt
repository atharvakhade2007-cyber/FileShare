package com.example.fileshare.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.fileshare.MainActivity
import com.example.fileshare.model.QueuedItem
import com.example.fileshare.nearby.NearbyFileStore
import com.example.fileshare.nearby.NearbyTransferManager
import com.example.fileshare.network.LanInbox
import com.example.fileshare.network.NetworkMonitor
import com.example.fileshare.network.UsbLink
import com.example.fileshare.prefs.AppPreferences
import com.example.fileshare.repository.TransferQueueRepository
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.origin
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground service that hosts the Ktor HTTP server used to move files between the
 * phone and a PC.
 *
 * Listens on 0.0.0.0:8080. Every API call must carry the session PIN shown in the app.
 * GET / serves the zero-install web UI from assets/index.html.
 *
 * Endpoints:
 *   GET  /                      web UI
 *   GET  /api/files?pin=        queue as JSON (supports If-None-Match / 304)
 *   GET  /api/download/{id}     stream one file to the PC
 *   POST /api/upload?pin=&name= save one uploaded file to Downloads/FileShare
 *   POST /api/clear?pin=        empty the queue
 */
class FileShareServerService : Service() {

    companion object {
        private const val TAG = "FileShareServerService"

        const val PORT = 8080
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "fileshare_server"

        const val ACTION_START = "com.example.fileshare.service.action.START"
        const val ACTION_STOP = "com.example.fileshare.service.action.STOP"

        private const val ASSET_INDEX_HTML = "index.html"

        private const val MANIFEST_JSON =
            "{\"name\":\"FileShare\",\"short_name\":\"FileShare\"," +
                "\"start_url\":\"/\",\"scope\":\"/\",\"display\":\"standalone\"," +
                "\"background_color\":\"#090c10\",\"theme_color\":\"#0284c7\"," +
                "\"icons\":[{\"src\":\"/apple-touch-icon.png\",\"sizes\":\"180x180\"," +
                "\"type\":\"image/png\",\"purpose\":\"any\"}]}"
        private const val BUFFER_SIZE = 1024 * 1024

        /** How often the receive animation may be updated while bytes flow. */
        private const val PROGRESS_INTERVAL_MS = 100L
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val BASE_LOCKOUT_MS = 30_000L
        private const val MAX_LOCKOUT_MS = 5 * 60_000L
    }

    private class AttemptState {
        var failures = 0
        var blockedUntil = 0L
    }

    /** Wrong-PIN throttling, keyed by client address. */
    private val failedAttempts = ConcurrentHashMap<String, AttemptState>()

    private class ActiveTransfer(
        val name: String,
        val outgoing: Boolean,
        val totalBytes: Long
    ) {
        @Volatile
        var bytes = 0L

        @Volatile
        var completed = false

        @Volatile
        var failed = false
    }

    /** Home-screen icon, drawn once on the phone so the page needs no image file. */
    private val iconPng: ByteArray by lazy { buildIconPng() }

    private var stopServerAction: (() -> Unit)? = null
    private var indexHtml: String = "<h1>FileShare</h1><p>Web UI not available.</p>"
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var connectivityManager: ConnectivityManager? = null

    @Volatile
    private var activeTransfer: ActiveTransfer? = null

    @Volatile
    private var lastProgressNotify = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        AppPreferences.ensureLoaded(this)
        TransferQueueRepository.init(this)
        indexHtml = loadAsset(ASSET_INDEX_HTML)
            ?: "<h1>FileShare</h1><p>Web UI not available.</p>"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                START_NOT_STICKY
            }
            else -> {
                startServer()
                START_STICKY
            }
        }
    }

    private fun startServer() {
        // Enter the foreground immediately so Android does not kill the service.
        startForeground(NOTIFICATION_ID, buildNotification())

        if (stopServerAction != null) return

        failedAttempts.clear()

        try {
            val embedded = embeddedServer(CIO, host = "0.0.0.0", port = PORT) {
                configureRoutes()
            }
            embedded.start(wait = false)
            stopServerAction = { embedded.stop(500, 1500) }
            TransferQueueRepository.setServerRunning(true)
            Log.d(TAG, "Server started on port $PORT with PIN ${TransferQueueRepository.sessionPin.value}")
            observePin()
            observeNetwork()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start server", e)
            TransferQueueRepository.setServerRunning(false)
            stopForeground(true)
            stopSelf()
        }
    }

    /** Keeps the notification in sync when the PIN is regenerated. */
    private fun observePin() {
        notificationJob?.cancel()
        notificationJob = serviceScope.launch {
            TransferQueueRepository.sessionPin.collect {
                // A new PIN starts a clean slate for every PC.
                failedAttempts.clear()
                updateNotification()
            }
        }
    }

    /**
     * The PC URL changes when USB tethering or Wi-Fi comes up. Refresh the notification
     * on network changes instead of only when the PIN is regenerated.
     */
    private fun observeNetwork() {
        if (networkCallback != null) return
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                updateNotification()
            }

            override fun onLost(network: Network) {
                updateNotification()
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                updateNotification()
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
            connectivityManager = manager
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Could not observe network changes", e)
        }
    }

    private fun stopObservingNetwork() {
        val callback = networkCallback ?: return
        try {
            connectivityManager?.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
        networkCallback = null
        connectivityManager = null
    }

    private fun updateNotification() {
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification())
        } catch (e: SecurityException) {
            Log.d(TAG, "Notification permission not granted", e)
        } catch (e: Exception) {
            Log.w(TAG, "Could not update notification", e)
        }
    }

    private fun beginTransfer(transfer: ActiveTransfer) {
        activeTransfer = transfer
        lastProgressNotify = 0L
        updateNotification()
    }

    private fun reportTransferProgress(transfer: ActiveTransfer, bytes: Long) {
        transfer.bytes = bytes
        // Another PC request may have replaced this one in the notification.
        if (activeTransfer !== transfer) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgressNotify >= 500L ||
            (transfer.totalBytes > 0L && bytes >= transfer.totalBytes)
        ) {
            lastProgressNotify = now
            updateNotification()
        }
    }

    private fun finishTransfer(transfer: ActiveTransfer, success: Boolean) {
        transfer.completed = success
        transfer.failed = !success
        if (success && transfer.totalBytes > 0L) {
            transfer.bytes = transfer.totalBytes
        }
        if (activeTransfer !== transfer) return
        updateNotification()
        serviceScope.launch {
            delay(3_000L)
            if (activeTransfer === transfer) {
                activeTransfer = null
                updateNotification()
            }
        }
    }

    private fun stopServer() {
        try {
            stopServerAction?.invoke()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping server", e)
        }
        stopServerAction = null
        notificationJob?.cancel()
        notificationJob = null
        stopObservingNetwork()
        activeTransfer = null
        TransferQueueRepository.setServerRunning(false)
        stopForeground(true)
        stopSelf()
        Log.d(TAG, "Server stopped")
    }

    private fun Application.configureRoutes() {
        routing {
            // Zero-install web UI (the page itself asks for the PIN)
            get("/") {
                if (!pcBrowserAllowed()) {
                    call.respondText(pcBrowserClosedText(), status = HttpStatusCode.NotFound)
                    return@get
                }
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.respondText(indexHtml, ContentType.Text.Html)
            }

            get("/favicon.ico") {
                call.respond(HttpStatusCode.NoContent)
            }

            // An iPhone (or an Android browser) can add this page to the home screen:
            // these two files give it a name, a colour and an icon. The page is then an
            // app on the phone without an install and without an app store.
            get("/manifest.webmanifest") {
                call.response.header(HttpHeaders.CacheControl, "no-cache")
                call.respondText(
                    MANIFEST_JSON,
                    ContentType.parse("application/manifest+json")
                )
            }

            get("/apple-touch-icon.png") {
                call.response.header(HttpHeaders.CacheControl, "max-age=86400")
                call.respondBytes(iconPng, ContentType.Image.PNG)
            }

            // List queued files as JSON. Cheap polling: the browser sends back the ETag.
            get("/api/files") {
                if (!pcBrowserAllowed()) {
                    call.respondText(pcBrowserClosedText(), status = HttpStatusCode.NotFound)
                    return@get
                }
                if (!authorize(call)) return@get

                val etag = "W/\"${TransferQueueRepository.revision}\""
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.response.header(HttpHeaders.ETag, etag)

                if (call.request.headers[HttpHeaders.IfNoneMatch] == etag) {
                    call.respond(HttpStatusCode.NotModified)
                    return@get
                }

                call.respondText(
                    jsonFor(TransferQueueRepository.queue.value),
                    ContentType.Application.Json
                )
            }

            // The web UI validates a download before handing it to the browser, so a
            // missing/unreadable file is reported as an error instead of being saved as
            // an error page. HEAD never transfers the file contents.
            head("/api/download/{id}") {
                if (!pcBrowserAllowed()) {
                    call.respond(HttpStatusCode.NotFound)
                    return@head
                }
                if (!authorize(call)) return@head

                val id = call.parameters["id"]
                val item = TransferQueueRepository.queue.value.firstOrNull { it.id == id }
                if (item == null) {
                    call.respond(HttpStatusCode.NotFound)
                    return@head
                }
                val readable = try {
                    contentResolver.openInputStream(item.contentUri)?.use { true } ?: false
                } catch (e: Exception) {
                    Log.w(TAG, "Could not open ${item.contentUri}", e)
                    false
                }
                if (!readable) {
                    call.respond(HttpStatusCode.NotFound)
                    return@head
                }
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.respond(HttpStatusCode.OK)
            }

            // Stream one file by ID.
            get("/api/download/{id}") {
                if (!pcBrowserAllowed()) {
                    call.respondText(pcBrowserClosedText(), status = HttpStatusCode.NotFound)
                    return@get
                }
                if (!authorize(call)) return@get

                val id = call.parameters["id"]
                val item = TransferQueueRepository.queue.value.firstOrNull { it.id == id }
                if (item == null) {
                    call.respondText(
                        "This file is no longer in the queue.",
                        status = HttpStatusCode.NotFound
                    )
                    return@get
                }

                val stream: InputStream? = try {
                    contentResolver.openInputStream(item.contentUri)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not open ${item.contentUri}", e)
                    null
                }
                if (stream == null) {
                    call.respondText(
                        "The phone cannot read this file any more. Share it again.",
                        status = HttpStatusCode.NotFound
                    )
                    return@get
                }

                val safeName = headerSafeName(item.fileName)
                val encodedName = URLEncoder.encode(item.fileName, "UTF-8").replace("+", "%20")
                call.response.header(
                    HttpHeaders.ContentDisposition,
                    "attachment; filename=\"$safeName\"; filename*=UTF-8''$encodedName"
                )
                call.response.header(HttpHeaders.CacheControl, "no-store")

                // Never emit a wildcard content type such as "*/*"; browsers do not
                // know what to do with it and the saved file loses its type.
                val declaredType = item.mimeType
                    .takeIf { it.isNotBlank() && it != "*/*" && !it.endsWith("/*") }
                    ?: "application/octet-stream"
                val contentType = try {
                    ContentType.parse(declaredType)
                } catch (e: Exception) {
                    ContentType.Application.OctetStream
                }

                TransferQueueRepository.markStatus(item.id, QueuedItem.STATUS_DOWNLOADING)
                val transfer = ActiveTransfer(
                    name = item.fileName,
                    outgoing = true,
                    totalBytes = item.sizeBytes
                )
                beginTransfer(transfer)
                var completed = false
                try {
                    call.respondOutputStream(
                        contentType = contentType,
                        status = HttpStatusCode.OK,
                        contentLength = item.sizeBytes.takeIf { it > 0 }
                    ) {
                        stream.use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var sent = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                write(buffer, 0, read)
                                sent += read
                                reportTransferProgress(transfer, sent)
                            }
                        }
                    }
                    completed = true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to stream ${item.fileName}", e)
                }
                finishTransfer(transfer, completed)

                if (completed) {
                    if (AppPreferences.keepAfterDownload(this@FileShareServerService)) {
                        TransferQueueRepository.markStatus(item.id, QueuedItem.STATUS_SENT)
                    } else {
                        TransferQueueRepository.remove(item.id)
                    }
                    Log.d(TAG, "Sent ${item.fileName} (${item.sizeBytes} bytes)")
                } else {
                    // Let the phone retry the same file.
                    TransferQueueRepository.markStatus(item.id, QueuedItem.STATUS_QUEUED)
                }
            }

            // Save one file uploaded from the PC into Downloads/FileShare.
            post("/api/upload") {
                if (!pcBrowserAllowed()) {
                    call.respondText(pcBrowserClosedText(), status = HttpStatusCode.NotFound)
                    return@post
                }
                if (!authorize(call)) return@post

                val rawName = call.request.queryParameters["name"]
                    ?: call.request.headers["X-File-Name"]
                    ?: "upload"
                val totalBytes = call.request.headers[HttpHeaders.ContentLength]
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?: 0L
                val transfer = ActiveTransfer(
                    name = sanitizeFileName(rawName),
                    outgoing = false,
                    totalBytes = totalBytes
                )
                beginTransfer(transfer)
                val saved = try {
                    val channel = call.receiveChannel()
                    saveUpload(rawName) {
                        ProgressInputStream(channel.toInputStream()) { bytes ->
                            reportTransferProgress(transfer, bytes)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Upload failed", e)
                    null
                }
                finishTransfer(transfer, saved != null)

                if (saved == null) {
                    call.respondText(
                        "Could not save the file on the phone.",
                        status = HttpStatusCode.InternalServerError
                    )
                } else {
                    call.respondText(
                        JSONObject().put("saved", saved).toString(),
                        ContentType.Application.Json
                    )
                }
            }

            // ------------------------------------------------ Wi-Fi phone-to-phone

            // Step 1: the sending phone asks. The user answers here (or "Always accept").
            post("/api/peer/offer") {
                if (!NearbyTransferManager.isAdvertising.value) {
                    call.respondText(
                        "Receiving is off on this phone.",
                        status = HttpStatusCode.Conflict
                    )
                    return@post
                }
                val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                val deviceName = body?.optString("deviceName").orEmpty()
                    .ifBlank { "Nearby phone" }
                    .take(40)
                val count = body?.optInt("fileCount", 1)?.coerceIn(1, 500) ?: 1
                val total = body?.optLong("totalBytes", 0L) ?: 0L
                val id = UUID.randomUUID().toString()
                LanInbox.clearStale()
                AppPreferences.ensureLoaded(this@FileShareServerService)
                val accepted = AppPreferences.nearbyAutoAccept.value ||
                    AppPreferences.isTrustedPeer(this@FileShareServerService, deviceName)
                if (accepted) {
                    LanInbox.decide(id, true)
                    NearbyTransferManager.beginLanReceive(deviceName, count, total)
                } else {
                    LanInbox.propose(
                        LanInbox.Offer(id, deviceName, count, total, System.currentTimeMillis())
                    )
                }
                call.respondText(
                    JSONObject().put("id", id).toString(),
                    ContentType.Application.Json
                )
            }

            // Step 2: the sender polls until the answer is in.
            get("/api/peer/offer/{id}") {
                val id = call.parameters["id"].orEmpty()
                val state = when (LanInbox.decision(id)) {
                    true -> "accepted"
                    false -> "rejected"
                    null -> "pending"
                }
                call.respondText(
                    JSONObject().put("state", state).toString(),
                    ContentType.Application.Json
                )
            }

            // Step 3: one file per request, streamed straight into Downloads/FileShare.
            post("/api/peer/file/{id}") {
                val id = call.parameters["id"].orEmpty()
                if (LanInbox.decision(id) != true) {
                    call.respondText(
                        "This transfer was not accepted.",
                        status = HttpStatusCode.Forbidden
                    )
                    return@post
                }
                val name = sanitizeFileName(
                    call.request.queryParameters["name"] ?: "received-file"
                )
                AppPreferences.ensureLoaded(this@FileShareServerService)
                val expected = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0L
                NearbyTransferManager.markLanReceiveFlowing(name, expected)
                var received = 0L
                var lastReport = 0L
                val saved = try {
                    val result = NearbyFileStore.save(
                        this@FileShareServerService,
                        name,
                        ProgressInputStream(call.receiveChannel().toInputStream()) { bytes ->
                            received = bytes
                            // One state copy per 100 ms is enough for the HUD; the exact
                            // final value is sent below.
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                                lastReport = now
                                NearbyTransferManager.reportLanReceive(bytes)
                            }
                        },
                        AppPreferences.skipIdenticalFiles.value,
                        expectedSize = expected
                    )
                    // Send the exact final value, whatever the throttle did above.
                    NearbyTransferManager.reportLanReceive(received)
                    result
                } catch (e: Exception) {
                    Log.w(TAG, "Wi-Fi upload failed", e)
                    null
                }
                val uri = saved?.uri
                if (uri != null) {
                    NearbyTransferManager.showMessage("Received $name over Wi-Fi")
                    TransferQueueRepository.enqueue(
                        QueuedItem(
                            fileName = name,
                            mimeType = NearbyFileStore.mimeFor(name),
                            sizeBytes = saved.sizeBytes,
                            contentUri = uri,
                            status = QueuedItem.STATUS_RECEIVED
                        )
                    )
                    call.respondText(
                        JSONObject().put("saved", name).toString(),
                        ContentType.Application.Json
                    )
                } else if (saved?.skippedAsDuplicate == true) {
                    call.respondText(
                        JSONObject().put("skipped", saved.duplicateOf ?: name).toString(),
                        ContentType.Application.Json
                    )
                } else {
                    call.respondText(
                        "Could not save the file on the phone.",
                        status = HttpStatusCode.InternalServerError
                    )
                }
            }

            // Step 4: close the offer and settle the animation.
            post("/api/peer/done/{id}") {
                val id = call.parameters["id"].orEmpty()
                val accepted = LanInbox.decision(id) == true
                LanInbox.forget(id)
                if (accepted) NearbyTransferManager.finishLanReceive(true, null)
                call.respondText("done")
            }

            // Clear the whole queue
            post("/api/clear") {
                if (!pcBrowserAllowed()) {
                    call.respondText(pcBrowserClosedText(), status = HttpStatusCode.NotFound)
                    return@post
                }
                if (!authorize(call)) return@post
                TransferQueueRepository.clear()
                call.respondText("Queue cleared")
            }
        }
    }

    /**
     * The PC page is only served while the USB rule allows it. Phone-to-phone endpoints
     * stay available, because they need no PC.
     */
    private fun pcBrowserAllowed(): Boolean {
        AppPreferences.ensureLoaded(this)
        if (!AppPreferences.usbOnlyServer.value) return true
        return UsbLink.isConnected(this)
    }

    private fun pcBrowserClosedText(): String =
        "Connect the USB cable to use the PC page, or turn off " +
            "\"Only when USB is connected\" in FileShare Settings."

    /**
     * Validates the PIN, applies escalating lockouts for repeated wrong guesses and
     * writes the error response itself. Returns true when the request may continue.
     */
    private suspend fun authorize(call: ApplicationCall): Boolean {
        val client = try {
            call.request.origin.remoteHost
        } catch (e: Exception) {
            "unknown"
        }
        // Only a PIN that was actually sent counts as an attempt. A pasted PIN may carry
        // a space, so the value is trimmed before the comparison.
        val rawPin = call.request.queryParameters["pin"] ?: call.request.headers["X-Pin"]
        val pin = rawPin?.trim()
        val expected = TransferQueueRepository.sessionPin.value
        if (!pin.isNullOrEmpty() && pin == expected) {
            val state = failedAttempts.getOrPut(client) { AttemptState() }
            synchronized(state) {
                state.failures = 0
                state.blockedUntil = 0L
            }
            return true
        }

        val now = System.currentTimeMillis()
        val state = failedAttempts.getOrPut(client) { AttemptState() }

        // A correct PIN always works, even during a lockout. The lockout only slows
        // guessing; it must never lock the owner out of their own phone.
        if (pin.isNullOrEmpty()) {
            // No PIN was sent, so this is not a guess. Answer without counting it, or a
            // stray request could lock the PC out before the user types anything.
            call.respond(HttpStatusCode.Unauthorized)
            return false
        }

        val blockedFor = synchronized(state) {
            if (state.blockedUntil > now) state.blockedUntil - now else 0L
        }
        if (blockedFor > 0) {
            val seconds = (blockedFor / 1000 + 1).toInt()
            call.response.header(HttpHeaders.RetryAfter, seconds.toString())
            call.respondText(
                "Too many wrong PIN attempts. Try again in $seconds s.",
                status = HttpStatusCode.TooManyRequests
            )
            return false
        }

        synchronized(state) {
            state.failures++
            if (state.failures >= MAX_FAILED_ATTEMPTS) {
                val over = state.failures - MAX_FAILED_ATTEMPTS
                val lockout = (BASE_LOCKOUT_MS * (1L shl over.coerceIn(0, 4)))
                    .coerceAtMost(MAX_LOCKOUT_MS)
                state.blockedUntil = now + lockout
            }
        }
        // Keep the table small: drop clients that are not locked and have no strikes.
        if (failedAttempts.size > 128) {
            failedAttempts.keys
                .filter { key ->
                    key != client && failedAttempts[key]?.let {
                        it.failures == 0 && it.blockedUntil <= now
                    } == true
                }
                .forEach { key -> failedAttempts.remove(key) }
        }
        call.respond(HttpStatusCode.Unauthorized)
        return false
    }

    private fun buildIconPng(): ByteArray {
        val size = 180
        val bitmap = android.graphics.Bitmap.createBitmap(
            size,
            size,
            android.graphics.Bitmap.Config.ARGB_8888
        )
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(0xFF090C10.toInt())
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF38BDF8.toInt()
        val inset = size * 0.2f
        canvas.drawRoundRect(
            inset,
            inset,
            size - inset,
            size - inset,
            size * 0.14f,
            size * 0.14f,
            paint
        )
        paint.color = 0xFF04121C.toInt()
        val cx = size / 2f
        canvas.drawRect(cx - 7f, inset + 16f, cx + 7f, size - inset - 40f, paint)
        val arrow = android.graphics.Path().apply {
            moveTo(cx - 28f, size - inset - 46f)
            lineTo(cx + 28f, size - inset - 46f)
            lineTo(cx, size - inset - 14f)
            close()
        }
        canvas.drawPath(arrow, paint)
        val out = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun humanSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000L -> "%.0f KB".format(bytes / 1_000.0)
        else -> "$bytes B"
    }

    /** Minimal JSON encoder so we do not need a serialization plugin. */
    private fun jsonFor(items: List<QueuedItem>): String {
        fun escape(value: String): String = buildString {
            for (ch in value) {
                when {
                    ch == '\\' -> append("\\\\")
                    ch == '"' -> append("\\\"")
                    ch == '\n' -> append("\\n")
                    ch == '\r' -> append("\\r")
                    ch == '\t' -> append("\\t")
                    ch < ' ' -> {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    }

                    else -> append(ch)
                }
            }
        }
        val entries = items.joinToString(",") { item ->
            "{" +
                "\"id\":\"${escape(item.id)}\"," +
                "\"fileName\":\"${escape(item.fileName)}\"," +
                "\"mimeType\":\"${escape(item.mimeType)}\"," +
                "\"sizeBytes\":${item.sizeBytes}," +
                "\"status\":\"${escape(item.status)}\"" +
                "}"
        }
        return "{\"count\":${items.size},\"items\":[$entries]}"
    }

    private fun headerSafeName(name: String): String =
        name.replace("\"", "_").replace("\r", " ").replace("\n", " ").ifBlank { "file" }

    /**
     * Writes an uploaded stream to Downloads/FileShare (Android 10+) or to the app's
     * external download folder on older releases, where writing public Downloads needs
     * a storage permission.
     */
    private fun saveUpload(rawName: String, open: () -> InputStream): String? {
        val name = sanitizeFileName(rawName)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, guessMimeType(name))
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/FileShare"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                val written = try {
                    contentResolver.openOutputStream(uri)?.use { output ->
                        open().use { input -> input.copyTo(output, BUFFER_SIZE) }
                    } != null
                } catch (e: Exception) {
                    Log.e(TAG, "Could not write $name", e)
                    false
                }
                if (!written) {
                    contentResolver.delete(uri, null, null)
                    return null
                }
                contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null
                )
                name
            } else {
                val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                val target = uniqueFile(dir, name)
                target.outputStream().use { output ->
                    open().use { input -> input.copyTo(output, BUFFER_SIZE) }
                }
                target.absolutePath
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not save upload $name", e)
            null
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\r\\n\\t\"\\\\:*?<>|]"), "_")
            .trim()
        val safe = cleaned.ifBlank { "upload" }
        if (safe.length <= 120) return safe
        val dot = safe.lastIndexOf('.')
        val ext = if (dot in 1 until safe.length - 1) safe.substring(dot) else ""
        return safe.substring(0, (120 - ext.length).coerceAtLeast(1)) + ext
    }

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    /** Counts bytes as the upload is saved so the notification can show progress. */
    private class ProgressInputStream(
        input: InputStream,
        private val onBytes: (Long) -> Unit
    ) : FilterInputStream(input) {
        private var total = 0L

        override fun read(): Int {
            val byte = super.read()
            if (byte >= 0) {
                total++
                onBytes(total)
            }
            return byte
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) {
                total += read
                onBytes(total)
            }
            return read
        }
    }

    private fun loadAsset(name: String): String? = try {
        assets.open(name).bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        Log.e(TAG, "Could not load asset $name", e)
        null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FileShare Server",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows the file sharing server address and PIN"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FileShareServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.example.fileshare.R.drawable.ic_stat_fileshare)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop server",
                stopIntent
            )

        val transfer = activeTransfer
        if (transfer != null) {
            val percent = if (transfer.totalBytes > 0L) {
                ((transfer.bytes * 100L) / transfer.totalBytes).toInt().coerceIn(0, 100)
            } else {
                0
            }
            val title = when {
                transfer.failed -> "Transfer failed"
                transfer.completed ->
                    if (transfer.outgoing) "File sent to PC" else "File received from PC"

                transfer.outgoing -> "Sending to PC"
                else -> "Receiving from PC"
            }
            val text = when {
                transfer.failed -> "${transfer.name} · tap to open FileShare"
                transfer.completed ->
                    if (transfer.outgoing) {
                        "${transfer.name} · saved on your PC"
                    } else {
                        "${transfer.name} · saved to Downloads/FileShare"
                    }

                transfer.totalBytes > 0L ->
                    "${transfer.name} · $percent% · " +
                        "${humanSize(transfer.bytes)} of ${humanSize(transfer.totalBytes)}"

                else -> "${transfer.name} · ${humanSize(transfer.bytes)}"
            }
            builder
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$title\n$text"))

            when {
                transfer.failed -> builder.setProgress(0, 0, false)
                transfer.completed -> builder.setProgress(100, 100, false)
                transfer.totalBytes <= 0L -> builder.setProgress(0, 0, true)
                else -> builder.setProgress(100, percent, false)
            }
        } else {
            val pin = TransferQueueRepository.sessionPin.value
            val ip = NetworkMonitor(this).currentStatus().ipAddress
            val url = ip?.let { "http://$it:$PORT" }
            val title = url ?: "FileShare is waiting for a network"
            val text = if (url != null) {
                "PIN $pin  •  open this link on your PC"
            } else {
                "Connect to Wi-Fi or USB tethering"
            }
            builder
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$title\n$text"))
                .setProgress(0, 0, false)
        }

        return builder.build()
    }

    override fun onDestroy() {
        try {
            stopServerAction?.invoke()
        } catch (_: Exception) {
        }
        stopServerAction = null
        notificationJob?.cancel()
        notificationJob = null
        stopObservingNetwork()
        activeTransfer = null
        serviceScope.cancel()
        TransferQueueRepository.setServerRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
