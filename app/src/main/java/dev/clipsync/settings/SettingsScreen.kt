package dev.clipsync.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clipsync.R
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.status.ColorToken
import dev.clipsync.ui.theme.Palette
import dev.clipsync.ui.theme.TokenColors
import kotlinx.coroutines.delay

private val LabelColor = Color(0xFFC3C9D0)
private val InputFill = Color(0xFF15181B)
private val CodeColor = Color(0xFFD5DAE0)
private val DividerColor = Color(0xFF2C3036)
private const val HEADER_REFRESH_MS = 30_000L
private const val DISABLED_ALPHA = 0.4f

@Composable
fun SettingsScreen(
    view: SettingsView,
    header: () -> String?,
    batteryLabel: String,
    batteryOn: Boolean,
    onBack: () -> Unit,
    onFieldChanged: (SettingsField, String) -> Unit,
    onFieldFocusLost: (SettingsField) -> Unit,
    onTestConnection: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onForget: () -> Unit,
    onAllowMobileData: (Boolean) -> Unit,
    onBatteryTurnOn: () -> Unit,
    manageMediaOn: Boolean,
    onManageMediaTurnOn: () -> Unit,
    onTagPhotos: (Boolean) -> Unit,
    onAutoOff: (AutoOffDelay) -> Unit,
) {
    val form = view.form
    Column(Modifier.fillMaxSize().background(Palette.Background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_settings_back), SettingsCopy.BACK, tint = Palette.Text)
            }
            Text(SettingsCopy.TITLE, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Section(SettingsCopy.SECTION_EDITING_MACHINE) {
                Card {
                    Field(SettingsCopy.USERNAME, form.username, null, null, SettingsField.USERNAME, onFieldChanged, onFieldFocusLost)
                    Field(SettingsCopy.PROJECTS_FOLDER, form.projectsFolder, SettingsCopy.PROJECTS_FOLDER_HELPER, null,
                        SettingsField.PROJECTS_FOLDER, onFieldChanged, onFieldFocusLost)
                }
            }
            Section(SettingsCopy.SECTION_ADDRESSES) {
                Field(SettingsCopy.PRIMARY_FIELD, form.primary, null, form.primaryError, SettingsField.PRIMARY,
                    onFieldChanged, onFieldFocusLost)
                Field(SettingsCopy.BACKUP_FIELD, form.backup, SettingsCopy.BACKUP_HELPER, null, SettingsField.BACKUP,
                    onFieldChanged, onFieldFocusLost)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.width(96.dp)) {
                        Field(SettingsCopy.PORT_FIELD, form.port, null, form.portError, SettingsField.PORT,
                            onFieldChanged, onFieldFocusLost, KeyboardType.Number)
                    }
                    Button(
                        onClick = onTestConnection,
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.Accent, contentColor = Palette.OnAccent),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        if (view.testing) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = Palette.OnAccent, strokeWidth = 2.dp)
                        } else {
                            Text(SettingsCopy.TEST_CONNECTION, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                view.rows?.let { ResultCard(it, header) }
            }
            Section(SettingsCopy.SECTION_KEYS) {
                Card {
                    Text(SettingsCopy.PHONE_KEY, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(SettingsCopy.PHONE_KEY_HELPER, color = Palette.Muted, fontSize = 13.sp)
                    CodeBox(view.keyLine ?: "")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f).height(44.dp)) { Text(SettingsCopy.COPY, maxLines = 1) }
                        OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f).height(44.dp)) { Text(SettingsCopy.SHARE, maxLines = 1) }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
                    Text(SettingsCopy.TRUSTED_KEY, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(SettingsCopy.TRUSTED_KEY_HELPER, color = Palette.Muted, fontSize = 13.sp)
                    CodeBox(form.trustedKeyText)
                    TextButton(
                        onClick = onForget,
                        enabled = form.canForget,
                        colors = ButtonDefaults.textButtonColors(contentColor = Palette.Danger, disabledContentColor = Palette.Danger),
                        modifier = Modifier.alpha(if (form.canForget) 1f else DISABLED_ALPHA),
                    ) { Text(SettingsCopy.FORGET_HOST_KEY) }
                }
            }
            Section(SettingsCopy.SECTION_UPLOADS) {
                Card {
                    CheckRow(SettingsCopy.ALLOW_MOBILE_DATA, SettingsCopy.ALLOW_MOBILE_DATA_HELPER, view.allowMobileData, onAllowMobileData)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
                    GrantRow(SettingsCopy.BATTERY, SettingsCopy.BATTERY_HELPER, batteryOn, batteryLabel, onBatteryTurnOn)
                }
            }
            Section(SettingsCopy.SECTION_PHONE) {
                Card {
                    val label = if (manageMediaOn) SettingsCopy.BATTERY_ON else SettingsCopy.BATTERY_TURN_ON
                    GrantRow(SettingsCopy.MANAGE_MEDIA, SettingsCopy.MANAGE_MEDIA_HELPER, manageMediaOn, label, onManageMediaTurnOn)
                }
            }
            Section(SettingsCopy.SECTION_YOUTUBE_MODE) {
                Card {
                    CheckRow(SettingsCopy.TAG_PHOTOS, SettingsCopy.TAG_PHOTOS_HELPER, view.tagPhotos, onTagPhotos)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
                    AutoOffRow(form.autoOffDelay, form.autoOffLabel, onAutoOff)
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title.uppercase(), color = Palette.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun CodeBox(text: String) {
    Text(
        text, color = CodeColor, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
        modifier = Modifier.fillMaxWidth().background(InputFill, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun Field(
    label: String,
    initial: String,
    helper: String?,
    error: String?,
    field: SettingsField,
    onChanged: (SettingsField, String) -> Unit,
    onFocusLost: (SettingsField) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    var text by remember { mutableStateOf(initial) }
    var hadFocus by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = LabelColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        BasicTextField(
            value = text,
            onValueChange = { text = it; onChanged(field, it) },
            singleLine = true,
            textStyle = TextStyle(color = Palette.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier.fillMaxWidth().onFocusChanged {
                if (hadFocus && !it.isFocused) onFocusLost(field)
                hadFocus = it.isFocused
            },
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().height(48.dp)
                        .background(InputFill, RoundedCornerShape(10.dp))
                        .border(BorderStroke(1.dp, if (error != null) Palette.Danger else Palette.Border), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { inner() }
            },
        )
        error?.let { Text(it, color = Palette.Danger, fontSize = 12.sp) }
        helper?.let { Text(it, color = Palette.Muted, fontSize = 12.sp) }
    }
}

@Composable
private fun ResultCard(rows: List<ProbeRow>, header: () -> String?) {
    var title by remember { mutableStateOf(header()) }
    LaunchedEffect(rows) {
        while (true) {
            title = header()
            delay(HEADER_REFRESH_MS)
        }
    }
    Card {
        title?.let { Text(it, color = Palette.Muted, fontSize = 13.sp) }
        rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val icon = if (row.mark == ColorToken.SUCCESS) R.drawable.ic_picker_check else R.drawable.ic_widget_warning
                Icon(painterResource(icon), null, tint = TokenColors.color(row.mark), modifier = Modifier.size(18.dp))
                Text(row.label, color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                row.detail?.let { Text(it, color = TokenColors.color(row.detailColor), fontSize = 14.sp) }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, helper: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Column(Modifier.weight(1f)) {
            Text(label, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(helper, color = Palette.Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun AutoOffRow(current: AutoOffDelay, currentLabel: String, onSelect: (AutoOffDelay) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(SettingsCopy.AUTO_OFF, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(SettingsCopy.AUTO_OFF_HELPER, color = Palette.Muted, fontSize = 13.sp)
        Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Box(
                Modifier.fillMaxWidth().height(48.dp).background(InputFill, RoundedCornerShape(10.dp))
                    .border(BorderStroke(1.dp, Palette.Border), RoundedCornerShape(10.dp))
                    .clickable { open = true }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Text(currentLabel, color = Palette.Text, fontSize = 15.sp) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                SettingsState.AUTO_OFF_OPTIONS.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(SettingsState.autoOffLabel(option), color = if (option == current) Palette.Accent else Palette.Text)
                        },
                        onClick = { open = false; onSelect(option) },
                    )
                }
            }
        }
    }
}

/** A special access the user grants in system settings: "On" once granted, otherwise a button that opens the grant screen. */
@Composable
private fun GrantRow(title: String, helper: String, on: Boolean, label: String, onTurnOn: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(helper, color = Palette.Muted, fontSize = 13.sp)
        }
        if (on) {
            Text(label, color = Palette.Success, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        } else {
            OutlinedButton(onClick = onTurnOn) { Text(label) }
        }
    }
}
