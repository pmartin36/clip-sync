package dev.clipsync.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.clipsync.R
import dev.clipsync.platform.Thumbnails
import dev.clipsync.ui.theme.Palette
import dev.clipsync.ui.theme.TokenColors
import dev.clipsync.ui.theme.WordmarkFont
import dev.clipsync.status.StatusColumn
import dev.clipsync.status.StatusText
import dev.clipsync.status.WidgetAction

private val HighlightFill = Color(0xFF1A1E24)
private val TrackColor = Color(0xFF33383F)
private val FileTileBorder = Color(0xFF2C3036)
private val ChipScrim = Color(0x99000000)
private val PlayBrush = Brush.linearGradient(listOf(Palette.PlayStart, Palette.PlayEnd))
private val StopBrush = Brush.linearGradient(listOf(Palette.StopStart, Palette.StopEnd))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainState,
    thumbnails: Thumbnails,
    onSettings: () -> Unit,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onProject: () -> Unit,
    onStatus: (WidgetAction) -> Unit,
    onRefresh: () -> Unit,
    onRowTap: (LibraryRow) -> Unit,
    onAction: (LibraryRow, RowAction) -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onFreeUpSpace: () -> Unit,
    onConfirmPhone: () -> Unit,
    onCancelPhone: () -> Unit,
    onDismissNotice: () -> Unit,
    onAddClips: () -> Unit,
    banner: MediaBanner?,
    onBannerAction: (BannerAction) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Palette.Background).systemBarsPadding()) {
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                item { AppBar(state.pill, onSettings) }
                banner?.let { item { MediaBannerView(it, onBannerAction) } }
                item { ModeCard(state, onPlay, onStop, onProject, onStatus) }
                item { LibraryHeaderRow(state.library, onFreeUpSpace) }
                state.library.note?.let { note ->
                    item {
                        Text(note.text, color = TokenColors.color(note.color), fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                }
                state.library.groups.forEach { group ->
                    item {
                        Text(group.label.uppercase(), color = Palette.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp))
                    }
                    items(group.items) { row -> LibraryRowView(row, thumbnails, onRowTap, onAction) }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 24.dp).height(56.dp)
                .clip(RoundedCornerShape(16.dp)).background(PlayBrush).clickable(onClick = onAddClips)
                .padding(start = 16.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_main_add), null, tint = Color.White, modifier = Modifier.size(20.dp))
            Text(MainCopy.ADD_CLIPS, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
        }
    }
    state.deletePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = onCancelDelete,
            text = { Text(prompt.text) },
            confirmButton = { TextButton(onClick = onConfirmDelete) { Text(MainCopy.DELETE) } },
            dismissButton = { TextButton(onClick = onCancelDelete) { Text(MainCopy.CANCEL) } },
        )
    }
    state.phonePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = onCancelPhone,
            text = { Text(prompt.text) },
            confirmButton = { TextButton(onClick = onConfirmPhone) { Text(MainCopy.DELETE) } },
            dismissButton = { TextButton(onClick = onCancelPhone) { Text(MainCopy.CANCEL) } },
        )
    }
    state.notice?.let { text ->
        AlertDialog(
            onDismissRequest = onDismissNotice,
            text = { Text(text) },
            confirmButton = { TextButton(onClick = onDismissNotice) { Text(MainCopy.OK) } },
        )
    }
}

@Composable
private fun MediaBannerView(banner: MediaBanner, onBannerAction: (BannerAction) -> Unit) {
    val c = TokenColors.color(banner.color)
    Surface(
        color = Palette.Surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_main_warning), MainCopy.MEDIA_WARNING, tint = c, modifier = Modifier.size(20.dp))
            Text(banner.text, color = c, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            TextButton(onClick = { onBannerAction(banner.action) }) {
                Text(banner.actionLabel, color = c, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun AppBar(pill: StatusText, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            MainCopy.TITLE.uppercase(), color = Palette.Text, fontSize = 16.sp, fontFamily = WordmarkFont,
            fontWeight = FontWeight.SemiBold, letterSpacing = 0.32.em, modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        val pillColor = TokenColors.color(pill.color)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(pillColor))
            Text(pill.text, color = pillColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_picker_settings), MainCopy.SETTINGS, tint = Palette.Text)
        }
    }
}

