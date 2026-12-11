package com.example.fileshare

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.example.fileshare.nearby.NearbyTransferManager
import com.example.fileshare.network.UsbLink
import com.example.fileshare.prefs.AppPreferences
import com.example.fileshare.repository.TransferQueueRepository
import com.example.fileshare.transfer.DirectionalTransferOverlay
import com.example.fileshare.ui.QueuedItemsScreen
import com.example.fileshare.ui.theme.FileShareTheme
import com.example.fileshare.ui.theme.LocalGroupedColors
import com.example.fileshare.viewmodel.QueueViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: QueueViewModel by viewModels()

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /**
     * The PC server is only useful while a cable is in. Plugging in starts it, pulling
     * the cable stops it, so the app no longer serves a port on every launch.
     */
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val incoming = intent ?: return
            when (incoming.action) {
                UsbLink.ACTION_USB_STATE -> {
                    viewModel.onUsbStateChanged(
                        this@MainActivity,
                        UsbLink.isConnected(this@MainActivity)
                    )
                }

                // A charger sends these too, so re-read the sticky USB state after a
                // short pause instead of trusting "power connected" alone.
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED ->
                    window.decorView.postDelayed({
                        viewModel.onUsbStateChanged(
                            this@MainActivity,
                            UsbLink.isConnected(this@MainActivity)
                        )
                    }, 900L)
            }
        }
    }

    private var usbReceiverRegistered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        AppPreferences.ensureLoaded(this)
        // Restores the persisted queue and re-grants access to the shared URIs.
        TransferQueueRepository.init(this)

        requestNotificationPermissionIfNeeded()
        viewModel.startNetworkMonitoring(this)
        registerUsbReceiver()

        // Start the embedded server on a fresh launch so the PC can connect without
        // an extra tap. Skipped after rotation/restore, and when the user turned
        // auto-start off.
        if (savedInstanceState == null) {
            handleShareIntent(intent)
            // Consume the share intent: Android re-delivers the original intent after a
            // configuration change, which would enqueue the same files again.
            setIntent(Intent(this, MainActivity::class.java))
            viewModel.startServerForLaunch(this)
        }

        setContent {
            val forceDark by AppPreferences.forceDark.collectAsState()
            val dark = forceDark || isSystemInDarkTheme()
            ApplyAppearance(dark = dark)
            FileShareTheme(darkTheme = dark) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = LocalGroupedColors.current.page
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        QueuedItemsScreen(viewModel = viewModel)
                        // Drawn above every tab so the share animation is never clipped.
                        DirectionalTransferOverlay()
                    }
                }
            }
        }
    }

    /**
     * Keeps the window and the status/navigation bar icons on the same side as the app's
     * palette. Without this, "Dark theme" on a light phone gives white icons on white.
     */
    @Composable
    private fun ApplyAppearance(dark: Boolean) {
        val activity = LocalContext.current as? ComponentActivity ?: return
        LaunchedEffect(dark) {
            val page = if (dark) 0xFF090C10.toInt() else 0xFFF4F8FB.toInt()
            activity.window.setBackgroundDrawable(ColorDrawable(page))
            val controller = WindowCompat.getInsetsController(
                activity.window,
                activity.window.decorView
            )
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    override fun onStart() {
        super.onStart()
        NearbyTransferManager.setAppVisible(true)
    }

    override fun onStop() {
        NearbyTransferManager.setAppVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
        // A singleTop activity receives later shares here; consume the intent so a
        // process/activity recreation cannot replay the same files.
        setIntent(Intent(this, MainActivity::class.java))
    }

    private fun registerUsbReceiver() {
        if (usbReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbLink.ACTION_USB_STATE)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(usbReceiver, filter)
            }
            usbReceiverRegistered = true
        } catch (e: Exception) {
            usbReceiverRegistered = false
        }
    }

    override fun onDestroy() {
        if (usbReceiverRegistered) {
            runCatching { unregisterReceiver(usbReceiver) }
            usbReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Extracts shared files or text from ACTION_SEND and queues them. */
    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    viewModel.enqueue(this, uri, intent.type)
                } else {
                    // Text shared from another app becomes a small .txt file, so it can
                    // travel the same way as every other item.
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    if (!text.isNullOrBlank()) viewModel.enqueueText(this, text)
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val uris: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                uris?.forEach { uri ->
                    viewModel.enqueue(this, uri, intent.type)
                }
            }
        }
    }
}
