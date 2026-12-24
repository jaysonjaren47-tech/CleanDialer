package com.jason.cleandialer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun loadEmails(context: Context, contactId: Long): List<String> {
    if (!context.has(Manifest.permission.READ_CONTACTS)) return emptyList()
    val out = mutableListOf<String>()
    try {
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
            arrayOf(contactId.toString()),
            null,
        )?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out += it }
        }
    } catch (e: Exception) {
        // no emails shown
    }
    return out.distinct()
}

/**
 * Contact card. Shows every number and email, lets you call, message, star, edit everything in the full
 * contact editor, or delete the contact.
 */
@Composable
fun ContactDetailScreen(
    contact: Contact,
    allContacts: List<Contact>,
    onBack: () -> Unit,
    onChanged: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val callStarter = rememberCallStarter()
    var emails by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }

    val numbers = allContacts.filter { it.id == contact.id }

    LaunchedEffect(contact.id, allContacts) {
        emails = withContext(Dispatchers.IO) { loadEmails(context, contact.id) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", tint = colors.text) }

            Text(
                "Edit",
                color = colors.accent,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clip(RoundedCornerShape(50))
                    .background(colors.surface)
                    .clickable { editContact(context, contact.id) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }

        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Avatar(contact.name, contact.photoUri, 120.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                contact.name, color = colors.text, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile(Icons.Filled.Call, "Call", Modifier.weight(1f)) { callStarter(contact.number) }
                ActionTile(Icons.AutoMirrored.Filled.Message, "Message", Modifier.weight(1f)) {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(contact.number)))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) {
                        Toast.makeText(context, "No messaging app found", Toast.LENGTH_SHORT).show()
                    }
                }
                ActionTile(
                    if (contact.starred) Icons.Filled.Star else Icons.Filled.StarBorder,
                    if (contact.starred) "Favorite" else "Add favorite",
                    Modifier.weight(1f),
                ) {
                    if (setStarred(context, contact.id, !contact.starred)) onChanged()
                    else Toast.makeText(context, "Could not change favorite", Toast.LENGTH_SHORT).show()
                }
            }

            Spacer(Modifier.height(20.dp))

            Card {
                numbers.forEachIndexed { i, n ->
                    if (i > 0) Divider()
                    Column(
                        Modifier.fillMaxWidth().clickable { callStarter(n.number) }.padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Text(n.label.lowercase(), color = colors.secondary, fontSize = 14.sp)
                        Text(n.number, color = colors.accent, fontSize = 19.sp)
                    }
                }
            }

            if (emails.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Card {
                    emails.forEachIndexed { i, mail ->
                        if (i > 0) Divider()
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    try {
                                        context.startActivity(
                                            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$mail"))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "No email app found", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text("email", color = colors.secondary, fontSize = 14.sp)
                            Text(mail, color = colors.accent, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Card {
                Text(
                    "Add email, address, birthday and more…",
                    color = colors.accent, fontSize = 17.sp,
                    modifier = Modifier.fillMaxWidth().clickable { editContact(context, contact.id) }.padding(16.dp),
                )
            }

            Spacer(Modifier.height(14.dp))
            Card { SpecialButton(contact.number, Modifier) }

            Spacer(Modifier.height(14.dp))
            Card {
                Text(
                    "Delete Contact",
                    color = colors.red, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth().clickable { confirmDelete = true }.padding(16.dp),
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Delete ${contact.name}?", color = colors.text, fontWeight = FontWeight.Bold) },
            text = { Text("This removes the contact and all its details from your phone.", color = colors.secondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (deleteContact(context, contact.id)) {
                        onChanged()
                        onBack()
                    } else {
                        Toast.makeText(context, "Could not delete this contact", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Delete", color = colors.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = colors.accent) } },
        )
    }
}

@Composable
private fun ActionTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = colors.accent, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surface)
    ) { content() }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(colors.divider))
}
