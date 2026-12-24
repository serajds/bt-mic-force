package com.btmicforce

import android.view.View
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.sqrt

private val Colors = lightColorScheme(
    primary = Color(0xFF0B7367),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA9DDD3),
    onPrimaryContainer = Color(0xFF00201C),
    secondaryContainer = Color(0xFFD5EAE6),
    onSecondaryContainer = Color(0xFF0B3F39),
    tertiary = Color(0xFF9A4A00),
    background = Color(0xFFE8F0EE),
    onBackground = Color(0xFF17211F),
    surface = Color(0xFFE8F0EE),
    onSurface = Color(0xFF17211F),
    onSurfaceVariant = Color(0xFF4A5B58),
    surfaceContainer = Color.White,
    surfaceContainerHighest = Color(0xFFDDE7E5),
    outline = Color(0xFF6B7C79),
    error = Color(0xFFB3261E),
)

/** سمة ورقية فاتحة دائماً، واتجاه الكتابة يتبع لغة التطبيق المختارة لا لغة الهاتف. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val rtl = LocalConfiguration.current.layoutDirection == View.LAYOUT_DIRECTION_RTL
    val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    MaterialTheme(colorScheme = Colors) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
    }
}

@Composable
fun MainScreen(
    @StringRes missingPermissions: List<Int>,
    onGrantPermissions: () -> Unit,
    onToggle: () -> Unit,
    onSelect: (String?) -> Unit,
    onTest: () -> Unit,
    onSwitchLanguage: () -> Unit,
    onAutoStart: (Boolean) -> Unit,
    onMusicQuality: (Boolean) -> Unit,
    onShareLog: () -> Unit,
    onAddTile: (() -> Unit)?,
) {
    val enabled by AppState.enabled.collectAsStateWithLifecycle()
    val locked by AppState.locked.collectAsStateWithLifecycle()
    val devices by AppState.devices.collectAsStateWithLifecycle()
    val current by AppState.current.collectAsStateWithLifecycle()
    val selectedKey by AppState.selectedKey.collectAsStateWithLifecycle()
    val log by AppState.log.collectAsStateWithLifecycle()
    val test by MicTester.state.collectAsStateWithLifecycle()
    val standby by AppState.standby.collectAsStateWithLifecycle()
    val onDemand by AppState.onDemand.collectAsStateWithLifecycle()
    val tileAdded by AppState.tileAdded.collectAsStateWithLifecycle()
    val autoStart by AppState.autoStart.collectAsStateWithLifecycle()
    val pinnedKey by AppState.pinnedKey.collectAsStateWithLifecycle()
    val target = AppState.targetOf(devices, pinnedKey ?: selectedKey)

    Scaffold(
        modifier = Modifier.creasedPaper(MaterialTheme.colorScheme.background),
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        bottomBar = { Signature() },
    ) { insets ->
        LazyColumn(
            modifier = Modifier.padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painterResource(R.drawable.ic_origami_headset),
                        contentDescription = null,
                        Modifier.padding(end = 12.dp).size(64.dp),
                    )
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    // الزر مكتوب باللغة الأخرى ليعرفه من لا يقرأ اللغة الحالية
                    TextButton(onClick = onSwitchLanguage) {
                        Text(stringResource(R.string.other_language))
                    }
                }
            }
            if (missingPermissions.isNotEmpty()) {
                item { PermissionCard(missingPermissions, onGrantPermissions) }
            }
            item { StatusCard(target, current, standby) }
            item { ToggleCard(enabled, locked, standby, target != null, onToggle) }
            item {
                Section {
                    SettingRow(R.string.auto_title, R.string.auto_hint, autoStart, onAutoStart)
                    SettingRow(R.string.music_title, R.string.music_hint, onDemand, onMusicQuality)
                }
            }
            // تظهر أيضاً لجهاز وحيد لم يُختر تلقائياً، كالساعة، ليتمكن المستخدم من اختياره
            if (devices.size > 1 || (devices.isNotEmpty() && target == null)) {
                item { DevicePicker(devices, target?.key, onSelect) }
            }
            item { TestCard(test, onTest) }
            item { TileCard(tileAdded, onAddTile) }
            item { LimitsCard() }
            item { LogHeader(log.isNotEmpty(), onShareLog) }
            if (log.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.log_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(log, key = { it.id }) { LogRow(it) }
        }
    }
}

/** بطاقة الحالة: السماعة المتصلة، والمسار النشط فعلياً. */
@Composable
private fun StatusCard(target: AudioRoute?, current: AudioRoute?, standby: Boolean) = Section {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PaperBadge(R.drawable.ic_bluetooth, active = target != null)
        Column(Modifier.padding(start = 14.dp)) {
            Text(
                if (target != null) stringResource(R.string.connected_to, target.name(LocalContext.current)) else stringResource(R.string.not_connected),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (target != null) stringResource(R.string.headset_ready) else stringResource(R.string.connect_headset),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.active_profile),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // عندما لا يحدد النظام جهاز اتصال فهو يستخدم ميكروفون الهاتف
        val profile = current?.profile ?: Profile.BUILT_IN
        Text(
            when {
                profile.isBluetooth -> stringResource(R.string.route_headset, profile.label)
                standby -> stringResource(R.string.route_music)
                profile == Profile.BUILT_IN -> stringResource(R.string.route_phone)
                else -> profile.label
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (profile.isBluetooth) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .clip(PaperButtonShape)
                .background(
                    if (profile.isBluetooth) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHighest
                )
                .padding(horizontal = 14.dp, vertical = 5.dp),
        )
    }
}

/** الزر الرئيسي: البطاقة كلها قابلة للنقر. */
@Composable
private fun ToggleCard(
    enabled: Boolean,
    locked: Boolean,
    standby: Boolean,
    hasHeadset: Boolean,
    onToggle: () -> Unit,
) {
    val container by animateColorAsState(
        if (enabled) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.surfaceContainer,
        label = "toggle",
    )
    PaperSheet(
        color = container,
        contentColor = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        flap = if (enabled) Color(0xFFF0785A) else MaterialTheme.colorScheme.primaryContainer,
        faceted = if (enabled) 1f else 0f,
    ) {
        Row(
            Modifier
                .toggleable(value = enabled, role = Role.Switch, onValueChange = { onToggle() })
                .heightIn(min = 112.dp)
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaperBadge(R.drawable.ic_mic, active = enabled, onColor = enabled)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(
                    stringResource(R.string.toggle_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        !enabled -> stringResource(R.string.toggle_off)
                        !hasHeadset -> stringResource(R.string.toggle_waiting)
                        standby -> stringResource(R.string.toggle_ready)
                        locked -> stringResource(R.string.toggle_locked)
                        else -> stringResource(R.string.toggle_routing)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            PaperSwitch(enabled, onColor = true)
        }
    }
}

@Composable
private fun SettingRow(
    @StringRes title: Int,
    @StringRes hint: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier
        .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Hint(stringResource(hint))
    }
    PaperSwitch(checked)
}

@Composable
private fun DevicePicker(devices: List<AudioRoute>, activeKey: String?, onSelect: (String?) -> Unit) =
    Section {
        SectionTitle(stringResource(R.string.target_headset))
        Column(Modifier.selectableGroup()) {
            devices.forEach { device ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = device.key == activeKey,
                            role = Role.RadioButton,
                            onClick = { onSelect(device.key) },
                        )
                        .heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = device.key == activeKey,
                        onClick = null,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Text(device.name(LocalContext.current), Modifier.weight(1f))
                    Text(
                        device.profile.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }

@Composable
private fun TestCard(state: TestState, onTest: () -> Unit) = Section(top = 34.dp) {
    val busy = state is TestState.Recording || state is TestState.Playing
    FilledTonalButton(
        onClick = onTest,
        enabled = !busy,
        shape = PaperButtonShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = null, Modifier.size(20.dp))
        Text(stringResource(R.string.test_button), Modifier.padding(start = 8.dp))
    }
    when (state) {
        TestState.Idle -> Hint(stringResource(R.string.test_hint))
        is TestState.Recording -> {
            Hint(stringResource(R.string.test_speak))
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            Hint(stringResource(R.string.test_level))
            LinearProgressIndicator(
                // الجذر التربيعي يجعل الكلام الهادئ مرئياً على المؤشر
                progress = { sqrt(state.level) },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        TestState.Playing -> Hint(stringResource(R.string.test_playing))
        is TestState.Done -> {
            val route = state.route
            val ok = route?.profile?.isBluetooth == true && !state.silent
            Text(
                when {
                    state.silent -> stringResource(R.string.test_silent)
                    route == null -> stringResource(R.string.test_unknown)
                    ok -> stringResource(R.string.test_ok, route.name(LocalContext.current), route.profile.label)
                    else -> stringResource(R.string.test_wrong, route.name(LocalContext.current))
                },
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        is TestState.Failed -> Text(
            stringResource(state.messageRes),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** ملاحظة عن زر الإعدادات السريعة، بالأيقونة نفسها ليتعرف عليها المستخدم في اللوحة. */
@Composable
private fun TileCard(added: Boolean, onAdd: (() -> Unit)?) = Section {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PaperBadge(R.drawable.ic_headset_mic, active = added)
        Column(Modifier.padding(start = 14.dp)) {
            Text(stringResource(R.string.tile_note_title), style = MaterialTheme.typography.titleMedium)
            Hint(
                stringResource(
                    when {
                        added -> R.string.tile_note_added
                        onAdd != null -> R.string.tile_note_add
                        else -> R.string.tile_note_manual
                    }
                )
            )
        }
    }
    if (!added && onAdd != null) {
        FilledTonalButton(onClick = onAdd, shape = PaperButtonShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.tile_note_button))
        }
    }
}

/** التنبيه التقني عن حدود ما يستطيعه تطبيق عادي. */
@Composable
private fun LimitsCard() = Section {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ic_info),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            stringResource(R.string.limits_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    Hint(stringResource(R.string.limits_apps))
    Hint(stringResource(R.string.limits_quality))
}

@Composable
private fun PermissionCard(missing: List<Int>, onGrant: () -> Unit) = Section {
    SectionTitle(stringResource(R.string.permissions_missing))
    missing.forEach { Hint("• " + stringResource(it)) }
    Button(onClick = onGrant, shape = PaperButtonShape) { Text(stringResource(R.string.permissions_grant)) }
}

@Composable
private fun LogHeader(hasEvents: Boolean, onShare: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    SectionTitle(stringResource(R.string.log_title))
    if (hasEvents) {
        Row {
            TextButton(onClick = onShare) { Text(stringResource(R.string.log_share)) }
            TextButton(onClick = AppState::clearLog) { Text(stringResource(R.string.log_clear)) }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) = Row(verticalAlignment = Alignment.Top) {
    val color = when (entry.kind) {
        LogKind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
        LogKind.STOLEN -> MaterialTheme.colorScheme.tertiary
        LogKind.RESTORED -> MaterialTheme.colorScheme.primary
        LogKind.ERROR -> MaterialTheme.colorScheme.error
    }
    Text(
        entry.time,
        // أرقام متساوية العرض كي تصطف الأوقات
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
    Text(
        entry.text(LocalContext.current),
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(start = 12.dp),
    )
}

/** توقيع المطوّر، ويفتح صفحته في المتصفح. */
@Composable
private fun Signature() {
    val uriHandler = LocalUriHandler.current
    val url = stringResource(R.string.author_url)
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            // يفشل الفتح إن لم يوجد متصفح على الهاتف، ولا داعي لإغلاق التطبيق بسببه
            .clickable(role = Role.Button) { runCatching { uriHandler.openUri(url) } }
            .navigationBarsPadding()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.developed_by),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.author),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        )
    }
}

// -------------------------------------------------------------------- عناصر مشتركة

@Composable
private fun Section(top: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) = PaperSheet {
    // الهامش الجانبي أوسع كي لا يصل النص إلى الزاوية المثنية
    Column(Modifier.padding(start = 20.dp, top = top, end = 20.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun SectionTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.semantics { heading() },
)

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
