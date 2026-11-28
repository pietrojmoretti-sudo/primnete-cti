package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.model.JobSource
import com.example.model.JobStatus
import com.example.model.JobType
import com.example.model.PrintExecutionResult
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import com.example.model.UiState
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun QueueTabScreen(
    configState: UiState<PrinterConfig>,
    jobsState: UiState<List<PrintJob>>,
    foregroundServiceRunning: Boolean,
    lastExecution: PrintExecutionResult?,
    onToggleAutoPrint: (PrinterConfig, Boolean) -> Unit,
    onToggleForegroundService: (Boolean) -> Unit,
    onSendDiagnosticTest: () -> Unit,
    onCreateJob: (title: String, content: String, type: JobType, copies: Long, qr: String?) -> Unit,
    onPrintOrRetry: (PrintJob) -> Unit,
    onPreviewJob: (PrintJob) -> Unit,
    onDeleteJob: (String) -> Unit
) {
    val context = LocalContext.current
    var showNewJobDialog by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleForegroundService(true)
        } else {
            onToggleForegroundService(true)
        }
    }

    val config = (configState as? UiState.Success)?.data
    val jobs = (jobsState as? UiState.Success)?.data.orEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            TelemetryHeaderCard(
                config = config,
                foregroundServiceRunning = foregroundServiceRunning,
                pendingCount = jobs.count { it.resolvedStatus == JobStatus.PENDING },
                printedCount = jobs.count { it.resolvedStatus == JobStatus.PRINTED },
                onToggleAutoPrint = { enabled ->
                    if (config != null) onToggleAutoPrint(config, enabled)
                },
                onToggleService = { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!hasPerm) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            onToggleForegroundService(true)
                        }
                    } else {
                        onToggleForegroundService(enabled)
                    }
                },
                onSendDiagnosticTest = onSendDiagnosticTest,
                onOpenNewJobDialog = { showNewJobDialog = true }
            )
        }

        if (lastExecution != null) {
            item {
                LastExecutionBanner(lastExecution = lastExecution)
            }
        }

        when (jobsState) {
            is UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            is UiState.Error -> {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = "Errore coda",
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = jobsState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            is UiState.Success -> {
                if (jobs.isEmpty()) {
                    item {
                        EmptyQueueCard(
                            onSendTest = onSendDiagnosticTest,
                            onCreateNew = { showNewJobDialog = true }
                        )
                    }
                } else {
                    item {
                        Text(
                            text = "Coda & Storico Stampe (${jobs.size})",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    items(items = jobs, key = { it.id.ifBlank { it.title + it.hashCode() } }) { job ->
                        PrintJobCard(
                            job = job,
                            onPrintOrRetry = { onPrintOrRetry(job) },
                            onPreview = { onPreviewJob(job) },
                            onDelete = { onDeleteJob(job.id) }
                        )
                    }
                }
            }
        }
    }

    if (showNewJobDialog) {
        NewPrintJobDialog(
            onDismiss = { showNewJobDialog = false },
            onSubmit = { title, content, type, copies, qr ->
                onCreateJob(title, content, type, copies, qr)
                showNewJobDialog = false
            }
        )
    }
}

@Composable
private fun TelemetryHeaderCard(
    config: PrinterConfig?,
    foregroundServiceRunning: Boolean,
    pendingCount: Int,
    printedCount: Int,
    onToggleAutoPrint: (Boolean) -> Unit,
    onToggleService: (Boolean) -> Unit,
    onSendDiagnosticTest: () -> Unit,
    onOpenNewJobDialog: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiary)
                        )
                        Text(
                            text = config?.deviceName ?: "CITAQ H10-3 POS",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (config != null) {
                            "${config.resolvedTransport.label} • ${config.serialPort} @ ${config.baudRate} bps • ${config.paperWidthMm}mm"
                        } else {
                            "Caricamento configurazione CITAQ H10-3..."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "$printedCount",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = if (pendingCount > 0) "$pendingCount in coda" else "Stampate",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Stampa Automatica Cloud",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Stampa all'istante ogni ordine ricevuto dal portale web",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = config?.autoPrintEnabled ?: true,
                    onCheckedChange = onToggleAutoPrint,
                    enabled = config != null,
                    modifier = Modifier.testTag("auto_print_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Servizio Background POS (H24)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Mantiene attivo il bridge seriale anche con app ridotta a icona",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = foregroundServiceRunning,
                    onCheckedChange = onToggleService,
                    modifier = Modifier.testTag("foreground_service_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onSendDiagnosticTest,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("test_print_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Print,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test 80mm")
                }
                Button(
                    onClick = onOpenNewJobDialog,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("new_print_job_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Nuova Stampa")
                }
            }
        }
    }
}

