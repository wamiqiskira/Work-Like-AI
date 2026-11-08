package org.hyperstarit.keepitapp.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.hyperstarit.keepitapp.ui.theme.KeepItColors

/**
 * Sets the Deepgram and DeepSeek keys on the connected service.
 *
 * The keys are sent once and stored server-side; the sheet only gets their last four characters
 * back. A blank key field leaves the stored key alone, and "Clear" removes it again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProviderKeysSheet(cloud: PlanningClient, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var settings by remember { mutableStateOf<ProviderSettings?>(null) }
    var deepgram by remember { mutableStateOf("") }
    var deepseek by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("nova-3") }
    var language by remember { mutableStateOf("en") }
    var clearDeepgram by remember { mutableStateOf(false) }
    var clearDeepseek by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val loaded = cloud.providerSettings()
            settings = loaded
            model = loaded.deepgramModel
            language = loaded.deepgramLanguage
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            message = error.message ?: "The server settings could not be loaded."
        } finally {
            loading = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = KeepItColors.Surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Eyebrow("Your workspace")
            Text("AI and voice keys", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Keys are stored on your service, not in this app. Only the last four characters come back.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Text(
                    if (settings?.voiceEnabled == true) "Voice notes are ready." else "Voice notes need a Deepgram key.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    deepgram, { deepgram = it; clearDeepgram = false },
                    Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            if (settings?.deepgramKeySet == true) "Replace Deepgram key (${settings?.deepgramKeyHint})"
                            else "Deepgram API key",
                        )
                    },
                    placeholder = { Text("Paste the key from deepgram.com") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    singleLine = true,
                )
                if (settings?.deepgramKeySet == true || clearDeepgram) {
                    TextButton(onClick = { clearDeepgram = !clearDeepgram }) {
                        Text(if (clearDeepgram) "Keep the current Deepgram key" else "Clear the Deepgram key")
                    }
                }

                OutlinedTextField(
                    deepseek, { deepseek = it; clearDeepseek = false },
                    Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            if (settings?.deepseekKeySet == true) "Replace DeepSeek key (${settings?.deepseekKeyHint})"
                            else "DeepSeek API key",
                        )
                    },
                    placeholder = { Text("Optional while AI planning is off") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    singleLine = true,
                )
                if (settings?.deepseekKeySet == true || clearDeepseek) {
                    TextButton(onClick = { clearDeepseek = !clearDeepseek }) {
                        Text(if (clearDeepseek) "Keep the current DeepSeek key" else "Clear the DeepSeek key")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        model, { model = it }, Modifier.weight(1f),
                        label = { Text("Deepgram model") }, singleLine = true,
                    )
                    OutlinedTextField(
                        language, { language = it }, Modifier.weight(1f),
                        label = { Text("Language") }, singleLine = true,
                    )
                }

                message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Button(
                    onClick = {
                        saving = true
                        message = null
                        scope.launch {
                            try {
                                val saved = cloud.saveProviderSettings(
                                    ProviderSettingsUpdate(
                                        deepgramKey = when {
                                            clearDeepgram -> ""
                                            deepgram.isNotBlank() -> deepgram.trim()
                                            else -> null
                                        },
                                        deepseekKey = when {
                                            clearDeepseek -> ""
                                            deepseek.isNotBlank() -> deepseek.trim()
                                            else -> null
                                        },
                                        deepgramModel = model.trim().ifBlank { null },
                                        deepgramLanguage = language.trim().ifBlank { null },
                                    ),
                                )
                                settings = saved
                                deepgram = ""; deepseek = ""
                                clearDeepgram = false; clearDeepseek = false
                                message = "Saved on your service."
                                runCatching { cloud.loadConfig() }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                message = error.message ?: "The keys could not be saved."
                            } finally {
                                saving = false
                            }
                        }
                    },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(if (saving) "Saving…" else "Save keys") }
            }
        }
    }
}
