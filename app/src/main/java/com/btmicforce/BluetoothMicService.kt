package com.btmicforce

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * خدمة أمامية تُبقي ميكروفون السماعة جهازَ الاتصال النشط.
 *
 * كل المنطق يعمل على خيط واحد (worker)، فلا حاجة إلى أقفال، ولا تتجمد الواجهة أثناء فتح SCO.
 * الدالة المركزية هي [evaluate]: تُستدعى عند كل حدث من النظام، وكل بضع ثوانٍ احتياطاً.
 */
class BluetoothMicService : Service() {

    private val thread = HandlerThread("bt-mic-routing")
    internal lateinit var worker: Handler
        private set
    private lateinit var scope: CoroutineScope
    private lateinit var routing: AudioRoutingHelper
    private var started = false

    // حالة التثبيت: تُقرأ وتُكتب من خيط worker فقط
    private var targetKey: String? = null
    private var autoAddress: String? = null // عنوان السماعة التي شغّلت الخدمة تلقائياً
    private var locked = false
    private var lockedAt = 0L
    private var engaged = false // هل نطلب مايك السماعة الآن، أم ننتظر تسجيلاً؟
    private var lastRecordingAt = 0L
    private var failures = 0
    private var lastAttempt = 0L
    private val recentSteals = ArrayDeque<Long>()
    private var seenRecordings = emptySet<Pair<Int, String>>()
    private var lastNotification: Pair<String, String>? = null

    private val watchdog = object : Runnable {
        override fun run() {
            evaluate()
            worker.postDelayed(this, WATCHDOG_MS)
        }
    }

