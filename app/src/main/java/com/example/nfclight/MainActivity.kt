package com.example.nfclight

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.nfclight.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.text.Charsets.UTF_8

class MainActivity : AppCompatActivity() {

    // --- Configuration for UDP Packet ---
    private val targetIp = "192.168.2.22"
    private val targetPort = 38899

    private var nfcAdapter: NfcAdapter? = null
    private lateinit var tvDebugLog: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvDebugLog = findViewById(R.id.tvDebugLog)

        logToUi("App started. Initializing NFC Adapter...")
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)

        if (nfcAdapter == null) {
            val message = "NFC is not available on this device."
            logToUi(message)
            finish()
            return
        }
        logToUi("NFC Adapter initialized. App is ready.")

        handleNfcIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        enableNfcForegroundDispatch()
    }

    override fun onPause() {
        super.onPause()
        disableNfcForegroundDispatch()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        logToUi("onNewIntent triggered.")
        handleNfcIntent(intent)
    }

    private fun handleNfcIntent(intent: Intent?) {
        if (intent == null) return

        logToUi("Handling intent with action: ${intent.action}")

        if (intent.action in listOf(NfcAdapter.ACTION_TAG_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED, NfcAdapter.ACTION_NDEF_DISCOVERED)) {

            var commandToSend: String? = null

            // --- Try to read NDEF message first ---
            if (intent.action == NfcAdapter.ACTION_NDEF_DISCOVERED) {
                val ndefMessages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
                }

                ndefMessages?.firstOrNull()?.let { msg ->
                    val ndefRecord = (msg as NdefMessage).records.firstOrNull()
                    if (ndefRecord != null) {
                        val payload = ndefRecord.payload
                        val languageCodeLength = payload[0].toInt() and 0x3F
                        commandToSend = String(payload, languageCodeLength + 1, payload.size - languageCodeLength - 1, UTF_8)
                        logToUi("Found NDEF command: '$commandToSend'")
                    }
                }
            }

            // --- Fallback to Tag ID if no command was found ---
            if (commandToSend == null) {
                logToUi("No NDEF command found, falling back to Tag ID.")
                val tag: Tag? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
                }
                commandToSend = tag?.id?.toHexString()
            }

            // --- Send the final message (either command or ID) ---
            commandToSend?.let {
                logToUi("Data to send: '$it'")
                Toast.makeText(this, "NFC Data: $it", Toast.LENGTH_SHORT).show()
                sendUdpPacket(it)
            }
        }
    }

    private fun sendUdpPacket(message: String) {
        logToUi("Attempting to send UDP packet...")
        CoroutineScope(Dispatchers.IO).launch {
            try {
                DatagramSocket().use { socket ->
                    val address = InetAddress.getByName(targetIp)
                    val buffer = message.toByteArray()
                    val packet = DatagramPacket(buffer, buffer.size, address, targetPort)
                    socket.send(packet)
                    runOnUiThread {
                        logToUi("UDP Packet sent successfully to $targetIp:$targetPort")
                        Toast.makeText(applicationContext, "UDP Packet Sent!", Toast.LENGTH_SHORT).show()

                        // **UPDATED**: Auto-close the app after a shorter delay
                        CoroutineScope(Dispatchers.Main).launch {
                            delay(500) // 0.5 second delay
                            finish()
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread {
                    logToUi("Error sending UDP packet: ${e.message}")
                    Toast.makeText(applicationContext, "Error sending UDP packet: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun logToUi(message: String) {
        runOnUiThread {
            val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
            val timestamp = sdf.format(Date())
            val currentLog = tvDebugLog.text.toString()
            val newLog = if (currentLog == "Waiting for events...") "" else "$currentLog\n"
            tvDebugLog.text = "$newLog$timestamp: $message"
        }
    }

    private fun ByteArray.toHexString() = joinToString(":") { "%02x".format(it).uppercase() }

    private fun enableNfcForegroundDispatch() {
        try {
            logToUi("Enabling foreground dispatch...")
            val intent = Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getActivity(this, 0, intent, flags)

            val intentFilters = arrayOf(
                IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED),
                IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED).apply { addDataType("*/*") }
            )

            nfcAdapter?.enableForegroundDispatch(this, pendingIntent, intentFilters, null)
            logToUi("Foreground dispatch enabled.")
        } catch (e: Exception) {
            e.printStackTrace()
            logToUi("Error enabling foreground dispatch: ${e.message}")
        }
    }

    private fun disableNfcForegroundDispatch() {
        try {
            logToUi("Disabling foreground dispatch.")
            nfcAdapter?.disableForegroundDispatch(this)
        } catch (e: Exception) {
            e.printStackTrace()
            logToUi("Error disabling foreground dispatch: ${e.message}")
        }
    }
}
