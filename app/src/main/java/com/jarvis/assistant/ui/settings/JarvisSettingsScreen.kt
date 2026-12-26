package com.jarvis.assistant.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.jarvis.assistant.data.AiProvider
import com.jarvis.assistant.data.AssistantLanguage
import com.jarvis.assistant.data.GeminiVoice
import com.jarvis.assistant.data.JarvisSettings
import com.jarvis.assistant.data.JarvisThemeMode
import com.jarvis.assistant.data.SearchApiProvider
import com.jarvis.assistant.tools.AudioStreamType
import com.jarvis.assistant.ui.home.JarvisViewModel
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JarvisSettingsScreen(
    viewModel: JarvisViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val connectionStatus by viewModel.connectionStatus.collectAsStateWithLifecycle()
    val connectionTestMsg by viewModel.connectionTestMessage.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTestingConnection.collectAsStateWithLifecycle()
    val searchTestMsg by viewModel.searchTestMessage.collectAsStateWithLifecycle()
    val volumes by viewModel.volumes.collectAsStateWithLifecycle()
    val voskReady by viewModel.voskModelReady.collectAsStateWithLifecycle()
    val voskProgress by viewModel.voskDownloadProgress.collectAsStateWithLifecycle()
    val voskMsg by viewModel.voskDownloadMessage.collectAsStateWithLifecycle()
    val wakeStatus by viewModel.wakeWordStatus.collectAsStateWithLifecycle()
    val wakeNote by viewModel.wakeWordNote.collectAsStateWithLifecycle()
    val flashlightOn by viewModel.flashlightTestOn.collectAsStateWithLifecycle()

    var apiKeyInput by remember(settings.aiProvider) { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var customModelInput by remember(settings.aiProvider, settings.geminiModel, settings.openRouterModel) {
        mutableStateOf(
            if (settings.aiProvider == AiProvider.GEMINI) settings.geminiModel else settings.openRouterModel
        )
    }
    var searchKeyInput by remember(settings.searchProvider) { mutableStateOf("") }
    var showSearchKey by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshDeviceTelemetry()
    }

    val wakePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            viewModel.setWakeWordEnabled(true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 760.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("settings_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { Spacer(modifier = Modifier.height(2.dp)) }

            // 1. AI Provider
            item {
                SettingsSectionCard(
                    number = "01",
                    title = "AI Provider",
                    icon = Icons.Filled.Bolt
                ) {
                    AiProvider.entries.forEach { provider ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setAiProvider(provider) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.aiProvider == provider,
                                onClick = { viewModel.setAiProvider(provider) },
                                modifier = Modifier.testTag("provider_radio_${provider.name.lowercase()}")
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = provider.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = provider.subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Text(
                        text = if (settings.aiProvider == AiProvider.GEMINI) {
                            "Uses native Gemini Live WebSocket PCM audio streaming."
                        } else {
                            "Uses Android SpeechRecognizer + OpenRouter SSE streaming + Android TTS."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2. API Key
            item {
                SettingsSectionCard(
                    number = "02",
                    title = "API Key",
                    icon = Icons.Filled.Key
                ) {
                    val isGemini = settings.aiProvider == AiProvider.GEMINI
                    val hasStoredKey = if (isGemini) settings.hasGeminiKey else settings.hasOpenRouterKey
                    val preview = if (isGemini) settings.geminiKeyPreview else settings.openRouterKeyPreview

                    Text(
                        text = if (hasStoredKey) {
                            "Stored securely in Android Keystore: $preview"
                        } else {
                            "No ${settings.aiProvider.displayName} key saved yet."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = {
                            Text(
                                if (isGemini) "Gemini API Key" else "OpenRouter API Key (sk-or-...)"
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showApiKey = !showApiKey }) {
                                Text(if (showApiKey) "Hide" else "Show")
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("provider_api_key_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (apiKeyInput.isNotBlank()) {
                                    viewModel.saveApiKey(settings.aiProvider, apiKeyInput)
                                    apiKeyInput = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.testTag("save_api_key_button")
                        ) {
                            Text("Save")
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.clearApiKey(settings.aiProvider)
                                apiKeyInput = ""
                            },
                            modifier = Modifier.testTag("clear_api_key_button")
                        ) {
                            Text("Clear")
                        }

                        OutlinedButton(
                            enabled = !isTesting,
                            onClick = {
                                val model = if (isGemini) settings.geminiModel else settings.openRouterModel
                                viewModel.testProviderConnection(settings.aiProvider, apiKeyInput, model)
                            },
                            modifier = Modifier.testTag("test_connection_button")
                        ) {
                            Text(if (isTesting) "Testing..." else "Test Connection")
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Live status: ${connectionStatus.label}" +
                            (connectionTestMsg?.let { "\n$it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (connectionTestMsg?.startsWith("Error:") == true) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.testTag("connection_status_text")
                    )
                }
            }

            // 3. AI Model
            item {
                SettingsSectionCard(
                    number = "03",
                    title = "AI Model",
                    icon = Icons.Filled.Memory
                ) {
                    val isGemini = settings.aiProvider == AiProvider.GEMINI
                    val presets = if (isGemini) {
                        JarvisSettings.GEMINI_LIVE_MODEL_PRESETS
                    } else {
                        JarvisSettings.OPENROUTER_MODEL_PRESETS
                    }
                    val activeModel = if (isGemini) settings.geminiModel else settings.openRouterModel

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = activeModel == preset,
                                onClick = {
                                    customModelInput = preset
                                    if (isGemini) viewModel.setGeminiModel(preset) else viewModel.setOpenRouterModel(preset)
                                },
                                label = {
                                    Text(
                                        text = preset.removePrefix("models/"),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customModelInput,
                            onValueChange = { customModelInput = it },
                            label = { Text("Custom Model ID") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("custom_model_input")
                        )
                        Button(
                            onClick = {
                                if (isGemini) {
                                    viewModel.setGeminiModel(customModelInput)
                                } else {
                                    viewModel.setOpenRouterModel(customModelInput)
                                }
                            },
                            modifier = Modifier.testTag("apply_model_button")
                        ) {
                            Text("Apply")
                        }
                    }
                }
            }

            // 4. Voice
            item {
                SettingsSectionCard(
                    number = "04",
                    title = "Voice",
                    icon = Icons.Filled.RecordVoiceOver
                ) {
                    Text(
                        text = "Gemini Live Voices (Default: Kore)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GeminiVoice.entries.forEach { voice ->
                            FilterChip(
                                selected = settings.geminiVoice == voice,
                                onClick = { viewModel.setGeminiVoice(voice) },
                                label = { Text(voice.displayName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "${settings.geminiVoice.characterNote}. OpenRouter mode uses the best available female Android TextToSpeech voice on your device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { viewModel.previewVoice() },
                        modifier = Modifier.testTag("preview_voice_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Preview Female Voice")
                    }
                }
            }

            // 5. Wake Word
            item {
                SettingsSectionCard(
                    number = "05",
                    title = "Wake Word",
                    icon = Icons.Filled.GraphicEq
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Background Wake Word (Vosk)",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = wakeStatus.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.wakeWordEnabled,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    val hasMic = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasMic) {
                                        viewModel.setWakeWordEnabled(true)
                                    } else {
                                        val req = buildList {
                                            add(Manifest.permission.RECORD_AUDIO)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }.toTypedArray()
                                        wakePermLauncher.launch(req)
                                    }
                                } else {
                                    viewModel.setWakeWordEnabled(false)
                                }
                            },
                            modifier = Modifier.testTag("wake_word_switch")
                        )
                    }

                    wakeNote?.let { note ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Primary Wake Phrase",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        JarvisSettings.WAKE_PHRASE_OPTIONS.forEach { phrase ->
                            FilterChip(
                                selected = settings.wakePhrase == phrase,
                                onClick = { viewModel.setWakePhrase(phrase) },
                                label = { Text(phrase) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Screen-OFF Wake Word WakeLock",
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                text = "Note: Some Android OEMs restrict microphone access when the screen is locked or Doze is active.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.screenOffWakeWordEnabled,
                            onCheckedChange = { viewModel.setScreenOffWakeWord(it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    if (voskProgress != null) {
                        LinearProgressIndicator(
                            progress = { voskProgress ?: 0f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!voskReady) {
                            Button(
                                enabled = voskProgress == null,
                                onClick = { viewModel.downloadVoskModel() },
                                modifier = Modifier.testTag("download_vosk_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Offline Vosk Model (~40 MB)")
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Vosk Model Installed",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { viewModel.deleteVoskModel() }) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Remove")
                            }
                        }
                    }
                    voskMsg?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 6. Language
            item {
                SettingsSectionCard(
                    number = "06",
                    title = "Language",
                    icon = Icons.Filled.Language
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AssistantLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = settings.language == lang,
                                onClick = { viewModel.setLanguage(lang) },
                                label = { Text(lang.displayName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                }
            }

            // 7. Theme
            item {
                SettingsSectionCard(
                    number = "07",
                    title = "Theme",
                    icon = Icons.Filled.Palette
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        JarvisThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.displayName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                }
            }

            // 8. Phone Control
            item {
                SettingsSectionCard(
                    number = "08",
                    title = "Phone Control",
                    icon = Icons.Filled.PhoneAndroid
                ) {
                    Text(
                        text = "Live Device Volumes (Verified Readback)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    volumes.forEach { reading ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${reading.stream.label.replaceFirstChar { it.uppercase() }}: ${reading.percentage}% (${reading.currentLevel}/${reading.maxLevel})",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { viewModel.adjustStreamVolume(reading.stream, "decrease") }
                                ) { Text("-15%") }
                                OutlinedButton(
                                    onClick = { viewModel.adjustStreamVolume(reading.stream, "increase") }
                                ) { Text("+15%") }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Confirm before calling contacts",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Switch(
                            checked = settings.confirmBeforeCall,
                            onCheckedChange = { viewModel.setConfirmBeforeCall(it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { viewModel.toggleFlashlightTest() }) {
                            Icon(
                                imageVector = Icons.Filled.FlashlightOn,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (flashlightOn) "Flashlight: ON" else "Test Flashlight")
                        }

                        val writeGranted = viewModel.isWriteSettingsGranted(context)
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Text(if (writeGranted) "Brightness Control: Allowed" else "Allow Brightness Control")
                        }

                        val accEnabled = viewModel.isAccessibilityEnabled()
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Text(if (accEnabled) "Screen Control: Active" else "Enable Screen Accessibility")
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Safety: JARVIS never inspects or types into banking, payment, wallet, or password-manager apps.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 9. Web Search
            item {
                SettingsSectionCard(
                    number = "09",
                    title = "Web Search",
                    icon = Icons.Filled.Public
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SearchApiProvider.entries.forEach { sp ->
                            FilterChip(
                                selected = settings.searchProvider == sp,
                                onClick = { viewModel.setSearchProvider(sp) },
                                label = { Text(sp.displayName) }
                            )
                        }
                    }

                    if (settings.searchProvider != SearchApiProvider.NONE_FALLBACK) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (settings.hasSearchKey) {
                                "Stored Search Key: ${settings.searchKeyPreview}"
                            } else {
                                "Enter ${settings.searchProvider.displayName} key (or leave empty to use Google Search fallback)."
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = searchKeyInput,
                            onValueChange = { searchKeyInput = it },
                            label = { Text("Search API Key") },
                            singleLine = true,
                            visualTransformation = if (showSearchKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showSearchKey = !showSearchKey }) {
                                    Text(if (showSearchKey) "Hide" else "Show")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("search_api_key_input")
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (searchKeyInput.isNotBlank()) {
                                        viewModel.saveSearchApiKey(searchKeyInput)
                                        searchKeyInput = ""
                                    }
                                }
                            ) { Text("Save Key") }
                            OutlinedButton(onClick = { viewModel.clearSearchApiKey() }) {
                                Text("Clear")
                            }
                            OutlinedButton(
                                onClick = { viewModel.testSearchConnection(settings.searchProvider, searchKeyInput) }
                            ) { Text("Test Search") }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { viewModel.testSearchConnection(SearchApiProvider.NONE_FALLBACK, "") }
                        ) { Text("Verify Internet & Search Fallback") }
                    }

                    searchTestMsg?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (msg.startsWith("Error:")) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
            }

            // 10. Speech Speed
            item {
                SettingsSectionCard(
                    number = "10",
                    title = "Speech Speed",
                    icon = Icons.Filled.Speed
                ) {
                    Text(
                        text = "Speech Rate: ${String.format(Locale.US, "%.2fx", settings.speechRate)}",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Slider(
                        value = settings.speechRate,
                        onValueChange = { viewModel.setSpeechRate(it) },
                        valueRange = 0.6f..1.8f,
                        steps = 11
                    )
                    Text(
                        text = "Voice Pitch: ${(settings.speechPitch * 100).roundToInt()}%",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Slider(
                        value = settings.speechPitch,
                        onValueChange = { viewModel.setSpeechPitch(it) },
                        valueRange = 0.7f..1.4f,
                        steps = 6
                    )
                }
            }

            // 11. Battery Optimization
            item {
                SettingsSectionCard(
                    number = "11",
                    title = "Battery Optimization",
                    icon = Icons.Filled.BatteryChargingFull
                ) {
                    val unrestricted = viewModel.isBatteryOptimizationIgnored(context)
                    Text(
                        text = if (unrestricted) {
                            "Status: Unrestricted (Doze exemptions active)."
                        } else {
                            "Status: Battery Optimized (Android may pause background wake-word listening during deep Doze)."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        }
                    ) {
                        Text("Open Android Battery Settings")
                    }
                }
            }

            // 12. About JARVIS
            item {
                SettingsSectionCard(
                    number = "12",
                    title = "About JARVIS",
                    icon = Icons.Outlined.Info
                ) {
                    Text(
                        text = "JARVIS Ultimate AI Assistant v1.0",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• Native Compose Canvas 3D Fibonacci Orb (700 particles)\n" +
                            "• Gemini Live WebSocket PCM Voice + OpenRouter SSE\n" +
                            "• English, Telugu (తెలుగు), and Hindi (हिन्दी)\n" +
                            "• Android Keystore AES-256-GCM Encrypted API Vault\n" +
                            "• Vosk Offline Wake-Word Foreground Microphone Service\n" +
                            "• 20 Verified Phone Control & Search Tools",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    number: String,
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = number,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}