    private val stopAfterDisconnect = Runnable { stopSelf() }

    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
        scope = CoroutineScope(SupervisorJob() + worker.asCoroutineDispatcher())
        routing = AudioRoutingHelper(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, text(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // intent يكون null عندما يعيد النظام تشغيل الخدمة بعد قتلها، فنكمل العمل كالمعتاد
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        intent?.getStringExtra(EXTRA_ADDRESS)?.let { address ->
            worker.post { onAutoStart(address) }
        }
        if (!started) {
            started = true
            AppState.load(this)
            AppState.enabled.value = true
            AppState.log(R.string.log_started)
            routing.startObserving(worker, watchRecordings = true, ::evaluate)
            scope.launch { AppState.onDemand.drop(1).collect { evaluate() } }
            scope.launch {
                AppState.selectedKey.drop(1).collect {
                    autoAddress = null
                    AppState.pinnedKey.value = null // اختيار صريح جديد من المستخدم
                    evaluate()
                }
            }
            worker.post(watchdog)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        routing.stopObserving()
        worker.removeCallbacksAndMessages(null)
        worker.post {
            routing.release()
            routing.publish()
        }
        thread.quitSafely()
        if (started) {
            AppState.enabled.value = false
            AppState.locked.value = false
            AppState.standby.value = false
            AppState.pinnedKey.value = null
            AppState.log(R.string.log_stopped)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- منطق التثبيت

    /** يقارن الوضع الفعلي بالمطلوب، ويصحّحه عند الحاجة. */
    private fun evaluate() {
        routing.publish()
        val devices = AppState.devices.value
        val pinned = AppState.pinnedKey.value
        val auto = autoAddress
        val target =
            if (pinned == null && auto != null) devices.firstOrNull { it.key.endsWith("|$auto") }
            else AppState.targetOf(devices, pinned ?: AppState.selectedKey.value)
        val current = AppState.current.value
        val recordings = routing.micRecordings()
        val wanted = isMicWanted(recordings)

        when {
            target == null -> onNoHeadset()
            target.key != targetKey -> {
                // سماعة جديدة، أو غيّر المستخدم اختياره
                worker.removeCallbacks(stopAfterDisconnect)
                targetKey = target.key
                AppState.pinnedKey.value = target.key
                if (wanted) {
                    engage(target)
                } else {
                    if (engaged) disengage()
                    AppState.log(R.string.log_ready, target)
                }
            }
            !wanted -> if (engaged) {
                disengage()
                AppState.log(R.string.log_released)
            }
            !engaged -> engage(target)
            current?.key == target.key -> {
                routing.hold()
                if (!locked) {
                    setLocked(true)
                    failures = 0
                    AppState.log(R.string.log_locked, target, kind = LogKind.RESTORED)
                }
            }
            locked -> onStolen(target, current)
            SystemClock.elapsedRealtime() - lastAttempt >= retryDelay() -> onAttemptFailed(target)
            // وإلا فالمحاولة السابقة ما زالت جارية، لأن فتح قناة SCO يستغرق لحظات
        }
        AppState.standby.value = target != null && !engaged
        reportRecordings(recordings)
        updateNotification(target)
    }

    /**
     * البلوتوث التقليدي لا يجمع بين المايك وجودة الموسيقى الكاملة، لذلك لا نفتح المايك إلا
     * أثناء التسجيل، ثم ننتظر قليلاً بعده كي لا نقطع تسجيلاً توقف لحظة وعاد.
     */
    private fun isMicWanted(recordings: List<AudioRecordingConfiguration>): Boolean {
        if (!AppState.onDemand.value) return true
        val now = SystemClock.elapsedRealtime()
        if (recordings.isNotEmpty()) {
            lastRecordingAt = now
            return true
        }
        if (!engaged || now - lastRecordingAt >= RELEASE_MS) return false
        worker.postDelayed(::evaluate, RELEASE_MS)
        return true
    }

    private fun engage(target: AudioRoute) {
        engaged = true
        failures = 0
        recentSteals.clear()
        AppState.log(R.string.log_routing, target, target.profile.label)
        attempt(target)
    }

    /** يعيد السماعة إلى وضع الموسيقى. */
    private fun disengage() {
        engaged = false
        setLocked(false)
        routing.release()
    }

    /** غيّر النظام أو تطبيق آخر جهاز الاتصال بينما السماعة ما زالت متصلة. */
    private fun onStolen(target: AudioRoute, current: AudioRoute?) {
        AppState.log(
            R.string.log_stolen,
            current ?: AudioRoute("", null, R.string.device_unknown, Profile.OTHER),
            kind = LogKind.STOLEN,
        )
        val now = SystemClock.elapsedRealtime()
        recentSteals.addLast(now)
        while (now - recentSteals.first() > STEAL_WINDOW_MS) recentSteals.removeFirst()

        if (recentSteals.size <= MAX_STEALS) {
            attempt(target)
        } else {
            // تطبيق آخر يصرّ على التغيير؛ نهدأ قليلاً كي لا يتقطع الصوت من التنازع المستمر
            setLocked(false)
            lastAttempt = now
        }
    }

    private fun onAttemptFailed(target: AudioRoute) {
        failures++
        if (failures == 1) {
            AppState.log(R.string.log_no_response, kind = LogKind.ERROR)
        }
        attempt(target, reset = failures >= 2)
    }

    /** اتصلت سماعة: نلتزم بها ما لم تكن الخدمة تعمل مع سماعة أخرى. */
    private fun onAutoStart(address: String) {
        if (targetKey != null) return
        autoAddress = address
        AppState.pinnedKey.value = null
        // تظهر السماعة في نظام الصوت بعد لحظات من اتصالها؛ وإن لم تظهر نتوقف
        worker.removeCallbacks(stopAfterDisconnect)
        worker.postDelayed(stopAfterDisconnect, AUTO_START_WAIT_MS)
        evaluate()
    }

    /** يعيد الصوت للنظام فوراً، ثم يوقف الخدمة إن لم تعد السماعة نفسها (قد يكون انقطاعاً عابراً). */
    private fun onNoHeadset() {
        if (targetKey == null) return
        targetKey = null
        disengage()
        AppState.log(R.string.log_disconnected)
        worker.postDelayed(stopAfterDisconnect, DISCONNECT_GRACE_MS)
    }

    private fun attempt(target: AudioRoute, reset: Boolean = false) {
        setLocked(false)
        routing.apply(target, reset)
        lastAttempt = SystemClock.elapsedRealtime()
        // تأكيد سريع للنتيجة دون انتظار دورة المراقبة
        worker.postDelayed(::evaluate, CONFIRM_MS)
    }

    /** مهلة تتزايد مع كل فشل: 4 ثم 8 ثم 12... حتى 30 ثانية. */
    private fun retryDelay() = (RETRY_MS * (failures + 1)).coerceAtMost(MAX_RETRY_MS)

    private fun setLocked(value: Boolean) {
        if (value) {
            lockedAt = SystemClock.elapsedRealtime()
            worker.postDelayed(::evaluate, SETTLE_MS) // لفحص المايك المستخدم بعد استقراره
        }
        locked = value
        AppState.locked.value = value
    }

    /** يسجّل الميكروفون الذي تستخدمه التطبيقات الأخرى فعلياً (يخفي أندرويد أسماء التطبيقات). */
    private fun reportRecordings(recordings: List<AudioRecordingConfiguration>) {
        // يبدأ التسجيل من مايك الهاتف ثم ينتقل، فلا نحكم بالتجاهل قبل أن يستقر التوجيه
        val settled = locked && SystemClock.elapsedRealtime() - lockedAt >= SETTLE_MS
        val seen = mutableSetOf<Pair<Int, String>>()
        for (config in recordings) {
            if (config.clientAudioSessionId == MicTester.sessionId) continue
            val route = config.audioDevice?.toRoute() ?: continue
            val id = config.clientAudioSessionId to route.key
            val wrongMic = !route.profile.isBluetooth
            if (id !in seenRecordings) {
                if (wrongMic && !settled) continue
                AppState.log(
                    if (wrongMic) R.string.log_recording_wrong else R.string.log_recording,
                    route,
                    kind = if (wrongMic) LogKind.ERROR else LogKind.INFO,
                )
            }
            seen += id
        }
        seenRecordings = seen
    }

    // ---------------------------------------------------------------- الإشعار

    /** يُقرأ باللغة المختارة كل مرة، فيتبع الإشعار تبديل اللغة والخدمة تعمل. */
    private fun text(@StringRes id: Int) = AppLanguage.wrap(this).getString(id)

    private fun goForeground(): Boolean = try {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(text(R.string.notif_on), text(R.string.notif_searching)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        lastNotification = null
        true
    } catch (e: RuntimeException) {
        // إذن الأجهزة المجاورة مسحوب، أو منع النظام التشغيل من الخلفية
        Log.e(TAG, "startForeground failed", e)
        AppState.log(R.string.log_start_failed, kind = LogKind.ERROR)
        false
    }

    private fun updateNotification(target: AudioRoute?) {
        val details = target?.let { "${it.name(this)} • ${it.profile.label}" }.orEmpty()
        val content = when {
            target == null -> text(R.string.notif_waiting) to text(R.string.notif_none)
            !engaged -> text(R.string.notif_ready) to details
            locked -> text(R.string.notif_locked) to details
            else -> text(R.string.notif_routing) to details
        }
        if (content == lastNotification) return
        lastNotification = content
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(content.first, content.second))
    }

    private fun buildNotification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, stopIntent(this), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_headset_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, text(R.string.notif_stop), stop)
            .build()
    }

    companion object {
        private const val TAG = "BluetoothMicService"
        private const val CHANNEL = "routing"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.btmicforce.STOP"

        private const val EXTRA_ADDRESS = "address"

        private const val AUTO_START_WAIT_MS = 20_000L
        private const val WATCHDOG_MS = 3_000L
        private const val DISCONNECT_GRACE_MS = 10_000L
        private const val RELEASE_MS = 1_500L
        private const val SETTLE_MS = 1_500L
        private const val CONFIRM_MS = 400L
        private const val RETRY_MS = 4_000L
        private const val MAX_RETRY_MS = 30_000L
        private const val STEAL_WINDOW_MS = 10_000L
        private const val MAX_STEALS = 5

        private fun stopIntent(context: Context) =
            Intent(context, BluetoothMicService::class.java).setAction(ACTION_STOP)

        fun start(context: Context) =
            ContextCompat.startForegroundService(
                context, Intent(context, BluetoothMicService::class.java)
            )

        /** تشغيل تلقائي لسماعة محددة بعنوانها. */
        fun startFor(context: Context, address: String) =
            ContextCompat.startForegroundService(
                context,
                Intent(context, BluetoothMicService::class.java).putExtra(EXTRA_ADDRESS, address),
            )

        fun stop(context: Context) {
            context.stopService(Intent(context, BluetoothMicService::class.java))
        }
    }
}
