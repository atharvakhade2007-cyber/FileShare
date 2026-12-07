package com.example.fileshare

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.fileshare.nearby.NearbyTransferManager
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

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        AppPreferences.ensureLoaded(this)
        // Restores the persisted queue and re-grants access to the shared URIs.
        TransferQueueRepository.init(this)

        requestNotificationPermissionIfNeeded()
        viewModel.startNetworkMonitoring(this)

        // Start the embedded server on a fresh launch so the PC can connect without
        // an extra tap. Skipped after rotation/restore, and when the user turned
        // auto-start off.
        if (savedInstanceState == null) {
            handleShareIntent(intent)
            // Consume the share intent: Android re-delivers the original intent after a
            // configuration change, which would enqueue the same files again.
            setIntent(Intent(this, MainActivity::class.java))
            viewModel.startServerIfAutoStart(this)
        }

        setContent {
            FileShareTheme {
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

    /** Extracts shared files from ACTION_SEND / ACTION_SEND_MULTIPLE and queues them. */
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
