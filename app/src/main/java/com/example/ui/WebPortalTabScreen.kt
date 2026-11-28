package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.CloudSyncStatus
import com.example.model.JobSource
import com.example.model.JobType
import com.example.model.PrinterConfig
import com.example.model.UiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebPortalTabScreen(
    configState: UiState<PrinterConfig>,
    cloudSyncStatus: CloudSyncStatus,
    lanServerRunning: Boolean,
    lanPortalUrl: String,
    onSaveCloudConfig: (PrinterConfig) -> Unit,
    onSyncCloudNow: () -> Unit,
    onToggleLanServer: (Boolean) -> Unit,
    onSendPortalJob: (title: String, content: String, type: JobType, copies: Long, qr: String?) -> Unit,
    onNavigateBack: () -> Unit
) {
    BackHandler(onBack = onNavigateBack)

    val context = LocalContext.current
    val loadedConfig = (configState as? UiState.Success)?.data

    var cloudPollEnabled by remember { mutableStateOf(false) }
    var cloudEndpointUrl by remember { mutableStateOf(PrinterConfig.DEFAULT_PIZZORTO_ENDPOINT) }
    var cloudAckUrl by remember { mutableStateOf("") }
    var cloudApiKey by remember { mutableStateOf("") }
    var pollIntervalSec by remember { mutableLongStateOf(10L) }

    LaunchedEffect(loadedConfig) {
        if (loadedConfig != null) {
            cloudPollEnabled = loadedConfig.cloudPollEnabled
            cloudEndpointUrl = loadedConfig.cloudEndpointUrl
            cloudAckUrl = loadedConfig.cloudAckUrl
            cloudApiKey = loadedConfig.cloudApiKey
            pollIntervalSec = loadedConfig.cloudPollIntervalSec
        }
    }

    var simTitle by remember { mutableStateOf("Consuntivo Laboratorio Pizz'Orto") }
    var simType by remember { mutableStateOf(JobType.TEXT) }
    var simContent by remember {
        mutableStateOf(
            "CONSUNTIVO PRODUZIONE LABORATORIO\n" +
                "Ritiro 30 novembre 2026\n" +
                "Ambito: Tutte le Sedi (Cesate · Garbagnate · Arese)\n" +
                "Stato: Finestra cuscinetto 18:00–19:00\n" +
                "Totale ordini confermati: 0 | Pezzi totali: 0\n" +
                "------------------------------------------------\n" +
                "[Punto Pizz'Orto Cesate — 0 ordini / 0 pz]\n" +
                "  • Nessun articolo\n" +
                "[Pizz'Orto Garbagnate — 0 ordini / 0 pz]\n" +
                "  • Nessun articolo\n" +
                "[Pizz'Orto Arese — 0 ordini / 0 pz]\n" +
                "  • Nessun articolo"
        )
    }
    var simQr by remember { mutableStateOf("") }

    val curlSnippet = remember(lanPortalUrl) {
        """curl -X POST $lanPortalUrl/api/print \
  -H "Content-Type: application/json" \
  -d '{"title":"Consuntivo Pizz'\''Orto","jobType":"text","content":"CONSUNTIVO...\nTotale ordini: 3"}'"""
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Remote Cloud E-Commerce Polling Bridge (Pizz'Orto -> CITAQ H10-3)
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudSync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Collegamento Cloud Pizz'Orto",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Polling HTTPS automatico per Android 5.1+",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = cloudPollEnabled,
                            onCheckedChange = { cloudPollEnabled = it },
                            modifier = Modifier.testTag("cloud_poll_switch")
                        )
                    }

                    OutlinedTextField(
                        value = cloudEndpointUrl,
                        onValueChange = { cloudEndpointUrl = it },
                        label = { Text("URL Endpoint Coda Stampe (GET)") },
                        placeholder = { Text(PrinterConfig.DEFAULT_PIZZORTO_ENDPOINT) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = cloudAckUrl,
                        onValueChange = { cloudAckUrl = it },
                        label = { Text("URL Conferma Stampa ACK (opzionale)") },
                        placeholder = { Text("Default: <endpoint>/ack") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = cloudApiKey,
                        onValueChange = { cloudApiKey = it },
                        label = { Text("Chiave Segreta X-POS-Key / Bearer") },
                        placeholder = { Text("Token condiviso con il sito Pizz'Orto") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = "Frequenza controllo ordini dal Cloud:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PrinterConfig.POLL_INTERVALS_SEC.forEach { sec ->
                            FilterChip(
                                selected = pollIntervalSec == sec,
                                onClick = { pollIntervalSec = sec },
                                label = { Text("${sec}s") }
                            )
                        }
                    }

                    Surface(
                        color = if (cloudSyncStatus.isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = cloudSyncStatus.lastMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (cloudSyncStatus.isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                val base = loadedConfig ?: PrinterConfig()
                                onSaveCloudConfig(
                                    base.copy(
                                        cloudPollEnabled = cloudPollEnabled,
                                        cloudEndpointUrl = cloudEndpointUrl.trim(),
                                        cloudAckUrl = cloudAckUrl.trim(),
                                        cloudApiKey = cloudApiKey.trim(),
                                        cloudPollIntervalSec = pollIntervalSec
                                    )
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_cloud_config_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Salva Cloud")
                        }
                        OutlinedButton(
                            onClick = onSyncCloudNow,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("sync_cloud_now_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Controlla ora")
                        }
                    }
                }
            }
        }

        // 2. LAN Web Portal & Webhook Server
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Column {
                                Text(
                                    text = "Portale Web Locale (LAN)",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Server HTTP & Webhook JSON su porta 8088",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = lanServerRunning,
                            onCheckedChange = onToggleLanServer,
                            modifier = Modifier.testTag("lan_server_switch")
                        )
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (lanServerRunning) "Apri dal Browser in rete locale:" else "URL Portale LAN (spento):",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = lanPortalUrl,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = {
                                    copyToClipboard(context, "URL Portale LAN", lanPortalUrl)
                                },
                                modifier = Modifier.testTag("copy_lan_url_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = "Copia URL Portale LAN"
                                )
                            }
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "API Webhook POST /api/print",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(
                                    onClick = {
                                        copyToClipboard(context, "Webhook cURL", curlSnippet)
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copia comando cURL",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = curlSnippet,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 3. Built-in Pizz'Orto Consuntivo Simulator
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Simulatore Consuntivo Pizz'Orto",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Prova subito l'impaginazione su rotolo da 80 mm di un consuntivo laboratorio.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = simTitle,
                        onValueChange = { simTitle = it },
                        label = { Text("Titolo Stampa") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(JobType.TEXT, JobType.RECEIPT, JobType.KITCHEN_ORDER).forEach { type ->
                            FilterChip(
                                selected = simType == type,
                                onClick = { simType = type },
                                label = { Text(type.label) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = simContent,
                        onValueChange = { simContent = it },
                        label = { Text("Contenuto 80mm") },
                        minLines = 5,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = simQr,
                        onValueChange = { simQr = it },
                        label = { Text("URL / Codice QR (opzionale)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            onSendPortalJob(
                                simTitle.ifBlank { JobSource.WEB_PORTAL.label },
                                simContent.ifBlank { "Consuntivo Pizz'Orto" },
                                simType,
                                1L,
                                simQr.takeIf { it.isNotBlank() }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("simulate_web_portal_print_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Stampa Consuntivo 80mm")
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copiato negli appunti", Toast.LENGTH_SHORT).show()
}
