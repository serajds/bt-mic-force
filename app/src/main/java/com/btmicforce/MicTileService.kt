package com.btmicforce

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** زر في لوحة الإعدادات السريعة لتشغيل الإجبار وإيقافه دون فتح التطبيق. */
class MicTileService : TileService() {

    private var scope: CoroutineScope? = null

    override fun onTileAdded() = AppState.setTileAdded(this, true)

    override fun onTileRemoved() = AppState.setTileAdded(this, false)

    /** تُستدعى عند فتح اللوحة؛ نتابع الحالة ما دامت ظاهرة فقط. */
    override fun onStartListening() {
        AppState.setTileAdded(this, true)
        scope?.cancel()
        scope = MainScope().also {
            it.launch {
                combine(AppState.enabled, AppState.locked, AppState.standby, ::Triple)
                    .collect { (enabled, locked, standby) -> render(enabled, locked, standby) }
            }
        }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    override fun onDestroy() {
        scope?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        when {
            AppState.enabled.value -> BluetoothMicService.stop(this)
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                PackageManager.PERMISSION_GRANTED -> openApp() // لا يمكن طلب الإذن من اللوحة
            else -> try {
                BluetoothMicService.start(this)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "start refused", e)
                openApp()
            }
        }
    }

    private fun render(enabled: Boolean, locked: Boolean, standby: Boolean) {
        val tile = qsTile ?: return
        val context = AppLanguage.wrap(this)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = context.getString(R.string.tile_label)
        tile.subtitle = context.getString(
            when {
                !enabled -> R.string.tile_off
                locked -> R.string.tile_recording
                standby -> R.string.tile_ready
                else -> R.string.tile_waiting
            }
        )
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // البديل متاح من أندرويد 14 فقط
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val TAG = "MicTileService"
    }
}
