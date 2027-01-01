package dev.cl0ud9.krate.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.cl0ud9.krate.R
import dev.cl0ud9.krate.ui.util.rememberDebouncedOnClick

// below the notice, the same air the Krate update banner leaves above a section title
private val NOTICE_GAP = 18.dp

// Android has a prompt for notifications from 13, and no use asking once it has been allowed (they were turned off
// some other way); without a window to ask from there is nothing to show it over
internal fun canPromptForNotifications(
    sdk: Int,
    granted: Boolean,
    hasActivity: Boolean,
): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU && !granted && hasActivity

// quicker than anyone could read the prompt and answer it
private const val UNSEEN_PROMPT_MS = 350L

// Android stops showing the prompt after two refusals and answers "no" by itself. It doesn't say so: no reason to
// explain both before and after, and an answer too quick to have been a person's, is how that looks
internal fun refusedWithoutAsking(
    granted: Boolean,
    explainBefore: Boolean,
    explainAfter: Boolean,
    answeredAfterMillis: Long,
): Boolean = !granted && !explainBefore && !explainAfter && answeredAfterMillis < UNSEEN_PROMPT_MS

// Setup is the only other place that asks, so this is the way back: here only while notifications are off
@Composable
internal fun NotificationsOffNotice() {
    val context = LocalContext.current
    // read before the first frame, so the row is there when the page slides in rather than dropping in after
    var enabled by remember { mutableStateOf(notificationsEnabled(context)) }
    var noSettings by rememberSaveable { mutableStateOf(false) }
    val turnOn =
        rememberTurnOnNotifications(
            onAnswer = { enabled = notificationsEnabled(context) },
            onOpenSettings = { noSettings = !openNotificationSettings(context) },
        )
    // they can be switched on or off in the phone's settings while Krate waits underneath
    LifecycleResumeEffect(Unit) {
        enabled = notificationsEnabled(context)
        onPauseOrDispose { }
    }
    AnimatedVisibility(
        visible = !enabled,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Column {
            NotificationsOffRow(noSettings = noSettings, onTurnOn = rememberDebouncedOnClick(onClick = turnOn))
            Spacer(modifier = Modifier.height(NOTICE_GAP))
        }
    }
}

@Composable
private fun NotificationsOffRow(
    noSettings: Boolean,
    onTurnOn: () -> Unit,
) {
    SettingsRow(
        header =
            SettingsRowHeader(
                icon = painterResource(R.drawable.ic_notifications_none_rounded),
                title = "Notifications are off",
                subtitle =
                    if (noSettings) {
                        "Krate couldn't open them. Turn them on in your phone's Settings, under Apps > Krate."
                    } else {
                        "Turn them on to hear about new versions and finished updates."
                    },
                colors = SettingsTint.AMBER.colors(),
            ),
        shape = settingsGroupShape(0, 1),
        trailing = { FilledTonalButton(onClick = onTurnOn) { Text("Turn on") } },
    )
}

// asks with Android's prompt while it will still show one, and otherwise goes to Krate's notification settings
// InlinedApi: the permission is only asked for where canPromptForNotifications has checked it exists
@SuppressLint("InlinedApi")
@Composable
private fun rememberTurnOnNotifications(
    onAnswer: () -> Unit,
    onOpenSettings: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var explainBefore by rememberSaveable { mutableStateOf(false) }
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    val explain = {
        activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
    }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            onAnswer()
            val took = SystemClock.elapsedRealtime() - askedAt
            if (refusedWithoutAsking(granted, explainBefore, explain(), took)) onOpenSettings()
        }
    return {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (canPromptForNotifications(Build.VERSION.SDK_INT, granted, activity != null)) {
            explainBefore = explain()
            askedAt = SystemClock.elapsedRealtime()
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }.onFailure { onOpenSettings() }
        } else {
            onOpenSettings()
        }
    }
}

private fun notificationsEnabled(context: Context): Boolean =
    NotificationManagerCompat.from(context).areNotificationsEnabled()

// Krate's notification switches, or its App info page where a phone has no screen for those; false when neither opens
private fun openNotificationSettings(context: Context): Boolean {
    val switches =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
    return listOf(switches, appInfo).any { runCatching { context.startActivity(it) }.isSuccess }
}
