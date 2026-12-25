package io.github.alamo3.openblue.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.alamo3.openblue.MainActivity
import io.github.alamo3.openblue.data.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Back up and Restore, on the Account settings page. */
@Composable
internal fun BackupSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Uri?>(null) }
    fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        working = "Backing up…"
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { Backup.write(context, it) } }.isSuccess
            }
            working = null
            say(if (ok) "Backup saved" else "Couldn't save the backup")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosen = it }

    SectionTitle("Backup")
    ClickRow(
        "Back up my data", "Saves your charging log, history, service records, photos and settings to a file. No password or PIN.",
        enabled = working == null,
    ) { create.launch("my-car-backup-${LocalDate.now()}.zip") }
    ClickRow(working ?: "Restore from a backup", "Sign in first, then choose your backup file", enabled = working == null) {
        open.launch(arrayOf("application/zip", "application/octet-stream"))
    }

    chosen?.let { uri ->
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text("Restore this backup?") },
            text = { Text("Its records are added to the ones here, and its settings replace the current ones. The app then restarts.") },
            confirmButton = {
                TextButton(onClick = {
                    chosen = null
                    working = "Restoring…"
                    scope.launch {
                        when (withContext(Dispatchers.IO) { Backup.restore(context, uri) }) {
                            Backup.Result.Done -> restart(context)
                            Backup.Result.OtherAccount -> say("That backup is from a different account, so nothing was changed")
                            Backup.Result.NotABackup -> say("Couldn't read that as a backup from this app")
                        }
                        working = null
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("Cancel") } },
        )
    }
}

/** Every screen and worker then reads the restored data afresh. */
private fun restart(context: Context) {
    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    Runtime.getRuntime().exit(0)
}
