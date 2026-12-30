package com.tgmedia.app.update

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Small "update available" banner. Shown over the normal screens; dismissible. */
@Composable
fun UpdateAvailableBanner(info: UpdateManager.UpdateInfo) {
    val context = LocalContext.current
    val progress by UpdateManager.downloadProgress.collectAsState()
    val error by UpdateManager.downloadError.collectAsState()
    val ready by UpdateManager.readyToInstall.collectAsState()
    LaunchedEffect(ready) { ready?.let { UpdateManager.openInstaller(context, it) } }
    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Update available: v${info.versionName}", style = MaterialTheme.typography.bodyMedium)
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            if (progress != null) {
                CircularProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.size(24.dp))
            } else {
                TextButton(onClick = { UpdateManager.remindLater() }) { Text("Later") }
                Button(onClick = { ready?.let { UpdateManager.openInstaller(context, it) } ?: UpdateManager.downloadAndInstall() }) { Text("Update") }
            }
        }
    }
}

/** Full-screen lock shown once the 3-day grace period is over. Nothing else is reachable from here. */
@Composable
fun UpdateBlockedScreen(info: UpdateManager.UpdateInfo) {
    val context = LocalContext.current
    val progress by UpdateManager.downloadProgress.collectAsState()
    val error by UpdateManager.downloadError.collectAsState()
    val ready by UpdateManager.readyToInstall.collectAsState()
    LaunchedEffect(ready) { ready?.let { UpdateManager.openInstaller(context, it) } }
    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Update required", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            Text(
                "A required update (v${info.versionName}) was released more than 3 days ago. " +
                    "Please update to keep using TG Media.",
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            if (progress != null) {
                CircularProgressIndicator(progress = { progress ?: 0f })
            } else {
                Button(onClick = { ready?.let { UpdateManager.openInstaller(context, it) } ?: UpdateManager.downloadAndInstall() }) { Text("Update now") }
            }
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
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
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
