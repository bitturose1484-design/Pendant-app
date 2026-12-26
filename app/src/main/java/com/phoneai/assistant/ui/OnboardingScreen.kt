package com.phoneai.assistant.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phoneai.assistant.capture.ScreenCaptureConsentActivity
import com.phoneai.assistant.capture.ScreenCaptureManager
import com.phoneai.assistant.data.PermissionHelper

@Composable
fun OnboardingScreen(
    accessibilityOn: Boolean,
    micOn: Boolean,
    notificationsOn: Boolean,
    overlayOn: Boolean,
    onRefresh: () -> Unit,
    onContinue: () -> Unit,
) {
    val context = LocalContext.current
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onRefresh() }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onRefresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text("Phone AI", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "A first-version assistant for your own phone. It talks and types in English, and can help tap, scroll, and open apps only after you grant official Android permissions.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Android will never give a third-party app unrestricted control. Accessibility plus optional, user-approved screen capture is the honest, legal path (similar to Tasker or Google Assistant).",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(20.dp))

        PermissionCard(
            title = "Accessibility",
            body = "Lets Phone AI read on-screen text you ask about, and tap, scroll, or type when you request it. You turn this on in system Settings. The service is visible, not hidden.",
            enabled = accessibilityOn,
            button = "Open Accessibility settings",
            onClick = {
                context.startActivity(PermissionHelper.accessibilitySettingsIntent())
            },
        )
        PermissionCard(
            title = "Microphone",
            body = "Used only when you tap the mic so you can speak commands in English.",
            enabled = micOn,
            button = "Allow microphone",
            onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        )
        if (Build.VERSION.SDK_INT >= 33) {
            PermissionCard(
                title = "Notifications",
                body = "Shows a persistent status notice while the assistant is running, so you always know it is on.",
                enabled = notificationsOn,
                button = "Allow notifications",
                onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            )
        }
        PermissionCard(
            title = "Display over other apps",
            body = "Optional floating mic bubble. Android will open the overlay permission screen.",
            enabled = overlayOn,
            button = "Allow overlay",
            onClick = { context.startActivity(PermissionHelper.overlaySettingsIntent(context)) },
        )
        PermissionCard(
            title = "Optional screen capture",
            body = "Accessibility node trees are primary. MediaProjection starts only after you tap Allow on the system dialog. Never used in the background without that tap.",
            enabled = ScreenCaptureManager.hasUserConsent,
            button = "Request screen capture",
            onClick = { ScreenCaptureConsentActivity.start(context) },
        )

        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
            Text("Refresh permission status")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text("Continue to chat")
        }
        TextButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text("Skip for now (some features will be limited)")
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PermissionCard(
    title: String,
    body: String,
    enabled: Boolean,
    button: String,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        colors = CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (enabled) "On" else "Off", color = MaterialTheme.colorScheme.primary)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                Text(button)
            }
        }
    }
}
