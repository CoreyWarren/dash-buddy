package com.coreywarren.dashbuddy

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

@Suppress("DEPRECATION")
@Composable
fun ImportScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { YtImport.download(ctx) }
    BackHandler(onBack = onClose)
    // Checks again each time you come back from Settings.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) YtImport.checkNetwork()
        }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }

    val phase = YtImport.phase
    val canEditList = phase == YtPhase.Ready
    val chosen = YtImport.entries.count { YtImport.skip[it.id] != true }

    fun startDownload() {
        val needsAsk = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsAsk) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else YtImport.download(ctx)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("YouTube import", left = { IconBtn(Icons.Filled.ArrowBack, "Back", onClick = onClose) })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Spacer(Modifier.height(12.dp))
                if (Library.treeUri == null) {
                    Panel(Pal.Red) { Cond("Choose your music folder in Library first", 20.sp, color = Pal.RedInk, maxLines = 2) }
                }
                // Link box
                BasicTextField(
                    YtImport.url, { YtImport.url = it },
                    singleLine = true,
                    enabled = !YtImport.busy,
                    textStyle = TextStyle(fontFamily = Barlow, fontSize = 17.sp, color = Pal.Ink),
                    cursorBrush = SolidColor(Pal.Ink),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Pal.White)
                        .border(2.dp, Pal.Border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                    decorationBox = { inner ->
                        Box {
                            if (YtImport.url.isEmpty()) Body("Playlist or song link", 17.sp)
                            inner()
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({
                        clipboard.getText()?.text?.let { t -> YtImport.url = YtImport.extractUrl(t) ?: t.trim() }
                    }, Modifier.weight(1f)) { Ic(Icons.Filled.ContentPaste, 22.dp); Cond("Paste", 19.sp) }
                    DButton({ YtImport.find(ctx) }, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                        Ic(Icons.Filled.Search, 22.dp); Cond("Find songs", 19.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                when (phase) {
                    YtPhase.Preparing, YtPhase.Listing -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Pal.Ink, strokeWidth = 3.dp)
                        Spacer(Modifier.width(10.dp))
                        Body(YtImport.message, 16.sp, color = Pal.Ink)
                    }
                    YtPhase.Error -> Body(YtImport.message, 16.sp, color = Pal.RedInk)
                    else -> if (YtImport.message.isNotBlank() && phase != YtPhase.Done) {
                        Body(YtImport.message, 15.sp, color = if (YtImport.message == YtImport.NO_NETWORK) Pal.RedInk else Pal.Dim)
                    }
                }
                if (YtImport.message == YtImport.NO_NETWORK) {
                    Spacer(Modifier.height(10.dp))
                    Panel(Pal.Red) {
                        Cond("Settings → Apps → Dash Buddy → Permissions → Network → Allow", 18.sp, color = Pal.Ink, maxLines = 3)
                        Spacer(Modifier.height(10.dp))
                        DButton({
                            ctx.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) { Cond("Open Dash Buddy's settings", 19.sp) }
                    }
                }
            }

            if (YtImport.entries.isNotEmpty() && phase != YtPhase.Error && phase != YtPhase.Listing) {
                item {
                    Spacer(Modifier.height(6.dp))
                    Panel(Pal.Red) {
                        Cond(YtImport.listTitle.ifBlank { "Song" }, 22.sp, color = Pal.Ink, maxLines = 2)
                        Body("${YtImport.entries.size} songs · $chosen chosen", 15.sp)
                        SectionLabel("Save into folder")
                        BasicTextField(
                            YtImport.folderName, { YtImport.folderName = it },
                            singleLine = true, enabled = canEditList,
                            textStyle = TextStyle(fontFamily = Barlow, fontSize = 18.sp, color = Pal.Ink),
                            cursorBrush = SolidColor(Pal.Ink),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Pal.White)
                                .border(1.dp, Pal.Border, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        )
                        if (canEditList && YtImport.entries.size > 1) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Chip("All", chosen == YtImport.entries.size, Modifier.weight(1f)) { YtImport.skip.clear() }
                                Chip("None", chosen == 0, Modifier.weight(1f)) { YtImport.entries.forEach { YtImport.skip[it.id] = true } }
                            }
                        }
                    }
                }

                when (phase) {
                    YtPhase.Ready -> item {
                        DButton({ startDownload() }, Modifier.fillMaxWidth(), bg = Pal.Red, fg = Pal.White, border = Pal.Red, minHeight = 64.dp) {
                            Ic(Icons.Filled.Download, 26.dp); Cond("Download $chosen songs", 22.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    YtPhase.Preparing, YtPhase.Downloading -> item {
                        Panel(Pal.Ink) {
                            Cond(
                                if (YtImport.total > 0) "Song ${YtImport.current} of ${YtImport.total}" else "Getting ready…",
                                22.sp, color = Pal.Ink,
                            )
                            Body(YtImport.currentTitle, 15.sp, maxLines = 1)
                            Spacer(Modifier.height(10.dp))
                            val overall = if (YtImport.total == 0) 0f
                            else ((YtImport.current - 1).coerceAtLeast(0) + YtImport.songProgress) / YtImport.total
                            LinearProgressIndicator(
                                progress = { overall },
                                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                                color = Pal.Red, trackColor = Pal.Line,
                            )
                            Spacer(Modifier.height(10.dp))
                            DButton({ YtImport.cancel() }, Modifier.fillMaxWidth(), minHeight = 48.dp) { Cond("Stop", 19.sp) }
                        }
                    }
                    YtPhase.Done -> item {
                        Panel(Pal.Green) {
                            Cond(YtImport.message, 20.sp, color = Pal.GreenInk, maxLines = 3)
                            Spacer(Modifier.height(10.dp))
                            DButton(onClose, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                                Cond("Open Library", 20.sp)
                            }
                        }
                    }
                    else -> {}
                }

                items(YtImport.entries, key = { it.id }) { e ->
                    val on = YtImport.skip[e.id] != true
                    StripeRow(
                        if (on) Pal.Green else Pal.Border,
                        e.title,
                        listOfNotNull(e.artist.ifBlank { null }, if (e.durationSec > 0) fmt(e.durationSec * 1000L) else null).joinToString(" · "),
                        onClick = { if (canEditList) YtImport.skip[e.id] = on },
                        leading = {
                            Icon(
                                if (on) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank, null,
                                Modifier.size(28.dp), tint = if (on) Pal.Green else Pal.Dim,
                            )
                        },
                    )
                }
            }

            item {
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Body(if (YtImport.ytdlpVersion.isNotBlank()) "yt-dlp ${YtImport.ytdlpVersion}" else "yt-dlp", 13.sp, Modifier.weight(1f))
                    DButton({ YtImport.update(ctx) }, minHeight = 44.dp) {
                        if (YtImport.updating) CircularProgressIndicator(Modifier.size(18.dp), color = Pal.Ink, strokeWidth = 2.dp)
                        Cond("Update yt-dlp", 16.sp)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
