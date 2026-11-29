package com.jason.cleandialer

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.ImageView
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// Loading pictures without any extra library
// ---------------------------------------------------------------------------------------------

/** Reads a picture from [uri], shrunk so its longest side is about [maxPx]. */
fun decodeBitmap(context: Context, uri: Uri, maxPx: Int, applyRotation: Boolean): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val degrees = if (applyRotation) MmsMedia.orientationDegrees(context, uri) else 0
        if (degrees == 0) bitmap else {
            val m = Matrix()
            m.postRotate(degrees.toFloat())
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
        }
    } catch (e: Throwable) {
        null
    }
}

@Composable
fun rememberBitmap(uri: Uri, maxPx: Int, applyRotation: Boolean = false): ImageBitmap? {
    val context = LocalContext.current
    val state = produceState<ImageBitmap?>(null, uri, maxPx) {
        value = withContext(Dispatchers.IO) { decodeBitmap(context, uri, maxPx, applyRotation)?.asImageBitmap() }
    }
    return state.value
}

private class LoadedGif(val drawable: Drawable, val ratio: Float)

/** A picture of a received message. GIFs move. */
@Composable
fun PartImage(part: MmsPart, width: Dp?, modifier: Modifier = Modifier, fit: Boolean = false, onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val clickable = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    if (part.isGif && Build.VERSION.SDK_INT >= 28) {
        val gif = produceState<LoadedGif?>(null, part.id) {
            value = withContext(Dispatchers.IO) {
                try {
                    var ratio = 1f
                    val source = ImageDecoder.createSource(context.contentResolver, part.uri)
                    val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                        val w = info.size.width
                        val h = info.size.height
                        if (h > 0) ratio = w.toFloat() / h
                        val longest = maxOf(w, h)
                        if (longest > 640) {
                            val scale = 640f / longest
                            decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                        }
                    }
                    LoadedGif(drawable, ratio.coerceIn(0.5f, 2f))
                } catch (e: Throwable) {
                    null
                }
            }
        }.value
        if (gif == null) {
            Placeholder(width, modifier.then(clickable))
        } else {
            val sizeModifier = if (width != null) Modifier.width(width).aspectRatio(gif.ratio) else Modifier.fillMaxSize()
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply { scaleType = if (fit) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP }
                },
                update = { view ->
                    view.setImageDrawable(gif.drawable)
                    (gif.drawable as? AnimatedImageDrawable)?.let {
                        it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        it.start()
                    }
                },
                modifier = sizeModifier.then(modifier).then(clickable),
            )
        }
        return
    }

    val bitmap = rememberBitmap(part.uri, if (fit) 2048 else 720)
    if (bitmap == null) {
        Placeholder(width, modifier.then(clickable))
    } else if (width != null) {
        val ratio = (bitmap.width.toFloat() / bitmap.height).coerceIn(0.5f, 2f)
        Image(
            bitmap, null,
            modifier = Modifier.width(width).aspectRatio(ratio).then(modifier).then(clickable),
            contentScale = ContentScale.Crop,
        )
    } else {
        Image(
            bitmap, null,
            modifier = Modifier.fillMaxSize().then(modifier).then(clickable),
            contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
        )
    }
}

@Composable
private fun Placeholder(width: Dp?, modifier: Modifier) {
    val base = if (width != null) Modifier.width(width).height(width * 0.7f) else Modifier.fillMaxSize()
    Box(base.then(modifier).background(colors.surface))
}

/** Small preview of a picked picture in the composer. */
@Composable
fun UriThumb(uri: Uri, size: Dp) {
    val bitmap = rememberBitmap(uri, 256, applyRotation = true)
    if (bitmap == null) {
        Box(Modifier.size(size).background(colors.surface))
    } else {
        Image(bitmap, null, Modifier.size(size), contentScale = ContentScale.Crop)
    }
}

// ---------------------------------------------------------------------------------------------
// Pieces of a picture message inside a chat bubble
// ---------------------------------------------------------------------------------------------

fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
    else -> String.format("%.1f MB", bytes / 1048576.0)
}

