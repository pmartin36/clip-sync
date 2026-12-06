package dev.clipsync.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clipsync.R
import dev.clipsync.data.ProjectName
import dev.clipsync.ui.theme.Palette

private val HandleColor = Color(0xFF5A6068)

@Composable
fun PickerSheet(
    state: PickerState,
    onFieldTextChange: (String) -> Unit,
    onCreate: (ProjectName) -> Unit,
    onPick: (ProjectName) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val live = state.copy(fieldText = text)
    val selection = state.rows.firstOrNull { it.selected }?.name
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Spacer(
            Modifier.weight(1f).fillMaxWidth()
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        )
        Surface(
            color = Palette.Surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            modifier = Modifier.fillMaxWidth().height(600.dp),
        ) {
            Column(
                Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp)
                        .background(HandleColor, RoundedCornerShape(2.dp)),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(PickerCopy.HEADER, color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text(live.subtitle, color = Palette.Muted, fontSize = 13.sp)
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_picker_settings),
                            contentDescription = PickerCopy.SETTINGS,
                            tint = Palette.Text,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                ProjectPickerContent(
                    state = live,
                    selection = selection,
                    onFieldTextChange = {
                        text = it
                        onFieldTextChange(it)
                    },
                    onCreate = onCreate,
                    onPick = onPick,
                    modifier = Modifier.weight(1f),
                )
                Text(PickerCopy.FOOTER, color = Palette.Muted, fontSize = 12.sp)
            }
        }
    }
}
