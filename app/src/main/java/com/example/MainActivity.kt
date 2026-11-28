package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.PrintRepository
import com.example.model.JobSource
import com.example.ui.HardwareTabScreen
import com.example.ui.QueueTabScreen
import com.example.ui.ThermalReceiptPreviewDialog
import com.example.ui.WebPortalTabScreen
import com.example.ui.theme.CitaqPrintTheme
import com.example.viewmodel.PrintDashboardViewModel

private enum class PosTab(
    val titleRes: Int,
    val tag: String
) {
    QUEUE(R.string.tab_queue, "tab_queue"),
    PORTAL(R.string.tab_portal, "tab_portal"),
    HARDWARE(R.string.tab_hardware, "tab_hardware")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CitaqPrintTheme {
                MainPosWorkspace()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainPosWorkspace() {
    val viewModel: PrintDashboardViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                PrintDashboardViewModel(
                    repository = PrintRepository(app),
                    appContext = app
                )
            }
        }
    )

    val configState by viewModel.printerConfigState.collectAsStateWithLifecycle()
    val jobsState by viewModel.jobsState.collectAsStateWithLifecycle()
    val serialPorts by viewModel.serialPorts.collectAsStateWithLifecycle()
    val usbDevices by viewModel.usbDevices.collectAsStateWithLifecycle()
    val lanServerRunning by viewModel.lanServerRunning.collectAsStateWithLifecycle()
    val lanPortalUrl by viewModel.lanPortalUrl.collectAsStateWithLifecycle()
    val cloudSyncStatus by viewModel.cloudSyncStatus.collectAsStateWithLifecycle()
    val foregroundServiceRunning by viewModel.foregroundServiceRunning.collectAsStateWithLifecycle()
    val lastExecution by viewModel.lastExecution.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val previewReceipt by viewModel.previewReceipt.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(PosTab.QUEUE) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.pos_device_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.syncCloudNow() },
                            modifier = Modifier.testTag("top_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Sync,
                                contentDescription = "Sincronizza coda Cloud"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        PosTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = { TabIcon(tab, selected) },
                                label = { Text(stringResource(tab.titleRes)) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        PosTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = { TabIcon(tab, selected) },
                                label = { Text(stringResource(tab.titleRes)) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (currentTab) {
                        PosTab.QUEUE -> QueueTabScreen(
                            configState = configState,
                            jobsState = jobsState,
                            foregroundServiceRunning = foregroundServiceRunning,
                            lastExecution = lastExecution,
                            onToggleAutoPrint = { cfg, enabled ->
                                viewModel.savePrinterConfig(cfg.copy(autoPrintEnabled = enabled))
                            },
                            onToggleForegroundService = { enabled ->
                                viewModel.toggleForegroundService(enabled)
                            },
                            onSendDiagnosticTest = {
                                viewModel.sendDiagnosticTestPrint()
                            },
                            onCreateJob = { title, content, type, copies, qr ->
                                viewModel.enqueuePrintJob(
                                    title = title,
                                    content = content,
                                    jobType = type,
                                    source = JobSource.POS_LOCAL,
                                    copies = copies,
                                    qrPayload = qr
                                )
                            },
                            onPrintOrRetry = { job ->
                                viewModel.printNowManually(job)
                            },
                            onPreviewJob = { job ->
                                viewModel.openReceiptPreview(job)
                            },
                            onDeleteJob = { jobId ->
                                viewModel.deleteJob(jobId)
                            }
                        )

                        PosTab.PORTAL -> WebPortalTabScreen(
                            configState = configState,
                            cloudSyncStatus = cloudSyncStatus,
                            lanServerRunning = lanServerRunning,
                            lanPortalUrl = lanPortalUrl,
                            onSaveCloudConfig = { updated ->
                                viewModel.savePrinterConfig(updated)
                            },
                            onSyncCloudNow = {
                                viewModel.syncCloudNow()
                            },
                            onToggleLanServer = { enable ->
                                viewModel.toggleLanPortalServer(enable)
                            },
                            onSendPortalJob = { title, content, type, copies, qr ->
                                viewModel.enqueuePrintJob(
                                    title = title,
                                    content = content,
                                    jobType = type,
                                    source = JobSource.WEB_PORTAL,
                                    copies = copies,
                                    qrPayload = qr
                                )
                            },
                            onNavigateBack = { currentTab = PosTab.QUEUE }
                        )

                        PosTab.HARDWARE -> HardwareTabScreen(
                            configState = configState,
                            serialPorts = serialPorts,
                            usbDevices = usbDevices,
                            onScanInterfaces = { viewModel.scanHardwareInterfaces() },
                            onSaveConfig = { updated -> viewModel.savePrinterConfig(updated) },
                            onNavigateBack = { currentTab = PosTab.QUEUE }
                        )
                    }
                }
            }
        }
    }

    val previewPair = previewReceipt
    if (previewPair != null) {
        ThermalReceiptPreviewDialog(
            job = previewPair.first,
            formattedText = previewPair.second,
            onDismiss = { viewModel.closeReceiptPreview() },
            onReprint = { viewModel.printNowManually(previewPair.first) }
        )
    }
}

@Composable
private fun TabIcon(tab: PosTab, selected: Boolean) {
    val icon = when (tab) {
        PosTab.QUEUE -> if (selected) Icons.Filled.CloudQueue else Icons.Outlined.CloudQueue
        PosTab.PORTAL -> if (selected) Icons.Filled.Language else Icons.Outlined.Language
        PosTab.HARDWARE -> if (selected) Icons.Filled.Print else Icons.Outlined.Print
    }
    Icon(
        imageVector = icon,
        contentDescription = stringResource(tab.titleRes)
    )
}
