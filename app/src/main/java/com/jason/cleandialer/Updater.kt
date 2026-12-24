package com.jason.cleandialer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Its own provider class, so it does not clash with the one used for messages. */
class UpdateFileProvider : FileProvider()

private class Update(val version: Long, val url: String)

private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 15000
    readTimeout = 30000
}

/** The latest GitHub release, if it is newer than the installed app. Offline or any error: null. */
private fun findUpdate(context: Context): Update? = runCatching {
    val repo = context.getString(R.string.update_repo)
    val text = open("https://api.github.com/repos/$repo/releases/latest").inputStream.bufferedReader().use { it.readText() }
    val json = JSONObject(text)
    val version = json.getString("tag_name").removePrefix("v").toLong()
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    if (version <= PackageInfoCompat.getLongVersionCode(info)) null
    else Update(version, json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url"))
}.getOrNull()

private fun download(context: Context, url: String, onProgress: (Long, Long) -> Unit): File {
    val file = File(context.cacheDir, "update.apk")
    val connection = open(url)
    connection.setRequestProperty("Accept-Encoding", "identity")
    val total = connection.contentLengthLong
    connection.inputStream.use { input ->
        file.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                done += n
                onProgress(done, total)
            }
        }
    }
    check(total <= 0 || file.length() == total) { "Download stopped early" }
    return file
}

private fun install(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
}

@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Update?>(null) }
    var later by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var done by remember { mutableLongStateOf(0L) }
    var total by remember { mutableLongStateOf(0L) }

    LifecycleResumeEffect(Unit) {
        scope.launch { update = withContext(Dispatchers.IO) { findUpdate(context) } }
        onPauseOrDispose { }
    }

    val found = update ?: return
    if (later) return
    AlertDialog(
        onDismissRequest = { if (!busy) later = true },
        shape = RoundedCornerShape(24.dp),
        title = { Text(if (busy) "Downloading update" else "Update available", fontWeight = FontWeight.Bold) },
        text = {
            if (busy) {
                val fraction = if (total > 0) done.toFloat() / total else 0f
                Column {
                    Text("Clean Dialer, version 1.${found.version}")
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("%d%%   %.1f of %.1f MB".format((fraction * 100).toInt(), done / 1048576f, total.coerceAtLeast(0) / 1048576f))
                }
            } else {
                Text(
                    if (failed) "The update did not work. Check your internet and try again."
                    else "Version 1.${found.version} is ready to install."
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                done = 0L
                failed = false
                scope.launch {
                    runCatching { install(context, withContext(Dispatchers.IO) { download(context, found.url) { d, t -> done = d; total = t } }) }
                        .onFailure { failed = true }
                    busy = false
                }
            }) { Text("Update") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { later = true }) { Text("Later") } },
    )
}
