package com.animeorbit.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.ui.Celestial
import com.animeorbit.app.ui.OrbitalBar
import com.animeorbit.app.ui.tr
import kotlinx.coroutines.launch

private const val PREFS = "orbit-updates"
private const val LAST_CHECK = "lastCheck"
private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L

/** Checks GitHub at most every 6 hours when the app opens, and offers a newer version once. */
@Composable
fun UpdatePrompt(app: OrbitApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PREFS, 0)
        if (System.currentTimeMillis() - prefs.getLong(LAST_CHECK, 0) < CHECK_EVERY_MS) return@LaunchedEffect
        prefs.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
        AppUpdates.check(context, quiet = true)
    }
    val state = AppUpdates.state
    val release = (state as? AppUpdates.State.Available)?.release ?: return
    if (AppUpdates.dismissed == release.version) return
    AlertDialog(
        onDismissRequest = { AppUpdates.dismissed = release.version },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(tr(app, "Update available: ${release.version}", "تحديث متوفر: ${release.version}"), fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                Text(tr(app, "You have ${AppUpdates.installedVersion(context)}. Your library and downloads are kept.",
                    "لديك ${AppUpdates.installedVersion(context)}. تبقى مكتبتك وتحميلاتك كما هي."))
                if (release.notes.isNotEmpty()) Text(release.notes, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { scope.launch { AppUpdates.install(context, release) } }, shape = RoundedCornerShape(50)) { Text(tr(app, "Update", "تحديث")) } },
        dismissButton = { TextButton(onClick = { AppUpdates.dismissed = release.version }) { Text(tr(app, "Later", "لاحقاً")) } }
    )
}

/** Settings > Updates: the installed version, a manual check, and the download progress. */
@Composable
fun UpdateSection(app: OrbitApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = AppUpdates.state
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            tr(app, "Installed: ${AppUpdates.installedVersion(context)}", "المثبت: ${AppUpdates.installedVersion(context)}"),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        when (state) {
            AppUpdates.State.Idle -> {}
            AppUpdates.State.Checking -> Text(tr(app, "Checking…", "جارٍ التحقق…"), color = Celestial.Violet)
            AppUpdates.State.UpToDate -> Text(tr(app, "You have the latest version.", "لديك أحدث إصدار."), color = Celestial.Aurora)
            is AppUpdates.State.Available -> Text(tr(app, "Version ${state.release.version} is available.", "الإصدار ${state.release.version} متوفر."), color = Celestial.Amber, fontWeight = FontWeight.Bold)
            is AppUpdates.State.Downloading -> {
                Text(tr(app, "Downloading ${state.release.version}… ${state.percent}%", "جارٍ تنزيل ${state.release.version}… ${state.percent}%"), color = Celestial.Violet)
                OrbitalBar(fraction = state.percent / 100f, modifier = Modifier.fillMaxWidth().height(5.dp))
            }
            AppUpdates.State.Installing -> Text(tr(app, "Confirm the installation on the screen Android shows.", "أكّد التثبيت في الشاشة التي يعرضها أندرويد."), color = Celestial.Amber)
            is AppUpdates.State.Failed -> Text(state.message, color = Celestial.Rose)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state is AppUpdates.State.Available) Button(onClick = { scope.launch { AppUpdates.install(context, state.release) } }, shape = RoundedCornerShape(50)) {
                Text(tr(app, "Update", "تحديث"))
            }
            OutlinedButton(
                onClick = { scope.launch { AppUpdates.check(context) } },
                enabled = state !is AppUpdates.State.Checking && state !is AppUpdates.State.Downloading,
                shape = RoundedCornerShape(50)
            ) { Text(tr(app, "Check for updates", "التحقق من التحديثات")) }
        }
    }
}