/** A file or other non-picture part: icon, name and tap to open. */
@Composable
fun FileTile(part: MmsPart, mine: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (mine) colors.accent else colors.key)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.AttachFile, null, tint = if (mine) Color.White else colors.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            part.name ?: "Attachment",
            color = if (mine) Color.White else colors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(170.dp),
        )
    }
}

/** A picture message that has not been downloaded yet (or is downloading now). */
@Composable
fun DownloadTile(size: Long, note: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val busy = note == MmsNotes.DOWNLOADING
    Row(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.key)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(colors.accent),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Download, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.width(190.dp)) {
            Text(
                if (busy) "Downloading…" else "Picture message" + formatSize(size).let { if (it.isEmpty()) "" else " · $it" },
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    busy -> "Please wait"
                    note != null -> "$note Tap to try again."
                    else -> "Tap to download"
                },
                color = if (note != null && !busy) colors.red else colors.secondary,
                fontSize = 13.sp,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Composer: attachment strip and sticker sheet
// ---------------------------------------------------------------------------------------------

@Composable
fun AttachmentStrip(picked: List<Attachment>, onRemove: (Attachment) -> Unit) {
    LazyRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(picked, key = { it.uri.toString() }) { item ->
            Box(Modifier.size(72.dp)) {
                Box(Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(colors.surface), contentAlignment = Alignment.Center) {
                    if (item.mime.startsWith("image/")) {
                        UriThumb(item.uri, 72.dp)
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(4.dp)) {
                            Icon(Icons.Filled.AttachFile, null, tint = colors.accent, modifier = Modifier.size(24.dp))
                            Text(item.name, color = colors.text, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC000000))
                        .clickable { onRemove(item) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Remove", tint = Color.White, modifier = Modifier.size(14.dp)) }
            }
        }
    }
}

private val STICKERS = listOf(
    "😀", "😂", "🤣", "😍", "😘", "😎", "🥳", "🤩", "😭", "😡", "🥺", "😴",
    "🤔", "🙄", "😅", "😇", "🤗", "🤝", "👍", "👎", "👏", "🙏", "💪", "👋",
    "❤️", "💔", "🔥", "✨", "🎉", "🎂", "🎁", "💯", "✅", "❌", "⭐", "💰",
    "🍕", "🍔", "🍟", "☕", "🍺", "🍰", "🍎", "🥭", "🌹", "🌞", "🌙", "🌈",
    "⚽", "🏀", "🎵", "📞", "🚗", "✈️", "🏠", "🐶", "🐱", "🦁", "🐘", "🐒",
)

/** Bottom sheet of emoji stickers. Tapping one adds it to the message as a picture. */
@Composable
fun StickerSheet(onPick: (String) -> Unit, onFromPhone: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onClose() },
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(colors.surface)
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Stickers", color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(
                    "From my phone",
                    color = colors.accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onFromPhone).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                modifier = Modifier.fillMaxWidth().height(250.dp),
            ) {
                items(STICKERS) { emoji ->
                    Box(
                        Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable { onPick(emoji) },
                        contentAlignment = Alignment.Center,
                    ) { Text(emoji, fontSize = 30.sp) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Full screen viewer and saving
// ---------------------------------------------------------------------------------------------

@Composable
fun ImageViewer(part: MmsPart, onClose: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        PartImage(part, width = null, fit = true, onClick = onClose)
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GlassCircle(Icons.Filled.Close, "Close", onClick = onClose)
            Text(
                "Save",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x66FFFFFF))
                    .clickable { saveToGallery(context, part) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
}

/** Saves a received picture to the phone's Pictures folder. */
fun saveToGallery(context: Context, part: MmsPart) {
    if (Build.VERSION.SDK_INT < 29) {
        Toast.makeText(context, "Saving pictures needs Android 10 or newer", Toast.LENGTH_LONG).show()
        return
    }
    try {
        val bytes = MmsRepo.readPart(context, part) ?: throw IllegalStateException("unreadable")
        val name = part.name ?: "picture_${System.currentTimeMillis()}.jpg"
        val values = ContentValues()
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name)
        values.put(MediaStore.Images.Media.MIME_TYPE, part.contentType)
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Messages")
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("no uri")
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        Toast.makeText(context, "Saved to Pictures/Messages", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "Could not save this picture", Toast.LENGTH_SHORT).show()
    }
}