@Composable
private fun LastExecutionBanner(lastExecution: PrintExecutionResult) {
    val container = if (lastExecution.success) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (lastExecution.success) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    AnimatedVisibility(visible = true) {
        Surface(
            color = container,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (lastExecution.success) Icons.Filled.CloudDone else Icons.Filled.ErrorOutline,
                    contentDescription = "Esito ultima stampa",
                    tint = contentColor
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = lastExecution.transportLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = contentColor
                    )
                    Text(
                        text = lastExecution.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyQueueCard(
    onSendTest: () -> Unit,
    onCreateNew: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = "Nessuna stampa in coda",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Invia un ordine dal Portale Web oppure esegui una stampa di test 80mm per verificare il collegamento.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onSendTest,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Stampa Test")
                }
                Button(
                    onClick = onCreateNew,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Crea Ricevuta")
                }
            }
        }
    }
}

@Composable
private fun PrintJobCard(
    job: PrintJob,
    onPrintOrRetry: () -> Unit,
    onPreview: () -> Unit,
    onDelete: () -> Unit
) {
    val status = job.resolvedStatus
    val (badgeBg, badgeFg) = when (status) {
        JobStatus.PRINTED -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        JobStatus.PENDING -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        JobStatus.PRINTING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        JobStatus.FAILED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    val dateLabel = remember(job.createdAtMillis) {
        SimpleDateFormat("dd/MM HH:mm:ss", Locale.ITALY).format(java.util.Date(job.createdAtMillis))
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("print_job_card_${job.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${job.resolvedSource.label} • ${job.resolvedType.label} • $dateLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = badgeBg,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = job.content,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            if (!job.errorMessage.isNullOrBlank() && status == JobStatus.FAILED) {
                Text(
                    text = job.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPreview,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("preview_job_${job.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("80mm")
                    }

                    Button(
                        onClick = onPrintOrRetry,
                        enabled = status != JobStatus.PRINTING,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("action_job_${job.id}")
                    ) {
                        Icon(
                            imageVector = if (status == JobStatus.FAILED) Icons.Filled.Refresh else Icons.Filled.Print,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when (status) {
                                JobStatus.FAILED -> "Riprova"
                                JobStatus.PRINTED -> "Ristampa"
                                JobStatus.PENDING -> "Stampa Ora"
                                JobStatus.PRINTING -> "In corso"
                            }
                        )
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_job_${job.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Elimina stampa",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun NewPrintJobDialog(
    onDismiss: () -> Unit,
    onSubmit: (title: String, content: String, type: JobType, copies: Long, qr: String?) -> Unit
) {
    var title by remember { mutableStateOf("Ordine Banco #204") }
    var content by remember {
        mutableStateOf(
            "2x Caffè Macchiato                  3.00 EUR\n" +
                "1x Club Sandwich                    9.50 EUR\n" +
                "------------------------------------------------\n" +
                "TOTALE                             12.50 EUR"
        )
    }
    var selectedType by remember { mutableStateOf(JobType.RECEIPT) }
    var copiesText by remember { mutableStateOf("1") }
    var qrPayload by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuovo Ordine di Stampa 80mm") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Titolo / Numero Ordine") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(JobType.RECEIPT, JobType.KITCHEN_ORDER, JobType.TEXT).forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { selectedType = type },
                            label = { Text(type.label.substringBefore(" ")) }
                        )
                    }
                }
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Contenuto (48 col)") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = copiesText,
                        onValueChange = { copiesText = it.filter { ch -> ch.isDigit() }.take(1) },
                        label = { Text("Copie (1-5)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.35f)
                    )
                    OutlinedTextField(
                        value = qrPayload,
                        onValueChange = { qrPayload = it },
                        label = { Text("QR Code (opz.)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.65f)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val copies = copiesText.toLongOrNull()?.coerceIn(1L, 5L) ?: 1L
                    onSubmit(
                        title.ifBlank { "Stampa POS" },
                        content.ifBlank { "Stampa vuota" },
                        selectedType,
                        copies,
                        qrPayload.takeIf { it.isNotBlank() }
                    )
                },
                modifier = Modifier.testTag("confirm_new_job_button")
            ) {
                Text("Invia Stampa")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        }
    )
}
