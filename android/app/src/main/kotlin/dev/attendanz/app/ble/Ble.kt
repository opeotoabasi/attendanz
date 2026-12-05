package dev.attendanz.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.awaitClose
import dev.attendanz.core.Advert

/** Why Bluetooth cannot be used right now, in words for the user. */
enum class BleProblem(val message: String) {
    NO_BLUETOOTH("This phone has no Bluetooth Low Energy."),
    NO_PERMISSION("Attendanz needs the Bluetooth (\"Nearby devices\") permission."),
    BLUETOOTH_OFF("Turn on Bluetooth."),
    LOCATION_OFF("On this Android version, Bluetooth scanning needs Location switched on. Attendanz does not read your location."),
    CANNOT_ADVERTISE("This phone cannot broadcast over Bluetooth. Run the session from another phone."),
}

/** Runtime permissions, by Android version. */
object BlePermissions {
    fun forBroadcast(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_ADVERTISE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Android 12+: "Nearby devices", declared neverForLocation. Older: location (Android's rule). */
    fun forScan(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun missing(context: Context, permissions: List<String>): List<String> =
        permissions.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }

    /** Notifications are nice to have; Bluetooth ones are required. */
    fun requiredMissing(context: Context, permissions: List<String>): List<String> =
        missing(context, permissions).filter { it != NOTIFICATIONS }

    private const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
}

private fun adapter(context: Context): BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter

/** Broadcasts the session advert. Behind an interface so logic can be tested without radios. */
interface Advertiser {
    fun problem(): BleProblem?

    /** Start advertising [payload]; [onFailure] is called if the radio refuses. */
    fun start(payload: ByteArray, onFailure: (String) -> Unit)

    /** Replace the advertised payload (every new window). */
    fun update(payload: ByteArray)

    fun stop()
}

class AndroidAdvertiser(private val context: Context) : Advertiser {
    private var set: AdvertisingSet? = null
    private var pending: ByteArray? = null
    private var callback: AdvertisingSetCallback? = null

    override fun problem(): BleProblem? {
        val adapter = adapter(context) ?: return BleProblem.NO_BLUETOOTH
        if (BlePermissions.requiredMissing(context, BlePermissions.forBroadcast()).isNotEmpty()) return BleProblem.NO_PERMISSION
        if (!adapter.isEnabled) return BleProblem.BLUETOOTH_OFF
        if (adapter.bluetoothLeAdvertiser == null) return BleProblem.CANNOT_ADVERTISE
        return null
    }

    private fun data(payload: ByteArray) = AdvertiseData.Builder()
        .addManufacturerData(Advert.MANUFACTURER_ID, payload)
        .setIncludeDeviceName(false)
        .setIncludeTxPowerLevel(false)
        .build()

    @SuppressLint("MissingPermission") // checked by problem() before start
    override fun start(payload: ByteArray, onFailure: (String) -> Unit) {
        stop()
        val advertiser = adapter(context)?.bluetoothLeAdvertiser ?: return onFailure(BleProblem.CANNOT_ADVERTISE.message)
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true) // readable by every BLE phone
            .setConnectable(false)
            .setScannable(false)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW) // ~100 ms
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM)
            .build()
        val cb = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
                if (status == ADVERTISE_SUCCESS && advertisingSet != null) {
                    set = advertisingSet
                    pending?.let { advertisingSet.setAdvertisingData(data(it)) }
                    pending = null
                } else {
                    onFailure("Bluetooth refused to broadcast (code $status).")
                }
            }
        }
        callback = cb
        advertiser.startAdvertisingSet(params, data(payload), null, null, null, cb)
    }

    @SuppressLint("MissingPermission")
    override fun update(payload: ByteArray) {
        val s = set
        if (s == null) {
            pending = payload
            return
        }
        try {
            s.setAdvertisingData(data(payload))
        } catch (e: IllegalStateException) {
            // Bluetooth went off between the check and this call; the service notices next frame.
        }
    }

    @SuppressLint("MissingPermission")
    override fun stop() {
        val cb = callback ?: return
        try {
            adapter(context)?.bluetoothLeAdvertiser?.stopAdvertisingSet(cb)
        } catch (e: IllegalStateException) {
            // Bluetooth was switched off meanwhile: nothing left to stop.
        }
        callback = null
        set = null
        pending = null
    }
}

/** Android 11 and older only deliver scan results while Location is on. */
fun locationOffBlocksScan(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
    val lm = context.getSystemService(LocationManager::class.java) ?: return false
    return !LocationManagerCompat.isLocationEnabled(lm)
}

/** Listens for Attendanz adverts: (payload, rssi). Behind an interface for tests. */
interface Scanner {
    fun problem(): BleProblem?

    fun adverts(): kotlinx.coroutines.flow.Flow<Pair<ByteArray, Int>>
}

class AndroidScanner(private val context: Context) : Scanner {
    override fun problem(): BleProblem? {
        val adapter = adapter(context) ?: return BleProblem.NO_BLUETOOTH
        if (BlePermissions.requiredMissing(context, BlePermissions.forScan()).isNotEmpty()) return BleProblem.NO_PERMISSION
        if (!adapter.isEnabled) return BleProblem.BLUETOOTH_OFF
        if (locationOffBlocksScan(context)) return BleProblem.LOCATION_OFF
        return null
    }

    @SuppressLint("MissingPermission") // checked by problem() before scanning
    override fun adverts() = kotlinx.coroutines.flow.callbackFlow {
        val scanner = adapter(context)?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException(BleProblem.BLUETOOTH_OFF.message))
            return@callbackFlow
        }
        // Only our adverts: manufacturer id 0xFFFF whose payload starts with version 0x02.
        val filter = android.bluetooth.le.ScanFilter.Builder()
            .setManufacturerData(Advert.MANUFACTURER_ID, byteArrayOf(Advert.VERSION.toByte()), byteArrayOf(-1))
            .build()
        val settings = android.bluetooth.le.ScanSettings.Builder()
            .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val callback = object : android.bluetooth.le.ScanCallback() {
            override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
                result.scanRecord?.getManufacturerSpecificData(Advert.MANUFACTURER_ID)?.let { trySend(it to result.rssi) }
            }

            override fun onBatchScanResults(results: MutableList<android.bluetooth.le.ScanResult>) {
                results.forEach { onScanResult(0, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("Bluetooth scan failed (code $errorCode). Try again in a moment."))
            }
        }
        scanner.startScan(listOf(filter), settings, callback)
        awaitClose {
            try {
                scanner.stopScan(callback)
            } catch (e: IllegalStateException) {
                // Bluetooth switched off meanwhile.
            }
        }
    }
}
