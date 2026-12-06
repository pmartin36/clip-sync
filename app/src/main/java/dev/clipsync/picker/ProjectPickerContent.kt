package dev.clipsync.picker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clipsync.R
import dev.clipsync.data.ProjectName
import dev.clipsync.ui.theme.Palette

private val LabelColor = Color(0xFFC3C9D0)
private val InputFill = Color(0xFF15181B)
private val DividerColor = Color(0xFF2C3036)
private val SelectedFill = Color(0xFF243149)
private val SelectedDetail = Color(0xFFB4BBC3)

@Composable
fun ProjectPickerContent(
    state: PickerState,
    selection: ProjectName?,
    onFieldTextChange: (String) -> Unit,
    onCreate: (ProjectName) -> Unit,
    onPick: (ProjectName) -> Unit,
    modifier: Modifier = Modifier,
) {
    val create = { state.createName?.let(onCreate); Unit }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(PickerCopy.FIELD_LABEL, color = LabelColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = state.fieldText,
                    onValueChange = onFieldTextChange,
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.Text, fontSize = 16.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { create() }),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box(
                            Modifier.fillMaxWidth().height(48.dp)
                                .background(InputFill, RoundedCornerShape(12.dp))
                                .border(BorderStroke(1.dp, Palette.Border), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (state.fieldText.isEmpty()) {
                                Text(PickerCopy.FIELD_PLACEHOLDER, color = Palette.Muted, fontSize = 16.sp)
                            }
                            inner()
                        }
                    },
                )
                Button(
                    onClick = create,
                    enabled = state.canCreate,
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Accent,
                        contentColor = Palette.OnAccent,
                    ),
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(PickerCopy.CREATE, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            state.helper?.let { Text(it, color = Palette.Muted, fontSize = 12.sp) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(state.rows, key = { it.name.value }) { row ->
                val current = row.name == selection
                Row(
                    Modifier.fillMaxWidth().height(60.dp)
                        .background(if (current) SelectedFill else Color.Transparent, RoundedCornerShape(14.dp))
                        .clickable { onPick(row.name) }
                        .padding(start = if (current) 12.dp else 44.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (current) {
                        Icon(
                            painterResource(R.drawable.ic_picker_check),
                            contentDescription = PickerCopy.CURRENT_PROJECT,
                            tint = Palette.Accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            row.name.value,
                            color = Palette.Text,
                            fontSize = 15.sp,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                        )
                        Text(row.detail, color = if (current) SelectedDetail else Palette.Muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
