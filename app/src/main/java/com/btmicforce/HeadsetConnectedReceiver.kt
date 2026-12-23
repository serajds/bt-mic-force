package com.btmicforce

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.content.IntentCompat

/**
 * يشغّل الخدمة عند اتصال سماعة، حتى لو كان التطبيق مغلقاً.
 * يستثني أندرويد بث البلوتوث هذا من منع تشغيل الخدمات الأمامية من الخلفية.
 */
class HeadsetConnectedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        AppState.load(context)
        if (!AppState.autoStart.value) return
        val device = IntentCompat.getParcelableExtra(
            intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java
        ) ?: return

        try {
            val connected = when (intent.action) {
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED ->
                    intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED
                // سماعات BLE Audio لا ترسل البث السابق، فنكتفي بها هنا كي لا نكرر التشغيل لغيرها
                BluetoothDevice.ACTION_ACL_CONNECTED -> device.uuids.orEmpty().any { it == LE_AUDIO }
                else -> false
            }
            if (connected && isHeadset(device)) BluetoothMicService.startFor(context, device.address)
        } catch (e: SecurityException) {
            Log.w(TAG, "BLUETOOTH_CONNECT not granted", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "background start refused", e)
            AppState.log(R.string.log_auto_failed, kind = LogKind.ERROR)
        }
    }

    /** سماعات الرأس والأذن فقط، أو جهاز اختاره المستخدم بنفسه؛ لا سيارات ولا مكبّرات ولا ساعات. */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun isHeadset(device: BluetoothDevice): Boolean =
        AppState.selectedKey.value?.endsWith("|${device.address}") == true ||
            when (device.bluetoothClass?.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
                BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> true
                else -> false
            }

    private companion object {
        const val TAG = "HeadsetConnected"

        /** خدمة ASCS التي تعلنها كل سماعة BLE Audio. */
        val LE_AUDIO: ParcelUuid = ParcelUuid.fromString("0000184E-0000-1000-8000-00805F9B34FB")
    }
}
