package mx.xpulse.rutas

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import java.util.UUID
import mx.xpulse.rutas.protocol.FrameEncoder
import mx.xpulse.rutas.protocol.FrameFields

/** One GATT operation at a time. Route updates are coalesced while a write is outstanding. */
@SuppressLint("MissingPermission")
internal class Dashboard(
    private val context: Context,
    private val handler: Handler,
    private val onStatus: (String, Boolean) -> Unit,
) {
    private enum class Phase { IDLE, CONNECTING, DISCOVERING, INDICATING, NOTIFYING, CREDIT, MTU, READY }
    private var phase = Phase.IDLE
    private var gatt: BluetoothGatt? = null
    private var timeout: Runnable? = null
    private var notify: BluetoothGattCharacteristic? = null
    private var indicate: BluetoothGattCharacteristic? = null
    private var credit: BluetoothGattCharacteristic? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var writeComplete = false
    private var credits = 0
    private var mtu = 0
    private var pendingWrite = false
    private var latest: FrameFields? = null
    private var last: FrameFields? = null
    val connected: Boolean get() = phase != Phase.IDLE

    private val callbacks = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(client: BluetoothGatt, status: Int, state: Int) = runOnClient(client) {
            if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                disconnect("Moto desconectada")
            } else if (state == BluetoothProfile.STATE_CONNECTED && phase == Phase.CONNECTING) {
                phase = Phase.DISCOVERING
                if (client.discoverServices()) watch("inventario BLE") else disconnect("No se pudo iniciar el inventario BLE")
            }
        }

        override fun onServicesDiscovered(client: BluetoothGatt, status: Int) = runOnClient(client) {
            if (phase != Phase.DISCOVERING) return@runOnClient
            val service = client.getService(SERVICE)
            indicate = service?.getCharacteristic(INDICATE)
            notify = service?.getCharacteristic(NOTIFY)
            credit = service?.getCharacteristic(CREDIT)
            tx = service?.getCharacteristic(TX)
            if (status != 0 || indicate?.properties?.and(BluetoothGattCharacteristic.PROPERTY_INDICATE) != BluetoothGattCharacteristic.PROPERTY_INDICATE ||
                notify?.properties?.and(BluetoothGattCharacteristic.PROPERTY_NOTIFY) != BluetoothGattCharacteristic.PROPERTY_NOTIFY ||
                credit?.properties?.and(BluetoothGattCharacteristic.PROPERTY_WRITE) != BluetoothGattCharacteristic.PROPERTY_WRITE ||
                tx?.properties?.and(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            ) {
                disconnect("El dispositivo no presenta el perfil de navegación XPulse")
                return@runOnClient
            }
            phase = Phase.INDICATING
            subscribe(client, indicate, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
        }

        override fun onDescriptorWrite(client: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = runOnClient(client) {
            val expected = when (phase) {
                Phase.INDICATING -> INDICATE
                Phase.NOTIFYING -> NOTIFY
                else -> return@runOnClient
            }
            if (descriptor.uuid != CCCD || descriptor.characteristic.uuid != expected || status != 0) {
                disconnect("No se pudo activar el canal de la moto")
                return@runOnClient
            }
            if (phase == Phase.INDICATING) {
                phase = Phase.NOTIFYING
                subscribe(client, notify, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                phase = Phase.CREDIT
                if (write(client, credit, byteArrayOf(10), BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)) {
                    watch("crédito inicial")
                } else disconnect("No se pudo enviar el crédito inicial")
            }
        }

        override fun onCharacteristicWrite(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = runOnClient(client) {
            when {
                phase == Phase.CREDIT && characteristic.uuid == CREDIT -> {
                    if (status != 0) disconnect("La moto rechazó el crédito inicial")
                    else {
                        writeComplete = true
                        negotiate(client)
                    }
                }

                phase == Phase.READY && characteristic.uuid == TX && pendingWrite -> {
                    pendingWrite = false
                    clearTimeout()
                    if (status != 0) disconnect("Falló el envío de navegación")
                    else pump()
                }
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            receive(client, characteristic.uuid, characteristic.value?.copyOf() ?: return)
        }

        override fun onCharacteristicChanged(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            receive(client, characteristic.uuid, value.copyOf())
        }

        override fun onMtuChanged(client: BluetoothGatt, size: Int, status: Int) = runOnClient(client) {
            if (phase != Phase.MTU) return@runOnClient
            if (status != 0 || size < 24) {
                disconnect("El enlace Bluetooth no admite la trama completa")
            } else {
                clearTimeout()
                mtu = size
                phase = Phase.READY
                onStatus("Moto conectada", true)
                pump()
            }
        }
    }

    private fun receive(client: BluetoothGatt, uuid: UUID, value: ByteArray) = runOnClient(client) {
        if (uuid != INDICATE || value.size != 1) return@runOnClient
        if (phase == Phase.CREDIT && value[0] == 10.toByte()) {
            credits = 10
            negotiate(client)
        } else if (phase == Phase.READY && value[0] == 1.toByte()) {
            credits = minOf(credits + 1, 10)
            pump()
        }
    }

    fun connect(device: BluetoothDevice) {
        disconnect()
        phase = Phase.CONNECTING
        onStatus("Conectando con la moto…", false)
        gatt = try {
            device.connectGatt(context, false, callbacks, BluetoothDevice.TRANSPORT_LE)
        } catch (_: SecurityException) {
            null
        }
        if (gatt == null) disconnect("Android no pudo conectar la moto") else watch("conexión")
    }

    fun send(frame: FrameFields?) {
        latest = frame
        pump()
    }

    private fun pump() {
        val client = gatt ?: return
        val frame = latest ?: return
        if (phase != Phase.READY || pendingWrite || credits == 0 || frame == last) return
        val bytes = FrameEncoder.encode(frame).bytes
        if (bytes.size + 3 > mtu || !write(client, tx, bytes, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)) {
            disconnect("No se pudo enviar la indicación a la moto")
            return
        }
        last = frame
        credits--
        pendingWrite = true
        watch("envío de navegación")
    }

    private fun negotiate(client: BluetoothGatt) {
        if (!writeComplete || credits == 0) return
        phase = Phase.MTU
        if (client.requestMtu(25)) watch("MTU") else disconnect("No se pudo negociar el MTU")
    }

    @Suppress("DEPRECATION")
    private fun subscribe(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic?, value: ByteArray) {
        val descriptor = characteristic?.getDescriptor(CCCD)
        if (descriptor == null || !client.setCharacteristicNotification(characteristic, true)) {
            disconnect("Canal de notificación no disponible")
            return
        }
        val started = if (Build.VERSION.SDK_INT >= 33) {
            client.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            client.writeDescriptor(descriptor)
        }
        if (started) watch("suscripción BLE") else disconnect("Android rechazó la suscripción")
    }

    @Suppress("DEPRECATION")
    private fun write(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic?, data: ByteArray, type: Int): Boolean {
        characteristic ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                client.writeCharacteristic(characteristic, data, type) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = type
                characteristic.value = data
                client.writeCharacteristic(characteristic)
            }
        } catch (_: SecurityException) {
            false
        }
    }

    private fun runOnClient(client: BluetoothGatt, operation: () -> Unit) {
        handler.post {
            if (gatt !== client) return@post
            try {
                operation()
            } catch (_: SecurityException) {
                disconnect("Android revocó el permiso Bluetooth")
            }
        }
    }

    private fun watch(operation: String) {
        clearTimeout()
        timeout = Runnable { disconnect("Sin respuesta de la moto durante $operation") }
            .also { handler.postDelayed(it, 10_000L) }
    }

    private fun clearTimeout() {
        timeout?.let(handler::removeCallbacks)
        timeout = null
    }

    fun disconnect(message: String = "Moto sin conectar") {
        clearTimeout()
        val client = gatt
        gatt = null
        if (client != null) {
            try { client.disconnect() } catch (_: SecurityException) { }
            try { client.close() } catch (_: SecurityException) { }
        }
        phase = Phase.IDLE
        writeComplete = false
        credits = 0
        mtu = 0
        pendingWrite = false
        latest = null
        last = null
        notify = null
        indicate = null
        credit = null
        tx = null
        onStatus(message, false)
    }

    companion object {
        private val SERVICE = UUID.fromString("e837d9a2-9c49-4493-9547-8e6918a59ca8")
        private val INDICATE = UUID.fromString("36e8614b-2ded-45c1-9ad3-c9f59a01f21e")
        private val NOTIFY = UUID.fromString("b792a4bb-db87-436a-9066-db63c5fb3f00")
        private val CREDIT = UUID.fromString("f535dd6e-7975-4abd-9719-491e38a81179")
        private val TX = UUID.fromString("64aecb40-849a-44f1-934f-addc4b316423")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