@Composable
private fun ModeCard(state: MainState, onPlay: () -> Unit, onStop: () -> Unit, onProject: () -> Unit, onStatus: (WidgetAction) -> Unit) {
    Surface(
        color = Palette.Surface,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            val on = state.modeOn
            IconButton(
                onClick = if (on) onStop else onPlay,
                modifier = Modifier.size(64.dp).clip(CircleShape).background(if (on) StopBrush else PlayBrush),
            ) {
                Icon(
                    painterResource(if (on) R.drawable.ic_widget_stop else R.drawable.ic_widget_play),
                    if (on) MainCopy.STOP_MODE else MainCopy.START_MODE,
                    tint = Color.White,
                    modifier = Modifier.size(if (on) 27.dp else 34.dp),
                )
            }
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f).clickable(onClick = onProject), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(state.projectHeading, color = Palette.Label, fontSize = 10.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.12.em)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(state.projectLabel, color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Icon(painterResource(R.drawable.ic_widget_chevron), null, tint = Palette.Muted, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.width(1.dp).height(52.dp).background(Palette.Divider))
            Spacer(Modifier.width(12.dp))
            StatusColumnView(state.column, Modifier.weight(1f).clickable(enabled = state.statusAction != WidgetAction.NONE) {
                onStatus(state.statusAction)
            })
        }
    }
}

@Composable
private fun StatusColumnView(col: StatusColumn, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (col.recordingDot) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.Record))
                Spacer(Modifier.width(6.dp))
            }
            Text(col.main.text, color = TokenColors.color(col.main.color), fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        val pct = col.progressPercent
        val sub = col.sub
        if (pct != null) {
            LinearProgressIndicator(progress = { pct / 100f }, color = Palette.Accent, trackColor = TrackColor,
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp))
        } else if (sub != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (col.check) {
                    Icon(painterResource(R.drawable.ic_picker_check), null, tint = Palette.Success, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(sub.text, color = TokenColors.color(sub.color), fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LibraryHeaderRow(library: Library, onFreeUpSpace: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, top = 24.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(MainCopy.IN_THIS_PROJECT, color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if ((library.header?.freeableCount ?: 0) > 0) {
                TextButton(onClick = onFreeUpSpace) { Text(MainCopy.FREE_UP_SPACE, color = Palette.Accent, fontWeight = FontWeight.SemiBold) }
            }
        }
        library.header?.let { Text(it.text, color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp)) }
    }
}

@Composable
private fun LibraryRowView(row: LibraryRow, thumbnails: Thumbnails, onTap: (LibraryRow) -> Unit, onAction: (LibraryRow, RowAction) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 76.dp).clip(RoundedCornerShape(16.dp))
            .background(if (row.highlighted) HighlightFill else Color.Transparent)
            .clickable { onTap(row) }.padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Thumb(row, thumbnails)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.name, color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(row.meta, color = Palette.Muted, fontSize = 12.sp)
            Text(row.label.text, color = TokenColors.color(row.label.color), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            row.progressPercent?.let {
                LinearProgressIndicator(progress = { it / 100f }, color = Palette.Accent, trackColor = TrackColor,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                Icon(painterResource(R.drawable.ic_main_more), MainCopy.moreActions(row.name), tint = Palette.Muted)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                row.actions.forEach { action ->
                    DropdownMenuItem(text = { Text(MainCopy.label(action)) }, onClick = { menuOpen = false; onAction(row, action) })
                }
            }
        }
    }
}

@Composable
private fun Thumb(row: LibraryRow, thumbnails: Thumbnails) {
    val shape = RoundedCornerShape(10.dp)
    if (row.remoteOnly || row.contentUri == null) {
        Surface(color = Palette.Surface, shape = shape, border = BorderStroke(1.dp, FileTileBorder), modifier = Modifier.size(width = 80.dp, height = 56.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_main_file), null, tint = Palette.Muted)
            }
        }
        return
    }
    val bitmap by produceState<Bitmap?>(null, row.contentUri) { value = thumbnails.load(row.contentUri) }
    Box(Modifier.size(width = 80.dp, height = 56.dp).clip(shape).background(Palette.Surface)) {
        bitmap?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        row.duration?.let {
            Text(it, color = Palette.Text, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                .clip(RoundedCornerShape(4.dp)).background(ChipScrim).padding(horizontal = 4.dp))
        }
    }
}
