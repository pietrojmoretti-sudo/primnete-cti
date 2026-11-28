package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.PrinterConfig
import com.example.model.TransportType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.printerConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "citaq_printer_config"
)

class ConfigPreferencesStore(context: Context) {

    private val dataStore = context.applicationContext.printerConfigDataStore

    val configFlow: Flow<PrinterConfig> = dataStore.data.map { prefs ->
        PrinterConfig(
            id = PrinterConfig.DEFAULT_PRINTER_ID,
            deviceName = prefs[KEY_DEVICE_NAME] ?: "CITAQ H10-3 Laboratorio",
            model = "H10-3",
            transportType = prefs[KEY_TRANSPORT] ?: TransportType.SERIAL.wire,
            serialPort = prefs[KEY_SERIAL_PORT] ?: "/dev/ttyS1",
            baudRate = prefs[KEY_BAUD_RATE] ?: 115200L,
            tcpHost = prefs[KEY_TCP_HOST] ?: "192.168.1.50",
            tcpPort = prefs[KEY_TCP_PORT] ?: 9100L,
            paperWidthMm = prefs[KEY_PAPER_WIDTH] ?: 80L,
            autoPrintEnabled = prefs[KEY_AUTO_PRINT] ?: true,
            cutPaperDefault = prefs[KEY_CUT_PAPER] ?: true,
            openDrawerOnReceipt = prefs[KEY_OPEN_DRAWER] ?: false,
            headerText = prefs[KEY_HEADER_TEXT] ?: "PIZZ'ORTO • CITAQ H10-3",
            footerText = prefs[KEY_FOOTER_TEXT] ?: "Grazie e buon lavoro!",
            cloudPollEnabled = prefs[KEY_CLOUD_POLL_ENABLED] ?: false,
            cloudEndpointUrl = prefs[KEY_CLOUD_ENDPOINT] ?: PrinterConfig.DEFAULT_PIZZORTO_ENDPOINT,
            cloudAckUrl = prefs[KEY_CLOUD_ACK_URL] ?: "",
            cloudApiKey = prefs[KEY_CLOUD_API_KEY] ?: "",
            cloudPollIntervalSec = prefs[KEY_CLOUD_INTERVAL] ?: 10L
        )
    }

    suspend fun saveConfig(config: PrinterConfig) {
        dataStore.edit { prefs ->
            prefs[KEY_DEVICE_NAME] = config.deviceName.trim().take(80).ifEmpty { "CITAQ H10-3 Laboratorio" }
            prefs[KEY_TRANSPORT] = config.resolvedTransport.wire
            prefs[KEY_SERIAL_PORT] = config.serialPort.trim().take(64).ifEmpty { "/dev/ttyS1" }
            prefs[KEY_BAUD_RATE] = if (config.baudRate in PrinterConfig.SUPPORTED_BAUD_RATES) config.baudRate else 115200L
            prefs[KEY_TCP_HOST] = config.tcpHost.trim().take(128)
            prefs[KEY_TCP_PORT] = config.tcpPort.coerceIn(1L, 65535L)
            prefs[KEY_PAPER_WIDTH] = if (config.paperWidthMm == 58L) 58L else 80L
            prefs[KEY_AUTO_PRINT] = config.autoPrintEnabled
            prefs[KEY_CUT_PAPER] = config.cutPaperDefault
            prefs[KEY_OPEN_DRAWER] = config.openDrawerOnReceipt
            prefs[KEY_HEADER_TEXT] = config.headerText.trim().take(200)
            prefs[KEY_FOOTER_TEXT] = config.footerText.trim().take(200)
            prefs[KEY_CLOUD_POLL_ENABLED] = config.cloudPollEnabled
            prefs[KEY_CLOUD_ENDPOINT] = config.cloudEndpointUrl.trim().take(500)
            prefs[KEY_CLOUD_ACK_URL] = config.cloudAckUrl.trim().take(500)
            prefs[KEY_CLOUD_API_KEY] = config.cloudApiKey.trim().take(256)
            prefs[KEY_CLOUD_INTERVAL] = config.cloudPollIntervalSec.coerceIn(2L, 300L)
        }
    }

    private companion object {
        val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        val KEY_TRANSPORT = stringPreferencesKey("transport_type")
        val KEY_SERIAL_PORT = stringPreferencesKey("serial_port")
        val KEY_BAUD_RATE = longPreferencesKey("baud_rate")
        val KEY_TCP_HOST = stringPreferencesKey("tcp_host")
        val KEY_TCP_PORT = longPreferencesKey("tcp_port")
        val KEY_PAPER_WIDTH = longPreferencesKey("paper_width")
        val KEY_AUTO_PRINT = booleanPreferencesKey("auto_print_enabled")
        val KEY_CUT_PAPER = booleanPreferencesKey("cut_paper_default")
        val KEY_OPEN_DRAWER = booleanPreferencesKey("open_drawer_on_receipt")
        val KEY_HEADER_TEXT = stringPreferencesKey("header_text")
        val KEY_FOOTER_TEXT = stringPreferencesKey("footer_text")
        val KEY_CLOUD_POLL_ENABLED = booleanPreferencesKey("cloud_poll_enabled")
        val KEY_CLOUD_ENDPOINT = stringPreferencesKey("cloud_endpoint_url")
        val KEY_CLOUD_ACK_URL = stringPreferencesKey("cloud_ack_url")
        val KEY_CLOUD_API_KEY = stringPreferencesKey("cloud_api_key")
        val KEY_CLOUD_INTERVAL = longPreferencesKey("cloud_poll_interval_sec")
    }
}
