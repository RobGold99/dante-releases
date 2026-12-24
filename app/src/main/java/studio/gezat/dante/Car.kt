package studio.gezat.dante

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.IntentCompat

/** The car (or any speaker picked in Settings) connected: carry on with the music. */
class Car : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(c: Context, i: Intent) {
        if (i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) != BluetoothProfile.STATE_CONNECTED) return; val d = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address ?: return
        val wait = goAsync(); if (arrived(c, d)) Handler(Looper.getMainLooper()).postDelayed({ wait.finish() }, 6000) else wait.finish()
    }
    companion object {
        /* sound needs a moment to move over to the car */
        fun arrived(c: Context, d: String): Boolean { if (!hit(c, d) || !Perm.audio(c)) return false; Engine.wake(); Handler(Looper.getMainLooper()).postDelayed({ runCatching { if (!Engine.on()) Engine.play() }.onFailure { android.util.Log.w("Dante", "car", it) } }, 1800); return true }
 fun hit(c: Context, d: String): Boolean { Engine.ensure(c); val l = Engine.cfg.optJSONArray("Start with the car") ?: return false; return (0 until l.length()).any { l.optJSONObject(it)?.optString("a").equals(d, true) } } }
}
