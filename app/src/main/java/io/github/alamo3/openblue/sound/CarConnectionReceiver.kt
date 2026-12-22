package io.github.alamo3.openblue.sound

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.work.ParkingSpot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Starts the engine sound when the chosen car's Bluetooth connects, and stops it when it goes.
 * Android lets the app start its sound service from here because battery optimisation is off
 * for it (the "unrestricted battery" setting on the Sound screen).
 */
class CarConnectionReceiver : BroadcastReceiver() {
    private fun parked(context: Context, intent: Intent, store: SecureStore) {
        if (intent.action != BluetoothDevice.ACTION_ACL_DISCONNECTED) return
        val car = store.parkCarAddress ?: return
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
        if (!device.address.equals(car, ignoreCase = true)) return
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ParkingSpot.save(context.applicationContext)
            } finally {
                done.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val store = SecureStore(context)
        parked(context, intent, store)
        if (!store.autoSound) return
        val car = store.soundCarAddress ?: return
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
        if (!device.address.equals(car, ignoreCase = true)) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> runCatching { EngineSoundService.start(context) }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> EngineSoundService.stop(context)
        }
    }
}
