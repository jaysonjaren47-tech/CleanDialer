package com.jason.cleandialer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private fun sectionOf(name: String): String {
    val c = name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() ?: '#'
    return if (c.isLetter()) c.toString() else "#"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(contacts: List<Contact>, onOpenContact: (Contact) -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<Contact?>(null) }
    val listState = rememberLazyListState()

    // One row per person (first number), filtered by the search text.
    val people = remember(contacts, query) {
        contacts
            .distinctBy { it.id }
            .filter { query.isBlank() || it.name.contains(query, true) || it.number.contains(query) }
            .sortedBy { it.name.lowercase() }
    }
    val grouped = remember(people) { people.groupBy { sectionOf(it.name) }.toSortedMap() }
    val letters = grouped.keys.toList()

    // Flat index of each section header so the A-Z strip can scroll to it.
    val headerIndex = remember(grouped) {
        var i = 0
        buildMap { grouped.forEach { (letter, list) -> put(letter, i); i += 1 + list.size } }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Contacts",
                color = colors.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(colors.surface).clickable { addContact(context) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Add, "New contact", tint = colors.text) }
        }

        SearchBar(query) { query = it }

        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 120.dp),
            ) {
                grouped.forEach { (letter, list) ->
                    item(key = "h_$letter") {
                        Text(
                            letter,
                            color = colors.secondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                        )
                    }
                    items(list.size, key = { "c_${list[it].id}_$letter" }) { idx ->
                        val c = list[idx]
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onOpenContact(c) },
                                    onLongClick = { pendingDelete = c },
                                )
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(c.name, c.photoUri, 46.dp)
                            Spacer(Modifier.width(14.dp))
                            Text(
                                c.name,
                                color = colors.text,
                                fontSize = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // A-Z index strip on the right edge
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 4.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                letters.forEach { letter ->
                    Text(
                        letter,
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { scope.launch { listState.animateScrollToItem(headerIndex[letter] ?: 0) } }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }

    val target = pendingDelete
    if (target != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = colors.surface,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            title = { Text("Delete ${target.name}?", color = colors.text, fontWeight = FontWeight.Bold) },
            text = { Text("This removes the contact and all its details from your phone.", color = colors.secondary) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    pendingDelete = null
                    if (deleteContact(context, target.id)) onChanged()
                    else android.widget.Toast.makeText(context, "Could not delete this contact", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Delete", color = colors.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = colors.accent)
                }
            },
        )
    }
}
