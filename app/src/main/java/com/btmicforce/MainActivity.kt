package com.btmicforce

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var routing: AudioRoutingHelper
    private var testJob: Job? = null

    /** الأذونات الناقصة، وتُحدَّث كلما عاد المستخدم إلى الشاشة. */
    private var missing by mutableStateOf<List<String>>(emptyList())

    /** إجراء ينتظر موافقة المستخدم على الإذن (التفعيل أو الاختبار). */
    private var pending: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshPermissions()
            pending?.also { pending = null }?.invoke()
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        AppState.load(this)
        routing = AudioRoutingHelper(this)
        refreshPermissions()

        // طلب كل الأذونات مرة واحدة عند أول فتح، لا بعد كل تدوير للشاشة
        if (savedInstanceState == null && missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }

        setContent {
            AppTheme {
                MainScreen(
                    missingPermissions = missing.map(::permissionLabel),
                    onGrantPermissions = ::requestOrOpenSettings,
                    onToggle = ::toggleService,
                    onSelect = { AppState.select(this, it) },
                    onTest = ::testMicrophone,
                    onSwitchLanguage = ::switchLanguage,
                    onMusicQuality = { AppState.setOnDemand(this, it) },
                    onShareLog = ::shareLog,
                    onAddTile = if (canRequestTile) ::requestTile else null,
                    onAutoStart = { AppState.setAutoStart(this, it) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        refreshPermissions()
        // تحديث بطاقة الحالة حتى والخدمة متوقفة
        routing.startObserving(Handler(Looper.getMainLooper())) { routing.publish() }
        routing.publish()
    }

    override fun onStop() {
        routing.stopObserving()
        // يكتم أندرويد تسجيل التطبيق في الخلفية، فلا فائدة من إكمال الاختبار
        testJob?.cancel()
        super.onStop()
    }

    // ---------------------------------------------------------------- الإجراءات

    private fun switchLanguage() {
        val arabic = AppLanguage.current(this) == AppLanguage.ARABIC
        AppLanguage.set(this, if (arabic) AppLanguage.ENGLISH else AppLanguage.ARABIC)
        recreate()
    }

    private fun toggleService() {
        if (AppState.enabled.value) {
            BluetoothMicService.stop(this)
        } else {
            withPermission(Manifest.permission.BLUETOOTH_CONNECT) { BluetoothMicService.start(this) }
        }
    }

    /** نافذة النظام لإضافة الزر متاحة من أندرويد 13؛ قبله يضيفه المستخدم من تعديل اللوحة. */
    private val canRequestTile = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun requestTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, MicTileService::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_headset_mic),
            mainExecutor,
        ) { result ->
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
            ) {
                AppState.setTileAdded(this, true)
            }
        }
    }

    /** يشارك السجل مع معلومات الهاتف اللازمة لفهم أي بلاغ. لا يُرسل شيء قبل أن يختار المستخدم الوجهة. */
    private fun shareLog() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        val events = AppState.log.value.asReversed().joinToString("\n") { "${it.time}  ${it.text(this)}" }
        val report = """
            |BT Mic Force $version
            |${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}
            |Keep music quality: ${AppState.onDemand.value}, auto start: ${AppState.autoStart.value}
            |
        """.trimMargin() + "\n" + events
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
        startActivity(Intent.createChooser(send, null))
    }

    private fun testMicrophone() {
        if (testJob?.isActive == true) return
        withPermission(Manifest.permission.RECORD_AUDIO) {
            testJob = lifecycleScope.launch {
                @Suppress("MissingPermission") // تحقّقنا من الإذن في withPermission
                MicTester.run()
            }
        }
    }

    // ---------------------------------------------------------------- الأذونات

    private fun isGranted(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshPermissions() {
        missing = buildList {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filterNot(::isGranted)
    }

    /** ينفّذ [action] إن كان الإذن ممنوحاً، وإلا يطلبه ثم ينفّذ بعد الموافقة. */
    private fun withPermission(permission: String, action: () -> Unit) {
        if (isGranted(permission)) {
            action()
        } else {
            pending = { if (isGranted(permission)) action() }
            permissionLauncher.launch(arrayOf(permission))
        }
    }

    /** بعد الرفض النهائي لا يعرض أندرويد نافذة الإذن، فنفتح إعدادات التطبيق بدلاً منها. */
    private fun requestOrOpenSettings() {
        if (missing.any(::shouldShowRequestPermissionRationale)) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                )
            )
        }
    }

    private fun permissionLabel(permission: String) = when (permission) {
        Manifest.permission.BLUETOOTH_CONNECT -> R.string.permission_nearby
        Manifest.permission.RECORD_AUDIO -> R.string.permission_mic
        else -> R.string.permission_notifications
    }
}
