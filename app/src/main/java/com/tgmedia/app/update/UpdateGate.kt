package com.tgmedia.app.update

import android.app.Activity
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.tgmedia.app.network.NetworkStatus

private fun percent(p: Float) = (p * 100).toInt()

private fun isOnScreen(context: Context) =
    (context as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true

/** Within the 3 days: a popup in the middle, or a small top bar once moved to the background. */
@Composable
fun UpdateAvailableBanner(info: UpdateManager.UpdateInfo) {
    val context = LocalContext.current
    val background by UpdateManager.inBackground.collectAsState()
    val progress by UpdateManager.downloadProgress.collectAsState()
    val error by UpdateManager.downloadError.collectAsState()
    val ready by UpdateManager.readyToInstall.collectAsState()

    LaunchedEffect(ready) {
        val apk = ready ?: return@LaunchedEffect
        if (!background && !UpdateManager.installerShown && isOnScreen(context)) {
            UpdateManager.installerShown = true
            UpdateManager.openInstaller(context, apk)
        }
    }

    if (!background) {
        // Back button: hide while idle, or keep downloading in the background.
        Dialog(onDismissRequest = {
            if (progress != null) UpdateManager.runInBackground() else UpdateManager.remindLater()
        }) {
            UpdateCard(info, blocked = false, context = context)
        }
    } else {
        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.statusBarsPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val text = when {
                        error != null -> error ?: ""
                        ready != null -> "Update downloaded"
                        else -> "Downloading update " + percent(progress ?: 0f) + "%"
                    }
                    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    ready?.let { apk ->
                        Button(onClick = { UpdateManager.openInstaller(context, apk) }) { Text("Install") }
                    }
                    if (error != null) {
                        TextButton(onClick = { UpdateManager.downloadAndInstall() }) { Text("Retry") }
                    }
                }
                progress?.let { p ->
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** After 3 days: only the popup, with Close (leaves the app) and Update. */
@Composable
fun UpdateBlockedScreen(info: UpdateManager.UpdateInfo) {
    val context = LocalContext.current
    val ready by UpdateManager.readyToInstall.collectAsState()
    BackHandler { (context as? Activity)?.finish() }
    LaunchedEffect(ready) {
        val apk = ready ?: return@LaunchedEffect
        if (!UpdateManager.installerShown && isOnScreen(context)) {
            UpdateManager.installerShown = true
            UpdateManager.openInstaller(context, apk)
        }
    }
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
            UpdateCard(info, blocked = true, context = context)
        }
    }
}

@Composable
private fun UpdateCard(info: UpdateManager.UpdateInfo, blocked: Boolean, context: Context) {
    val progress by UpdateManager.downloadProgress.collectAsState()
    val size by UpdateManager.sizeText.collectAsState()
    val error by UpdateManager.downloadError.collectAsState()
    val ready by UpdateManager.readyToInstall.collectAsState()
    val online by NetworkStatus.online.collectAsState()

    Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (blocked) "Update required" else "Update available",
                style = MaterialTheme.typography.headlineSmall
            )
            Spacer(Modifier.height(8.dp))
            Text("Version ${info.versionName}", style = MaterialTheme.typography.bodyMedium)

            if (info.notes.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())
                ) {
                    Text("What's new", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    info.notes.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                        Text("• $it", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            val p = progress
            if (p != null) {
                Spacer(Modifier.height(20.dp))
                Text("${percent(p)}%", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        !online -> "Waiting for internet…"
                        size.isEmpty() -> "Connecting…"
                        else -> "Downloading… $size"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            } else if (ready != null) {
                Spacer(Modifier.height(16.dp))
                Text("Download complete. Tap Install.", textAlign = TextAlign.Center)
            }
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }

            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (blocked) {
                    TextButton(onClick = { (context as? Activity)?.finish() }) { Text("Close") }
                } else if (p != null) {
                    TextButton(onClick = { UpdateManager.runInBackground() }) { Text("Download in background") }
                } else {
                    TextButton(onClick = { UpdateManager.remindLater() }) { Text("Later") }
                }
                if (p == null) {
                    Spacer(Modifier.width(8.dp))
                    val apk = ready
                    Button(onClick = {
                        if (apk != null) UpdateManager.openInstaller(context, apk) else UpdateManager.downloadAndInstall()
                    }) { Text(if (apk != null) "Install" else "Update") }
                }
            }
        }
    }
}

/** Shown when this copy of the app was not signed with the real key. */
@Composable
fun TamperedScreen() {
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "This copy of TG Media has been changed and cannot be used. Please install the official app.",
                textAlign = TextAlign.Center
            )
        }
    }
}
