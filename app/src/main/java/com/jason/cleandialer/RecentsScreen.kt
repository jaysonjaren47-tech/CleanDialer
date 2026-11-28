package com.jason.cleandialer

import android.provider.CallLog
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle

@Composable
fun RecentsScreen(entries: List<CallEntry>, contacts: List<Contact>, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    var missedOnly by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    // Resolve a display name for each entry from the call log's cached name or our contacts.
    fun nameOf(e: CallEntry): String? =
        e.name ?: contacts.firstOrNull { sameNumber(it.number, e.number) }?.name

    val shown = entries.filter { e ->
        (!missedOnly || e.isMissed) &&
            (query.isBlank() ||
                (nameOf(e)?.contains(query, ignoreCase = true) == true) ||
                e.number.contains(query))
    }

    Column(Modifier.fillMaxSize()) {
        // Header: All / Missed segmented control
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(50))
                    .background(colors.surface)
                    .padding(4.dp),
            ) {
                Segment("All", !missedOnly) { missedOnly = false }
                Segment("Missed", missedOnly) { missedOnly = true }
            }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Settings, "Display options", tint = colors.text) }
        }

        SearchBar(query) { query = it }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 120.dp)) {
            items(shown) { e ->
                val name = nameOf(e)
                val title = name ?: e.number.ifBlank { "Unknown" }
                val subtitle = if (name != null) {
                    val label = contacts.firstOrNull { sameNumber(it.number, e.number) }?.label ?: "Mobile"
                    if (e.count > 1) "$label (${e.count})" else label
                } else if (e.count > 1) "(${e.count})" else "Unknown number"
                val photo = contacts.firstOrNull { sameNumber(it.number, e.number) }?.photoUri

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { placeCall(context, e.number) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(title, photo, 52.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            color = if (e.isMissed) colors.missed else colors.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(subtitle, color = colors.secondary, fontSize = 15.sp, maxLines = 1)
                    }
                    Text(
                        if (e.durationSec > 0 && !e.isMissed && isToday(e.date)) formatDuration(e.durationSec)
                        else formatCallDate(e.date),
                        color = colors.secondary,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(colors.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Call, "Call back", tint = colors.accent, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

private fun isToday(millis: Long) = formatCallDate(millis).contains(":")

@Composable
private fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.key else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

/** Rounded search field used on Recents and Contacts. */
@Composable
fun SearchBar(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, tint = colors.secondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search", color = colors.secondary, fontSize = 17.sp)
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 17.sp, fontFamily = InterFamily),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}
