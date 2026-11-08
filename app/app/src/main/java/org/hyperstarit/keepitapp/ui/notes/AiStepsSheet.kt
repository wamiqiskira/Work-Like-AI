package org.hyperstarit.keepitapp.ui.notes

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.hyperstarit.keepitapp.AppContainer
import org.hyperstarit.keepitapp.data.NoteLimits
import org.hyperstarit.keepitapp.ui.theme.KeepItColors
import org.hyperstarit.keepitapp.ui.theme.accentButtonColors
import org.hyperstarit.keepitapp.work.CloudProblem
import org.hyperstarit.keepitapp.work.signInWithGoogle
import org.hyperstarit.keepitapp.work.stepsFromPlan

/**
 * Turns the open note into a handful of smaller steps with the planning service.
 *
 * The note is sent only when the user asks for it. Signing in and connecting the workspace happen
 * here, so the notes screen needs no separate account setup: a note can be broken down from the
 * editor itself. The preview is editable and nothing is written back until the user chooses
 * "Add steps to this note" or "Save as a separate note".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiStepsSheet(
    container: AppContainer,
    sourceTitle: String,
    sourceText: String,
    onAddToNote: (planTitle: String, steps: List<String>) -> Unit,
    onSaveAsNote: (planTitle: String, steps: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val cloud = container.planning
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val session by cloud.session.collectAsState()
    val account by cloud.account.collectAsState()

    var address by remember { mutableStateOf(cloud.baseUrl) }
    var planTitle by remember { mutableStateOf("") }
    var assumptions by remember { mutableStateOf(emptyList<String>()) }
    var steps by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun usableSteps() = steps.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }

    suspend fun generate() {
        busy = true
        error = null
        try {
            if (cloud.account.value == null) cloud.refreshAccount()
            val goal = buildString {
                if (sourceTitle.isNotBlank()) {
                    append(sourceTitle.trim())
                    append("\n\n")
                }
                append(sourceText.trim())
            }.take(6000)
            val draft = cloud.plan(
                goal = goal,
                context = "A personal note. Break it into small, concrete steps a person can do one at a time.",
            )
            planTitle = draft.title
            assumptions = draft.assumptions
            steps = stepsFromPlan(draft)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = if (problem is CloudProblem && problem.code == "quota_exceeded") {
                "You have used this month's AI credits. Open the menu → Projects → You to see plans and credits."
            } else if (problem is CloudProblem && problem.code == "planner_unconfigured") {
                "AI planning is being set up. Please try again once the workspace is ready."
            } else {
                problem.message ?: "The planner could not be reached. Please try again."
            }
        } finally {
            busy = false
        }
    }

    // The plan is made only when the user taps "Break it down": opening the sheet costs nothing.
    fun signIn() {
        scope.launch {
            busy = true
            error = null
            try {
                if (cloud.baseUrl.isBlank()) {
                    cloud.configure(address)
                    cloud.loadConfig()
                }
                val activity = requireNotNull(context.findActivity()) { "Sign-in needs the app window." }
                signInWithGoogle(activity, cloud)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                error = problem.message ?: "Google sign-in did not complete."
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = KeepItColors.Surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = KeepItColors.AccentInk,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "  Smaller steps",
                    color = KeepItColors.Text,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            Text(
                text = if (session != null && account != null) {
                    "This note is sent to AI to be broken into bite-sized steps. You review and edit them before anything is added. ${account!!.usage.remaining} AI plans left this month."
                } else {
                    "This note is sent to AI to be broken into bite-sized steps. You review and edit them before anything is added. Your free plan includes 10 AI plans."
                },
                color = KeepItColors.TextMuted,
                fontSize = 13.sp,
            )

            when {
                session == null -> SignInBlock(
                    address = address,
                    onAddress = { address = it },
                    needsAddress = cloud.baseUrl.isBlank(),
                    busy = busy,
                    error = error,
                    onSignIn = ::signIn,
                    onDismiss = onDismiss,
                )

                steps == null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (busy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = "  Breaking your note into steps…",
                                color = KeepItColors.TextMuted,
                                fontSize = 14.sp,
                            )
                        }
                    } else {
                        error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                        }
                        if (error == null) {
                            Text(
                                "Signed in. One credit is used when the plan is made; you can review and edit the steps before saving them.",
                                color = KeepItColors.TextMuted,
                                fontSize = 13.sp,
                            )
                        }
                        Button(
                            onClick = { scope.launch { generate() } },
                            colors = accentButtonColors(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) { Text(if (error == null) "Break it down · 1 credit" else "Try again") }
                    }
                }

                else -> {
                    if (planTitle.isNotBlank()) {
                        Text(planTitle, color = KeepItColors.Text, style = MaterialTheme.typography.titleMedium)
                    }
                    if (assumptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Assumptions", color = KeepItColors.TextFaint, fontSize = 11.sp)
                            assumptions.forEach { assumption ->
                                Text("• $assumption", color = KeepItColors.TextMuted, fontSize = 12.sp)
                            }
                        }
                    }
                    HorizontalDivider(color = KeepItColors.BorderSubtle)
                    steps.orEmpty().forEachIndexed { index, step ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = step,
                                onValueChange = { value ->
                                    steps = steps.orEmpty().toMutableList().also {
                                        it[index] = value.take(NoteLimits.CHECKLIST_ITEM_TEXT)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                textStyle = MaterialTheme.typography.bodyMedium,
                                maxLines = 3,
                            )
                            IconButton(
                                onClick = {
                                    steps = steps.orEmpty().toMutableList().also { it.removeAt(index) }
                                },
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove this step", tint = KeepItColors.TextFaint)
                            }
                        }
                    }
                    TextButton(
                        onClick = { steps = steps.orEmpty() + "" },
                        enabled = steps.orEmpty().size < NoteLimits.CHECKLIST_ITEMS,
                    ) { Text("Add a step of my own") }

                    Spacer(Modifier.size(4.dp))
                    Button(
                        onClick = { onAddToNote(planTitle, usableSteps()) },
                        enabled = usableSteps().isNotEmpty(),
                        colors = accentButtonColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) { Text("Add steps to this note") }
                    OutlinedButton(
                        onClick = { onSaveAsNote(planTitle, usableSteps()) },
                        enabled = usableSteps().isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) { Text("Save as a separate note") }
                    Text(
                        text = "Adding to this note turns it into a checklist; each line of text becomes an item. Each generated plan uses one credit from your free 10.",
                        color = KeepItColors.TextFaint,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun SignInBlock(
    address: String,
    onAddress: (String) -> Unit,
    needsAddress: Boolean,
    busy: Boolean,
    error: String?,
    onSignIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    Text(
        text = "Break this note into steps with AI. Sign in with Google to continue; your free plan includes 10 AI plans, and your note stays on this phone until you ask for a plan.",
        color = KeepItColors.TextMuted,
        fontSize = 14.sp,
    )
    if (needsAddress) {
        OutlinedTextField(
            value = address,
            onValueChange = onAddress,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Workspace address") },
            placeholder = { Text("https://api.example.com") },
            singleLine = true,
        )
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    Button(
        onClick = onSignIn,
        enabled = !busy && (address.isNotBlank() || !needsAddress),
        colors = accentButtonColors(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(16.dp),
    ) { Text(if (busy) "Signing in…" else "Sign in with Google") }
    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
        Text("Not now", color = KeepItColors.TextMuted)
    }
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
