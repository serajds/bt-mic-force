package com.btmicforce

import android.content.Context
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** نوع مسار الصوت كما يظهر في الواجهة. */
enum class Profile(val label: String) {
    SCO("SCO"),
    BLE("BLE"),
    BUILT_IN("Built-in"),
    OTHER("Other");

    val isBluetooth get() = this == SCO || this == BLE
}

/** جهاز صوت بصورة مبسّطة تصلح للعرض. المفتاح ثابت بين مرات الاتصال، بخلاف AudioDeviceInfo.id. */
data class AudioRoute(
    val key: String,
    /** الاسم الذي تعلنه السماعة، أو null لأجهزة الهاتف نفسه فتُسمّى من [nameRes]. */
    val productName: String?,
    @param:StringRes val nameRes: Int,
    val profile: Profile,
    /** false لما ليس جهازاً صوتياً كالساعات؛ لا نستخدمه إلا إذا اختاره المستخدم. */
    val isHeadset: Boolean = true,
) {
    fun name(context: Context) = isolate(productName ?: context.getString(nameRes))
}

enum class LogKind { INFO, STOLEN, RESTORED, ERROR }

/** يحفظ معرّف النص لا النص نفسه، فيُترجم السجل كله عند تبديل اللغة. */
data class LogEntry(
    val id: Long,
    val time: String,
    @param:StringRes val textRes: Int,
    val args: List<Any>,
    val kind: LogKind,
) {
    fun text(context: Context): String {
        val values = args.map { if (it is AudioRoute) it.name(context) else it }
        return context.getString(textRes, *values.toTypedArray())
    }
}

/** الحالة المشتركة بين الخدمة والواجهة (تعملان في العملية نفسها). */
object AppState {
    private const val PREFS = "settings"
    private const val KEY_TARGET = "target"
    private const val KEY_AUTO = "auto_start"
    private const val KEY_ON_DEMAND = "on_demand"
    private const val KEY_TILE = "tile_added"
    private const val MAX_LOG = 100

    /** هل خدمة الإجبار تعمل الآن؟ */
    val enabled = MutableStateFlow(false)

    /** هل المسار الفعلي الآن هو السماعة المستهدفة؟ */
    val locked = MutableStateFlow(false)

    /** سماعات البلوتوث المتصلة التي تملك ميكروفوناً. */
    val devices = MutableStateFlow<List<AudioRoute>>(emptyList())

    /** جهاز الاتصال النشط حالياً في النظام. */
    val current = MutableStateFlow<AudioRoute?>(null)

    /** السماعة التي التزمت بها الخدمة منذ تفعيلها؛ لا تنتقل إلى غيرها إن انفصلت. */
    val pinnedKey = MutableStateFlow<String?>(null)

    private val _selectedKey = MutableStateFlow<String?>(null)

    /** مفتاح السماعة التي اختارها المستخدم، أو null للاختيار التلقائي. */
    val selectedKey: StateFlow<String?> = _selectedKey.asStateFlow()

    private val _autoStart = MutableStateFlow(true)

    /** هل تعمل الخدمة تلقائياً عند اتصال سماعة؟ */
    val autoStart: StateFlow<Boolean> = _autoStart.asStateFlow()

    private val _onDemand = MutableStateFlow(true)

    /** true: نحوّل إلى مايك السماعة أثناء التسجيل فقط، فتبقى جودة الموسيقى كاملة. */
    val onDemand: StateFlow<Boolean> = _onDemand.asStateFlow()

    /** السماعة جاهزة، ولا تطبيق يسجّل الآن. */
    val standby = MutableStateFlow(false)

    private val _tileAdded = MutableStateFlow(false)

    /** هل زر الإعدادات السريعة مضاف إلى اللوحة؟ */
    val tileAdded: StateFlow<Boolean> = _tileAdded.asStateFlow()

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()
    private val nextId = AtomicLong()

    fun load(context: Context) {
        _selectedKey.value = prefs(context).getString(KEY_TARGET, null)
        _autoStart.value = prefs(context).getBoolean(KEY_AUTO, true)
        _onDemand.value = prefs(context).getBoolean(KEY_ON_DEMAND, true)
        _tileAdded.value = prefs(context).getBoolean(KEY_TILE, false)
    }

    fun setOnDemand(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ON_DEMAND, value).apply()
        _onDemand.value = value
    }

    fun setTileAdded(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_TILE, value).apply()
        _tileAdded.value = value
    }

    fun setAutoStart(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, value).apply()
        _autoStart.value = value
    }

    fun select(context: Context, key: String?) {
        prefs(context).edit().putString(KEY_TARGET, key).apply()
        _selectedKey.value = key
    }

    /**
     * الجهاز المستهدف. إن حُدّد [key] فهو وحده المقبول، وتكون النتيجة null إذا كان غير متصل.
     * وإلا فأول سماعة متاحة، مع استبعاد الساعات ونحوها.
     */
    fun targetOf(devices: List<AudioRoute>, key: String?): AudioRoute? =
        if (key != null) devices.firstOrNull { it.key == key } else devices.firstOrNull { it.isHeadset }

    fun log(@StringRes textRes: Int, vararg args: Any, kind: LogKind = LogKind.INFO) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = LogEntry(nextId.incrementAndGet(), time, textRes, args.toList(), kind)
        _log.update { (listOf(entry) + it).take(MAX_LOG) }
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** يعزل الاسم داخل الجملة كي لا ينقلب ترتيب الكلمات عند اختلاط العربية باللاتينية. */
fun isolate(text: String) = "\u2068$text\u2069"
