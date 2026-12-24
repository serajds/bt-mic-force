package com.btmicforce

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import androidx.compose.ui.test.assertIsDisplayed
import androidx.core.content.IntentCompat
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.AudioDeviceInfoBuilder
import java.io.File
import java.time.Duration

/** يحاكي سرقة النظام لمسار الصوت ويتحقق من أن الخدمة تستعيده. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 36], qualifiers = "ar-w400dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoutingTest {

    private val app get() = RuntimeEnvironment.getApplication()
    private val compose = createAndroidComposeRule<MainActivity>()

    // تُمنح الأذونات قبل فتح الشاشة كي لا تظهر نافذة طلبها
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() = shadowOf(app).grantPermissions(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    }).around(compose)

    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val headset = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
    private val earpiece = device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    private lateinit var service: ServiceController<BluetoothMicService>

    private fun device(type: Int, name: String = "My Headset"): AudioDeviceInfo =
        AudioDeviceInfoBuilder.newBuilder().setType(type).build().also {
            // Robolectric يترك اسم المنفذ فارغاً (null) على API 31، بخلاف الأجهزة الحقيقية
            val port = org.robolectric.util.ReflectionHelpers.getField<Any>(it, "mPort")
            org.robolectric.util.ReflectionHelpers.setField(port, "mName", name)
        }

    @Before
    fun setUp() {
        AppState.clearLog()
        AppState.select(app, null)
        AppState.setAutoStart(app, true)
        AppState.setTileAdded(app, false)
        AppState.setOnDemand(app, false)
        shadowOf(audio).setAvailableCommunicationDevices(listOf(earpiece, headset))
        service = Robolectric.buildService(BluetoothMicService::class.java, Intent()).create()
    }

    @After
    fun tearDown() {
        if (AppState.enabled.value) service.destroy()
    }

    private fun advance(seconds: Long) =
        shadowOf(service.get().worker.looper).idleFor(Duration.ofSeconds(seconds))

    private fun logged(kind: LogKind) = AppState.log.value.count { it.kind == kind }

    @Test
    fun locksHeadsetAndRestoresItAfterSteal() {
        service.startCommand(0, 1)
        advance(1)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, audio.communicationDevice?.type)
        // أي وضع آخر يجعل واتساب يرفض تسجيل الرسائل الصوتية
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
        assertTrue(AppState.locked.value)

        audio.setCommunicationDevice(earpiece) // النظام يسرق المسار
        advance(4)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, audio.communicationDevice?.type)
        assertTrue(AppState.locked.value)
        assertEquals(1, logged(LogKind.STOLEN))
        assertEquals(2, logged(LogKind.RESTORED))

        compose.waitForIdle()
        compose.onNodeWithText("مفعّل، والمايك مثبّت على السماعة").assertIsDisplayed()
        screenshot("enabled")
    }

    @Test
    fun releasesWhenHeadsetDisconnectsAndRelocksWhenItReturns() {
        service.startCommand(0, 1)
        advance(1)
        shadowOf(audio).setAvailableCommunicationDevices(listOf(earpiece))
        advance(4)
        assertFalse(AppState.locked.value)
        assertTrue(audio.communicationDevice?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

        shadowOf(audio).setAvailableCommunicationDevices(listOf(earpiece, headset))
        advance(4)
        assertTrue(AppState.locked.value)
    }

    @Test
    fun stopsInsteadOfMovingToWatchWhenHeadsetDisconnects() {
        val watch = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "My Watch")
        service.startCommand(0, 1)
        advance(1)
        shadowOf(audio).setAvailableCommunicationDevices(listOf(earpiece, watch))
        advance(4)
        assertTrue(audio.communicationDevice?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        assertFalse(shadowOf(service.get()).isStoppedBySelf)

        advance(10)
        assertTrue(audio.communicationDevice?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun usesHeadsetMicOnlyWhileRecording() {
        fun record(vararg sources: Int) = shadowOf(audio).setActiveRecordingConfigurations(
            sources.mapIndexed { i, source ->
                shadowOf(audio).createActiveRecordingConfiguration(100 + i, source, "other.app")
            },
            true,
        )
        AppState.setOnDemand(app, true)
        service.startCommand(0, 1)
        advance(4)
        assertTrue(AppState.standby.value)
        assertTrue(audio.communicationDevice?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        compose.waitForIdle()
        screenshot("standby")

        record(1999) // HOTWORD: مستمع دائم وليس تسجيلاً
        advance(4)
        assertTrue(AppState.standby.value)

        record(MediaRecorder.AudioSource.MIC)
        advance(1)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, audio.communicationDevice?.type)
        assertTrue(AppState.locked.value)
        advance(30) // يبقى ثابتاً في التسجيل الطويل
        assertTrue(AppState.locked.value)

        record()
        advance(4)
        assertTrue(audio.communicationDevice?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        assertTrue(AppState.standby.value)
    }

    @Test
    fun tileStartsAndStopsService() {
        val tile = Robolectric.buildService(MicTileService::class.java).create().get()
        tile.onClick()
        assertEquals(BluetoothMicService::class.java.name, shadowOf(app).nextStartedService?.component?.className)

        service.startCommand(0, 1)
        advance(1)
        tile.onClick()
        assertEquals(BluetoothMicService::class.java.name, shadowOf(app).nextStoppedService?.component?.className)
    }

    @Test
    fun tileNoteFollowsPanel() {
        val tile = Robolectric.buildService(MicTileService::class.java).create().get()
        compose.onNodeWithText("زر الإعدادات السريعة").assertIsDisplayed()
        tile.onTileAdded()
        compose.waitForIdle()
        compose.onNodeWithText("الزر مضاف", substring = true).assertIsDisplayed()
        compose.onNodeWithText("إضافة الزر").assertDoesNotExist()
        screenshot("tile")
        tile.onTileRemoved()
        assertFalse(AppState.tileAdded.value)
    }

    @Test
    fun sharesLogWithPhoneDetails() {
        service.startCommand(0, 1)
        advance(1)
        compose.waitForIdle()
        compose.onNodeWithText("مشاركة").performClick()
        val chooser = shadowOf(app).nextStartedActivity
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)
        val text = send?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(text, text.startsWith("BT Mic Force "))
        assertTrue(text, "Android " + android.os.Build.VERSION.RELEASE in text)
        assertTrue(text, "بدأت خدمة إجبار الميكروفون" in text)
    }

    private fun bond(name: String, deviceClass: Int): BluetoothDevice {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)
        val bonded = adapter.getRemoteDevice("00:11:22:33:44:55")
        shadowOf(bonded).setName(name)
        shadowOf(bonded).setBluetoothClass(
            org.robolectric.util.ReflectionHelpers.callConstructor(
                BluetoothClass::class.java,
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(
                    Int::class.javaPrimitiveType, deviceClass
                ),
            )
        )
        shadowOf(adapter).setBondedDevices(setOf(bonded))
        return bonded
    }

    /** يحاكي بث اتصال السماعة، ويعيد طلب تشغيل الخدمة إن أُرسل. */
    private fun connect(device: BluetoothDevice): Intent? {
        HeadsetConnectedReceiver().onReceive(
            app,
            Intent(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                .putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_CONNECTED)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, device),
        )
        return shadowOf(app).nextStartedService
    }

    @Test
    fun autoStartsForHeadsetsOnly() {
        assertEquals(null, connect(bond("My Watch", BluetoothClass.Device.Major.UNCATEGORIZED)))
        assertEquals(null, connect(bond("My Car", BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO)))

        val buds = bond("My Headset", BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET)
        assertEquals(BluetoothMicService::class.java.name, connect(buds)?.component?.className)

        AppState.setAutoStart(app, false)
        assertEquals(null, connect(buds))
    }

    @Test
    fun autoStartedServiceStopsIfItsHeadsetNeverAppears() {
        // المتاح جهاز آخر غير الذي شغّل الخدمة
        val buds = bond("My Headset", BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET)
        service.get().onStartCommand(connect(buds), 0, 1)
        advance(5)
        assertFalse(AppState.locked.value)
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
        advance(20)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun watchIsUsedOnlyWhenChosen() {
        // ساعة Kieslect الحقيقية تعلن الفئة 0x1F00 (غير مصنّف)
        bond("My Watch", BluetoothClass.Device.Major.UNCATEGORIZED)
        shadowOf(audio).setAvailableCommunicationDevices(
            listOf(earpiece, device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "My Watch"))
        )
        service.startCommand(0, 1)
        advance(4)
        assertFalse(AppState.locked.value)

        AppState.select(app, AppState.devices.value.single().key)
        advance(4)
        assertTrue(AppState.locked.value)
    }

    @Test
    fun stoppingRestoresSystemRouting() {
        service.startCommand(0, 1)
        advance(1)
        val looper = service.get().worker.looper
        service.destroy()
        looper.thread.join(5_000)
        assertFalse(AppState.enabled.value)
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
        assertTrue(audio.communicationDevice?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
    }

    @Test
    fun idleScreenRenders() {
        shadowOf(audio).setAvailableCommunicationDevices(listOf(earpiece))
        AudioRoutingHelper(app).publish()
        compose.waitForIdle()
        compose.onNodeWithText("غير متصل").assertIsDisplayed()
        compose.onNodeWithText("تفعيل إجبار مايك السماعة").assertIsDisplayed()
        screenshot("idle")
    }

    @Test
    fun languageSwitchTranslatesScreenAndLog() {
        service.startCommand(0, 1)
        advance(1)
        compose.onNodeWithText("English").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Force headset mic").assertIsDisplayed()
        compose.onNodeWithText("On. The mic is locked to your headset").assertIsDisplayed()
        compose.onNodeWithText("Mic forcing service started").assertIsDisplayed()
        screenshot("english")

        // الإشعار يتبع اللغة الجديدة والخدمة ما زالت تعمل
        advance(4)
        val notification = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("Stop", notification.actions.single().title)

        compose.onNodeWithText("العربية").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("تفعيل إجبار مايك السماعة").assertIsDisplayed()
    }

    @Test
    fun signatureOpensAuthorPage() {
        compose.onNodeWithText("Seraj Elajtel").performClick()
        compose.waitForIdle()
        assertEquals("https://about.me/seraj", shadowOf(app).nextStartedActivity?.dataString)
    }

    private fun screenshot(name: String) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        val file = File("build/screenshots/$name-${android.os.Build.VERSION.SDK_INT}.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
