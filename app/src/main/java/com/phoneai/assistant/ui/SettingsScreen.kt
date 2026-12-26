package com.phoneai.assistant.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.phoneai.assistant.data.SettingsRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    snapshot: SettingsRepository.SettingsSnapshot,
    onBack: () -> Unit,
    onSave: (apiKey: String, baseUrl: String, model: String, speak: Boolean) -> Unit,
    onOpenOnboarding: () -> Unit,
) {
    var apiKey by remember(snapshot.apiKey) { mutableStateOf(snapshot.apiKey) }
    var baseUrl by remember(snapshot.apiBaseUrl) { mutableStateOf(snapshot.apiBaseUrl) }
    var model by remember(snapshot.model) { mutableStateOf(snapshot.model) }
    var speak by remember(snapshot.speakReplies) { mutableStateOf(snapshot.speakReplies) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text("Voice replies")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Speak assistant replies (TTS)", modifier = Modifier.weight(1f))
                Switch(checked = speak, onCheckedChange = { speak = it })
            }
            Spacer(Modifier.height(20.dp))
            Text("Optional cloud LLM (leave empty to stay fully local)")
            Spacer(Modifier.height(8.dp))
            Text(
                "No API key is bundled. If you paste an OpenAI-compatible key, harder requests can be planned in the cloud. The same local executors still run taps and intents on-device.",
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("API key (optional)") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("API base URL") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
            )
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text("Model") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { onSave(apiKey, baseUrl, model, speak) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Save")
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = onOpenOnboarding, modifier = Modifier.fillMaxWidth()) {
                Text("Permissions / onboarding")
            }
        }
    }
}
