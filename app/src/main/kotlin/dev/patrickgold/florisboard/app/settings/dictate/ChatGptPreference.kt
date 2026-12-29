package dev.patrickgold.florisboard.app.settings.dictate

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.dictate.provider.*
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceUiScope
import kotlinx.coroutines.*

@Composable
internal fun PreferenceUiScope<FlorisPreferenceModel>.ChatGptPreference(
    account: ProviderAccount?, roles: (@Composable () -> Unit)?,
) {
    var show by remember { mutableStateOf(false) }
    val title = stringResource(R.string.dictator_plan_title)
    Preference(
        icon = Icons.Default.SmartToy,
        title = title,
        summary = account?.let { listOf(it.chatModel, it.chatReasoning).filter(String::isNotEmpty).joinToString(" · ") }
            ?: stringResource(R.string.dictator_plan_hint),
        trailing = roles,
        onClick = { show = true },
    )
    if (show) PlanDialog(title, account) { show = false }
}

@Composable
private fun PlanDialog(title: String, account: ProviderAccount?, close: () -> Unit) {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf(emptyList<PlanResponses.Model>()) }
    var model by remember { mutableStateOf(account?.chatModel.orEmpty()) }
    var effort by remember { mutableStateOf(account?.chatReasoning.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var welcome by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    val selected = models.firstOrNull { it.slug == model }

    fun runTask(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = 0
        scope.launch {
            try {
                task()
            } catch (_: TimeoutCancellationException) {
                error = R.string.dictator_plan_retry
            } catch (e: CancellationException) {
                throw e
            } catch (e: ChatGptPlan.Failure) {
                error = when (e.status) {
                    400, 401, 403 -> R.string.dictator_plan_denied
                    429 -> R.string.dictator_plan_limit
                    else -> R.string.dictator_plan_retry
                }
            } catch (_: Exception) {
                error = R.string.dictator_plan_retry
            } finally {
                busy = false
            }
        }
    }

    suspend fun load() {
        email = ChatGptPlan.account()
        models = if (email == null) emptyList() else ChatGptPlan.catalog()
        if (email != null && models.isEmpty()) error = R.string.dictator_plan_empty
        val choice = models.firstOrNull { it.slug == model } ?: models.firstOrNull()
        model = choice?.slug.orEmpty()
        if (choice == null || effort !in choice.efforts) effort = ""
    }
    LaunchedEffect(Unit) { runTask { load() } }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.dictator_plan_info))
                email?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                if (email == null || error == R.string.dictator_plan_denied) {
                    Button(enabled = !busy, onClick = {
                        runTask {
                            welcome = ChatGptPlan.signIn(context)
                            load()
                        }
                    }) { Text(stringResource(R.string.dictator_plan_login)) }
                }
                if (email != null && error != 0) {
                    TextButton(enabled = !busy, onClick = { runTask { load() } }) {
                        Text(stringResource(R.string.dictator_plan_reload))
                    }
                }
                if (selected != null) {
                    PlanPicker(stringResource(R.string.dictator_plan_model), model, models.map { it.slug to it.name }) {
                        model = it
                        effort = ""
                    }
                    if (selected.efforts.isNotEmpty()) {
                        val levels = listOf("" to stringResource(R.string.dictator_plan_auto)) +
                            selected.efforts.map { it to effortLabel(it) }
                        PlanPicker(stringResource(R.string.dictator_plan_effort), effort, levels) { effort = it }
                    }
                }
                if (email != null) {
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/settings/usage")))
                    }) { Text(stringResource(R.string.dictator_plan_usage)) }
                    TextButton(enabled = !busy, onClick = {
                        runTask {
                            val revoked = ChatGptPlan.signOut()
                            prefs.dictate.providerAccounts.set(prefs.dictate.providerAccounts.get().remove(PlanResponses.ID))
                            email = null
                            models = emptyList()
                            if (!revoked) error = R.string.dictator_plan_revoke
                        }
                    }) { Text(stringResource(R.string.dictator_plan_logout)) }
                }
            }
        },
        confirmButton = {
            if (selected != null) TextButton(enabled = !busy && error == 0, onClick = {
                runTask {
                    val updated = ProviderAccount(providerId = PlanResponses.ID, displayName = title,
                        chatModel = model, chatReasoning = effort)
                    prefs.dictate.providerAccounts.set(prefs.dictate.providerAccounts.get().put(updated))
                    prefs.dictate.rewordingProviderId.set(PlanResponses.ID)
                    prefs.dictate.rewordingEnabled.set(true)
                    close()
                }
            }) { Text(stringResource(R.string.dictator_plan_apply)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(android.R.string.cancel)) } },
    )
    if (welcome) AlertDialog(
        onDismissRequest = { welcome = false },
        title = { Text(title) },
        text = { Text(stringResource(R.string.dictator_plan_welcome)) },
        confirmButton = { TextButton(onClick = { welcome = false }) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
private fun effortLabel(value: String) = when (value) {
    "none" -> stringResource(R.string.dictator_plan_none)
    "minimal" -> stringResource(R.string.dictator_plan_minimal)
    "low" -> stringResource(R.string.dictator_plan_low)
    "medium" -> stringResource(R.string.dictator_plan_medium)
    "high" -> stringResource(R.string.dictator_plan_high)
    "xhigh" -> stringResource(R.string.dictator_plan_xhigh)
    else -> value
}

@Composable
private fun PlanPicker(label: String, value: String, options: List<Pair<String, String>>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.labelLarge)
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(options.firstOrNull { it.first == value }?.second.orEmpty())
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { select(id); open = false })
            }
        }
    }
}
