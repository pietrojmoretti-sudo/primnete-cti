package com.example.ui

import android.hardware.usb.UsbDevice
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
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.PrinterConfig
import com.example.model.SerialPortProbe
import com.example.model.TransportType
import com.example.model.UiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HardwareTabScreen(
    configState: UiState<PrinterConfig>,
    serialPorts: List<SerialPortProbe>,
    usbDevices: List<UsbDevice>,
    onScanInterfaces: () -> Unit,
    onSaveConfig: (PrinterConfig) -> Unit,
    onNavigateBack: () -> Unit
) {
    BackHandler(onBack = onNavigateBack)

    val loadedConfig = (configState as? UiState.Success)?.data

    var deviceName by remember { mutableStateOf("CITAQ H10-3 Banco") }
    var transportType by remember { mutableStateOf(TransportType.SERIAL) }
    var serialPort by remember { mutableStateOf("/dev/ttyS1") }
    var baudRate by remember { mutableLongStateOf(115200L) }
    var tcpHost by remember { mutableStateOf("192.168.1.50") }
    var tcpPortText by remember { mutableStateOf("9100") }
    var paperWidthMm by remember { mutableLongStateOf(80L) }
    var autoPrintEnabled by remember { mutableStateOf(true) }
    var cutPaperDefault by remember { mutableStateOf(true) }
    var openDrawer by remember { mutableStateOf(false) }
    var headerText by remember { mutableStateOf("CITAQ H10-3 POS") }
    var footerText by remember { mutableStateOf("Grazie per la visita!") }

    LaunchedEffect(loadedConfig) {
        if (loadedConfig != null) {
            deviceName = loadedConfig.deviceName
            transportType = loadedConfig.resolvedTransport
            serialPort = loadedConfig.serialPort
            baudRate = loadedConfig.baudRate
            tcpHost = loadedConfig.tcpHost
            tcpPortText = loadedConfig.tcpPort.toString()
            paperWidthMm = loadedConfig.paperWidthMm
            autoPrintEnabled = loadedConfig.autoPrintEnabled
            cutPaperDefault = loadedConfig.cutPaperDefault
            openDrawer = loadedConfig.openDrawerOnReceipt
            headerText = loadedConfig.headerText
            footerText = loadedConfig.footerText
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (configState is UiState.Loading) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                }
            }
        }

        // Hardware Identity & Transport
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
                        text = "Configurazione CITAQ H10-3 (80mm)",
                        style = MaterialTheme.typography.titleLarge
                    )
                    OutlinedTextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text("Nome Terminale POS") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = "Interfaccia Stampante",
                        style = MaterialTheme.typography.titleMedium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TransportType.entries.forEach { mode ->
                            FilterChip(
                                selected = transportType == mode,
                                onClick = { transportType = mode },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("transport_chip_${mode.wire}")
                            )
                        }
                    }

                    if (transportType == TransportType.SERIAL) {
                        OutlinedTextField(
                            value = serialPort,
                            onValueChange = { serialPort = it },
                            label = { Text("Percorso Porta Seriale Linux") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Porte comuni CITAQ H10-3:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PrinterConfig.COMMON_CITAQ_PORTS.forEach { port ->
                                FilterChip(
                                    selected = serialPort == port,
                                    onClick = { serialPort = port },
                                    label = { Text(port) }
                                )
                            }
                        }

                        Text(
                            text = "Baud Rate UART",
                            style = MaterialTheme.typography.titleMedium
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PrinterConfig.SUPPORTED_BAUD_RATES.forEach { rate ->
                                FilterChip(
                                    selected = baudRate == rate,
                                    onClick = { baudRate = rate },
                                    label = { Text("$rate bps") }
                                )
                            }
                        }
                    }

                    if (transportType == TransportType.TCP) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = tcpHost,
                                onValueChange = { tcpHost = it },
                                label = { Text("IP Stampante LAN") },
                                singleLine = true,
                                modifier = Modifier.weight(0.68f)
                            )
                            OutlinedTextField(
                                value = tcpPortText,
                                onValueChange = { tcpPortText = it.filter { c -> c.isDigit() }.take(5) },
                                label = { Text("Porta") },
                                singleLine = true,
                                modifier = Modifier.weight(0.32f)
                            )
                        }
                    }
                }
            }
        }

        // Paper, Cutter, Drawer & Receipt Branding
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
                        text = "Formato Rotolo & Comandi ESC/POS",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = paperWidthMm == 80L,
                            onClick = { paperWidthMm = 80L },
                            label = { Text("80 mm (48 colonne)") }
                        )
                        FilterChip(
                            selected = paperWidthMm == 58L,
                            onClick = { paperWidthMm = 58L },
                            label = { Text("58 mm (32 colonne)") }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Taglio Carta Automatico (GS V)", modifier = Modifier.weight(1f))
                        Switch(checked = cutPaperDefault, onCheckedChange = { cutPaperDefault = it })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Apertura Cassetto RJ11 (ESC p)", modifier = Modifier.weight(1f))
                        Switch(checked = openDrawer, onCheckedChange = { openDrawer = it })
                    }

                    OutlinedTextField(
                        value = headerText,
                        onValueChange = { headerText = it },
                        label = { Text("Intestazione Scontrino") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = footerText,
                        onValueChange = { footerText = it },
                        label = { Text("Piè di pagina Scontrino") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            val base = loadedConfig ?: PrinterConfig()
                            onSaveConfig(
                                base.copy(
                                    deviceName = deviceName.ifBlank { "CITAQ H10-3 Banco" },
                                    transportType = transportType.wire,
                                    serialPort = serialPort.ifBlank { "/dev/ttyS1" },
                                    baudRate = baudRate,
                                    tcpHost = tcpHost,
                                    tcpPort = tcpPortText.toLongOrNull()?.coerceIn(1L, 65535L) ?: 9100L,
                                    paperWidthMm = paperWidthMm,
                                    autoPrintEnabled = autoPrintEnabled,
                                    cutPaperDefault = cutPaperDefault,
                                    openDrawerOnReceipt = openDrawer,
                                    headerText = headerText,
                                    footerText = footerText
                                )
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("save_printer_config_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Salva Configurazione")
                    }
                }
            }
        }

        // Live Serial & USB Hardware Probe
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Diagnostica Porte Seriali & USB",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onScanInterfaces,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("scan_ports_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Scansiona")
                        }
                    }

                    val activePorts = serialPorts.filter { it.exists }
                    if (activePorts.isEmpty()) {
                        Text(
                            text = "Nessun nodo /dev/ttyS* visibile su questo dispositivo/emulatore. Su CITAQ H10-3 reale comparirà /dev/ttyS1 o /dev/ttyS3.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        activePorts.forEach { probe ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    serialPort = probe.path
                                    transportType = TransportType.SERIAL
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Cable,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = probe.path,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                    Text(
                                        text = if (probe.canWrite) "Scrivibile (OK)" else "Solo lettura",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (probe.canWrite) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.secondary
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (usbDevices.isNotEmpty()) {
                        Text(
                            text = "Dispositivi USB Rilevati (${usbDevices.size}):",
                            style = MaterialTheme.typography.titleMedium
                        )
                        usbDevices.forEach { device ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Usb,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "${device.productName ?: device.deviceName} (VID:${device.vendorId} PID:${device.productId})",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
