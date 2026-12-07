package dev.clipsync.gallery

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clipsync.R
import dev.clipsync.data.ProjectName
import dev.clipsync.picker.PickerState
import dev.clipsync.picker.ProjectPickerContent
import dev.clipsync.platform.Thumbnails
import dev.clipsync.ui.theme.Palette
import java.time.LocalDate

private val ChipScrim = Color(0x99000000)

@Composable
fun GalleryScreen(
    view: GalleryView,
    sheet: PickerState?,
    thumbnails: Thumbnails,
    onBack: () -> Unit,
    onOpenSheet: () -> Unit,
    onCloseSheet: () -> Unit,
    onFilters: (GalleryFilters) -> Unit,
    onToggle: (Long) -> Unit,
    onToggleDay: (LocalDate) -> Unit,
    onPick: (ProjectName) -> Unit,
    onCreate: (ProjectName) -> Unit,
    onAdd: () -> Unit,
) {
    val state = view.state
    Box(Modifier.fillMaxSize().background(Palette.Background).systemBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            AppBar(state.target, onBack, onOpenSheet)
            FilterRow(state.filters, onFilters)
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 96.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                view.days.forEach { day ->
                    item(key = "day-${day.day}", span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(day.label, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onToggleDay(day.day) }) { Text(day.actionLabel, color = Palette.Accent) }
                        }
                    }
                    items(day.tiles, key = { it.item.mediaStoreId }) { tile -> Tile(tile, thumbnails, onToggle) }
                }
            }
        }
        state.buttonText?.let {
            Button(
                onClick = onAdd,
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Accent, contentColor = Palette.OnAccent),
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp).height(52.dp),
            ) { Text(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
    if (view.sheetOpen && sheet != null) TargetSheet(sheet, view.state.target, onCloseSheet, onPick, onCreate)
}

@Composable
private fun AppBar(target: ProjectName?, onBack: () -> Unit, onOpenSheet: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_settings_back), GalleryCopy.BACK, tint = Palette.Text)
        }
        Row(
            Modifier.weight(1f).clickable(onClick = onOpenSheet).padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                target?.value ?: GalleryCopy.NO_TARGET, color = Palette.Text, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Icon(painterResource(R.drawable.ic_widget_chevron), null, tint = Palette.Muted)
        }
    }
}

@Composable
private fun FilterRow(filters: GalleryFilters, onFilters: (GalleryFilters) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(filters.videos, { onFilters(filters.copy(videos = it)) })
        Text(GalleryCopy.VIDEOS, color = Palette.Text, fontSize = 14.sp)
        Checkbox(filters.photos, { onFilters(filters.copy(photos = it)) })
        Text(GalleryCopy.PHOTOS, color = Palette.Text, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(GalleryCopy.HIDE_SYNCED, color = Palette.Text, fontSize = 14.sp)
        Spacer(Modifier.width(8.dp))
        Switch(filters.hideSynced, { onFilters(filters.copy(hideSynced = it)) })
    }
}

@Composable
private fun Tile(tile: GalleryTile, thumbnails: Thumbnails, onToggle: (Long) -> Unit) {
    val uri = tile.item.contentUri
    val bitmap by produceState<Bitmap?>(null, uri) { value = thumbnails.load(uri) }
    val frame = if (tile.selected) Modifier.border(3.dp, Palette.Accent) else Modifier
    Box(Modifier.aspectRatio(1f).background(Palette.Surface).then(frame).clickable(enabled = tile.selectable) { onToggle(tile.item.mediaStoreId) }) {
        bitmap?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (tile.selected) {
            Box(
                Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp).clip(CircleShape).background(Palette.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_picker_check), GalleryCopy.SELECTED, tint = Palette.OnAccent, modifier = Modifier.size(14.dp))
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                tile.badge?.let { badge ->
                    Row(
                        Modifier.clip(RoundedCornerShape(4.dp)).background(ChipScrim).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (badge.showCheck) {
                            Icon(painterResource(R.drawable.ic_picker_check), null, tint = Palette.Text, modifier = Modifier.size(12.dp))
                        }
                        Text(badge.text, color = Palette.Text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    }
                }
            }
            tile.duration?.let {
                Text(it, color = Palette.Text, fontSize = 11.sp, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(ChipScrim).padding(horizontal = 4.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TargetSheet(
    sheet: PickerState,
    target: ProjectName?,
    onDismiss: () -> Unit,
    onPick: (ProjectName) -> Unit,
    onCreate: (ProjectName) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Palette.Surface) {
        Column(Modifier.imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(GalleryCopy.SHEET_TITLE, color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            ProjectPickerContent(
                state = sheet.copy(fieldText = text),
                selection = target,
                onFieldTextChange = { text = it },
                onCreate = onCreate,
                onPick = onPick,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}
