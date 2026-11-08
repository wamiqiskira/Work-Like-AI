package org.hyperstarit.keepitapp.work

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.android.billingclient.api.ProductDetails
import org.hyperstarit.keepitapp.R
import org.hyperstarit.keepitapp.data.ThemePref
import java.text.DateFormat
import java.util.Date

@Composable
internal fun AccountPanel(
    session: WorkSession?, account: AccountInfo?, baseUrl: String, pref: ThemePref, reducedMotion: Boolean,
    onSignIn: () -> Unit, onSignOut: () -> Unit, onConnect: (String) -> Unit, onRefresh: () -> Unit,
    onPlans: () -> Unit, onTheme: (Boolean) -> Unit, onMotion: (Boolean) -> Unit,
    onExport: () -> Unit, onImport: () -> Unit, onDeleteAccount: () -> Unit, onLicences: () -> Unit,
    onAiKeys: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var address by rememberSaveable(baseUrl) { mutableStateOf(baseUrl) }
    var connectionOpen by rememberSaveable { mutableStateOf(baseUrl.isBlank()) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Eyebrow("Your space")
            Text("A calmer way\nto get there.", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineLarge)
        }
        item { QuietCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(Icons.Outlined.PersonOutline, null, Modifier.padding(16.dp).size(24.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(session?.user?.name ?: "Make it your workspace", style = MaterialTheme.typography.titleMedium)
                    Text(session?.user?.email ?: "Sign in for AI planning and credits.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (session == null) {
                OutlinedButton(onClick = onSignIn, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(painterResource(R.drawable.google_g), null, Modifier.size(18.dp), tint = Color.Unspecified)
                    Spacer(Modifier.width(10.dp)); Text("Sign in with Google")
                }
                Text("Your notes and manual tasks can stay offline. AI planning needs an account and a connection.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onPlans) { Text("Explore plans") }
            } else {
                val usage = account?.usage
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Eyebrow(usage?.plan?.replaceFirstChar { it.uppercase() } ?: "Your plan")
                        Text(if (usage == null) "Check your allowance" else "${usage.remaining} credits left", style = MaterialTheme.typography.titleLarge)
                    }
                    TextButton(onClick = onRefresh) { Icon(Icons.Outlined.Refresh, "Refresh allowance") }
                }
                if (usage != null) {
                    LinearProgressIndicator(progress = { usage.remaining.toFloat() / usage.limit }, modifier = Modifier.fillMaxWidth())
                    Text("${usage.used} of ${usage.limit} used · resets ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(usage.resetsAt))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = onPlans, modifier = Modifier.fillMaxWidth()) { Text("Plans and credits") }
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        } }
        item { QuietCard {
            Text("Make yourself comfortable", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Dark appearance"); Text("A softer view after hours.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Switch(checked = pref != ThemePref.Light, onCheckedChange = onTheme, modifier = Modifier.semantics { contentDescription = "Dark appearance" })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Reduce motion"); Text("Keep illustrations and transitions still.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Switch(checked = reducedMotion, onCheckedChange = onMotion, modifier = Modifier.semantics { contentDescription = "Reduce motion" })
            }
        } }
        item { QuietCard {
            Text("Your projects, in your hands", style = MaterialTheme.typography.titleMedium)
            Text("Projects are saved on this phone. Keep a backup before changing phones or uninstalling.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Outlined.FileDownload, null, Modifier.size(18.dp)); Text(" Export projects") }
            TextButton(onClick = onImport) { Text("Import a project backup") }
        } }
        item { QuietCard {
            TextButton(onClick = { connectionOpen = !connectionOpen }) { Text(if (connectionOpen) "Workspace connection" else "Manage workspace connection") }
            if (connectionOpen) {
                Text("Connect the secure address of your Work Like AI service. This is where Google sign-in, credits and AI requests are managed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Workspace address") }, placeholder = { Text("https://api.example.com") }, singleLine = true)
                OutlinedButton(onClick = { onConnect(address) }, enabled = address.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Connect workspace") }
            }
        } }
        item { QuietCard {
            Text("AI and voice keys", style = MaterialTheme.typography.titleMedium)
            Text(
                "Deepgram powers voice-note transcripts; DeepSeek powers step breakdowns. Keys live on your service, never in the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onAiKeys,
                enabled = session != null && baseUrl.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Manage server keys") }
            if (session == null || baseUrl.isBlank()) {
                Text("Connect a workspace and sign in first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }
        item {
            TextButton(onClick = onLicences) { Text("About Work Like AI and open-source licences") }
            if (session != null) TextButton(onClick = onDeleteAccount) { Text("Delete cloud account", color = MaterialTheme.colorScheme.error) }
            Text("Built with care. Based on keepIT.\nSora + Manrope, under the Open Font License.", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun monthlyOffer(product: ProductDetails) = product.subscriptionOfferDetails?.firstOrNull {
    it.offerId == null && it.pricingPhases.pricingPhaseList.lastOrNull()?.billingPeriod == "P1M"
}

@Composable
internal fun PlansPanel(
    account: AccountInfo?, billingEnabled: Boolean, products: List<ProductDetails>, plans: List<CloudPlan>,
    onChoose: (ProductDetails) -> Unit, onSignIn: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val tiers = plans.ifEmpty { listOf(CloudPlan("free", "Free", 10, 0), CloudPlan("starter", "Starter", 35, 1), CloudPlan("pro", "Pro", 300, 5)) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Eyebrow("Room for your next idea")
            Text("Small price.\nMore possibility.", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineLarge)
            Text("One credit breaks a note into smaller steps. Your notes and manual tasks are always unlimited.", Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        tiers.forEachIndexed { index, tier -> item {
            val name = tier.name; val credits = tier.limit; val productId = tier.productId
            val product = products.firstOrNull { it.productId == productId }
            val phase = product?.let(::monthlyOffer)?.pricingPhases?.pricingPhaseList?.lastOrNull()
            val current = account?.usage?.plan == tier.id
            QuietCard(highlighted = index == 2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleLarge)
                    if (current) Text("YOUR PLAN", style = MaterialTheme.typography.labelSmall)
                    else if (index == 2) Text("MORE ROOM", style = MaterialTheme.typography.labelSmall)
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$credits", style = MaterialTheme.typography.displayMedium)
                    Text(" AI credits / month", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
                Text(when {
                    index == 0 -> "Free, every month"
                    phase != null -> "${phase.formattedPrice} / month"
                    index == 1 -> "US$1 / month · planned launch price"
                    else -> "US$5 / month · planned launch price"
                }, style = MaterialTheme.typography.titleMedium)
                Text("Unlimited manual tasks and notes\nEditable plans and smaller steps\nYour saved work stays accessible", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (index > 0) Button(
                    onClick = { if (account == null) onSignIn() else product?.let(onChoose) },
                    enabled = !current && (account == null || (billingEnabled && product != null && phase != null)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                ) { Text(when { current -> "Current plan"; account == null -> "Sign in to continue"; product == null || !billingEnabled -> "Subscriptions coming soon"; else -> "Choose $name" }) }
            }
        } }
        item {
            Text("Paid plans renew monthly until canceled. The price and terms shown by Google Play at checkout apply. Unused credits do not roll over. Canceling keeps access until the paid period ends.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onRestore, enabled = account != null && billingEnabled) { Text("Restore purchases") }
            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/account/subscriptions"))) }) { Text("Manage or cancel a subscription") }
            Spacer(Modifier.height(20.dp))
        }
    }
}
