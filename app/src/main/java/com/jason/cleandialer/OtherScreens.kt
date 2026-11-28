package com.jason.cleandialer

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.VoicemailContract
import android.telecom.TelecomManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// Favorites
// ---------------------------------------------------------------------------------------------

/** Stars or un-stars a contact in the phone's own Contacts, which is what "Favorites" is built from. */
fun setStarred(context: Context, contactId: Long, starred: Boolean): Boolean {
    val values = ContentValues().apply { put(ContactsContract.Contacts.STARRED, if (starred) 1 else 0) }
    val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, contactId.toString())
    return try {
        context.contentResolver.update(uri, values, null, null) > 0
    } catch (e: Exception) {
        false
    }
}

/**
 * Favorites = starred contacts. "Edit" shows a remove button on each row, "+" lets you pick a contact to add.
 * [onChanged] reloads the contact list after a star is added or removed.
 */
@Composable
fun FavoritesScreen(contacts: List<Contact>, onChanged: () -> Unit, onOpenContact: (Contact) -> Unit) {
    val context = LocalContext.current
    val callStarter = rememberCallStarter()
    val favorites = contacts.filter { it.starred }.distinctBy { it.id }
    var editing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                if (editing) "Done" else "Edit",
                color = colors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(50))
                    .background(colors.surface)
                    .clickable { editing = !editing }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
            Text(
                "Favorites",
                color = colors.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center),
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .clickable { picking = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Add, "Add favorite", tint = colors.text) }
        }

        if (favorites.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No favorites yet.\nTap + to add someone.",
                    color = colors.secondary,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 40.dp),
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 120.dp)) {
                items(favorites, key = { it.id }) { c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { if (!editing) callStarter(c.number) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (editing) {
                            Icon(
                                Icons.Filled.RemoveCircle, "Remove ${c.name}", tint = colors.red,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clickable {
                                        if (setStarred(context, c.id, false)) onChanged()
                                        else Toast.makeText(context, "Could not remove", Toast.LENGTH_SHORT).show()
                                    },
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        Avatar(c.name, c.photoUri, 52.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                c.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(c.label, color = colors.secondary, fontSize = 15.sp)
                        }
                        if (!editing) {
                            Icon(
                                Icons.Outlined.Info, "Contact info", tint = colors.accent,
                                modifier = Modifier.size(28.dp).clickable { onOpenContact(c) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (picking) {
        var query by remember { mutableStateOf("") }
        val candidates = contacts
            .distinctBy { it.id }
            .filter { !it.starred }
            .filter { query.isBlank() || it.name.contains(query, true) || it.number.contains(query) }
            .sortedBy { it.name.lowercase() }

        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Add to Favorites") },
            text = {
                Column {
                    SearchBar(query) { query = it }
                    LazyColumn(Modifier.height(340.dp)) {
                        items(candidates, key = { it.id }) { c ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (setStarred(context, c.id, true)) {
                                            picking = false
                                            onChanged()
                                        } else {
                                            Toast.makeText(context, "Could not add", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .padding(vertical = 8.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(c.name, c.photoUri, 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(c.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Voicemail
// ---------------------------------------------------------------------------------------------

data class VoicemailItem(
    val id: Long,
    val number: String,
    val date: Long,
    val durationSec: Long,
    val isRead: Boolean,
    val hasContent: Boolean,
    val transcription: String?,
)

/**
 * Reads voicemails from the phone's voicemail store. Messages only appear there when the carrier supports
 * visual voicemail; if it doesn't, the list is empty and the screen falls back to "Call Voicemail".
 */
fun loadVoicemails(context: Context): List<VoicemailItem> {
    val projection = arrayOf(
        VoicemailContract.Voicemails._ID,
        VoicemailContract.Voicemails.NUMBER,
        VoicemailContract.Voicemails.DATE,
        VoicemailContract.Voicemails.DURATION,
        VoicemailContract.Voicemails.IS_READ,
        VoicemailContract.Voicemails.HAS_CONTENT,
        VoicemailContract.Voicemails.TRANSCRIPTION,
    )
    val result = mutableListOf<VoicemailItem>()
    try {
        context.contentResolver.query(
            VoicemailContract.Voicemails.CONTENT_URI, projection, null, null,
            "${VoicemailContract.Voicemails.DATE} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                result += VoicemailItem(
                    id = c.getLong(0),
                    number = c.getString(1).orEmpty(),
                    date = c.getLong(2),
                    durationSec = c.getLong(3),
                    isRead = c.getInt(4) == 1,
                    hasContent = c.getInt(5) == 1,
                    transcription = c.getString(6)?.takeIf { it.isNotBlank() },
                )
            }
        }
    } catch (e: Exception) {
        // No permission (not the default Phone app yet) or no voicemail provider: show the empty state.
    }
    return result
}

private fun voicemailUri(id: Long): Uri = ContentUris.withAppendedId(VoicemailContract.Voicemails.CONTENT_URI, id)

private fun markRead(context: Context, id: Long) {
    try {
        val values = ContentValues().apply { put(VoicemailContract.Voicemails.IS_READ, 1) }
        context.contentResolver.update(voicemailUri(id), values, null, null)
    } catch (e: Exception) {
        // ignore
    }
}

private fun deleteVoicemail(context: Context, id: Long): Boolean = try {
    context.contentResolver.delete(voicemailUri(id), null, null) > 0
} catch (e: Exception) {
    false
}

@Composable
fun VoicemailScreen(contacts: List<Contact>) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<VoicemailItem>>(emptyList()) }
    var reload by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var playingId by remember { mutableLongStateOf(-1L) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    LaunchedEffect(reload) {
        items = withContext(Dispatchers.IO) { loadVoicemails(context) }
    }

    fun stopPlayback() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playingId = -1L
    }

    DisposableEffect(Unit) { onDispose { stopPlayback() } }

    fun togglePlay(v: VoicemailItem) {
        if (playingId == v.id) { stopPlayback(); return }
        stopPlayback()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(context, voicemailUri(v.id))
                setOnCompletionListener { stopPlayback() }
                prepare()
                start()
            }
            player = mp
            playingId = v.id
            if (!v.isRead) { markRead(context, v.id); reload++ }
        } catch (e: Exception) {
            Toast.makeText(context, "Could not play this voicemail", Toast.LENGTH_SHORT).show()
            stopPlayback()
        }
    }

    fun callVoicemail() {
        try {
            context.getSystemService(TelecomManager::class.java)
                .placeCall(Uri.fromParts("voicemail", "", null), Bundle())
        } catch (e: Exception) {
            Toast.makeText(context, "Could not call voicemail", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Voicemail",
            color = colors.text,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        )

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 120.dp)) {
            if (items.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("No Voicemail", color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Messages show up here when your carrier supports visual voicemail. " +
                                "Otherwise, use the button below to listen by calling your voicemail.",
                            color = colors.secondary, fontSize = 15.sp, textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            items(items, key = { it.id }) { v ->
                val known = contacts.firstOrNull { sameNumber(it.number, v.number) }
                val title = known?.name ?: v.number.ifBlank { "Unknown" }
                val playing = playingId == v.id

                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                            if (!v.isRead) Box(Modifier.size(10.dp).clip(CircleShape).background(colors.accent))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                title, color = colors.text, fontSize = 18.sp,
                                fontWeight = if (v.isRead) FontWeight.Medium else FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${formatCallDate(v.date)}  ·  ${formatDuration(v.durationSec)}",
                                color = colors.secondary, fontSize = 14.sp,
                            )
                        }
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .clickable(enabled = v.hasContent) { togglePlay(v) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (playing) "Pause" else "Play",
                                tint = if (v.hasContent) colors.accent else colors.secondary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .clickable {
                                    if (playing) stopPlayback()
                                    if (deleteVoicemail(context, v.id)) reload++
                                    else Toast.makeText(context, "Could not delete", Toast.LENGTH_SHORT).show()
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Delete, "Delete", tint = colors.red) }
                    }
                    if (v.transcription != null) {
                        Text(
                            v.transcription, color = colors.secondary, fontSize = 14.sp,
                            modifier = Modifier.padding(start = 20.dp, top = 6.dp), maxLines = 3,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))
                }
            }

            item {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(colors.green)
                            .clickable { callVoicemail() }
                            .padding(horizontal = 36.dp, vertical = 14.dp),
                    ) {
                        Text("Call Voicemail", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
