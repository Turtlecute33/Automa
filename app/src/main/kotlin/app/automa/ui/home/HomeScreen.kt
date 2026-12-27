package app.automa.ui.home

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.automa.app
import app.automa.chat.ChatState
import app.automa.chat.Driver
import app.automa.env.Agent
import app.automa.env.Env
import app.automa.env.Setup
import app.automa.git.Repo
import app.automa.ui.Icons
import app.automa.ui.SectionHeader
import app.automa.ui.nav.Navigator
import app.automa.ui.nav.Route
import app.automa.ui.setup.SetupPanel
import app.automa.ui.userText
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The open sessions and the repositories. Before the setup is complete, the setup panel. */
@Composable
fun HomeScreen(nav: Navigator) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val setup by app.setup.state.collectAsStateWithLifecycle()
    val tabs by app.sessions.tabs.collectAsStateWithLifecycle()
    val chats by app.chats.tabs.collectAsStateWithLifecycle()
    val repos by app.repos.list.collectAsStateWithLifecycle()
    val agents by app.agents.installed.collectAsStateWithLifecycle()
    val clone by app.repos.clone.collectAsStateWithLifecycle()
    var cloning by rememberSaveable { mutableStateOf(false) }
    var home by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Repo?>(null) }
    var opening by remember { mutableStateOf<Repo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val ready = setup == Setup.State.Ready

    // The session notification needs this permission. Without it, the sessions work and the notification is hidden.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun started() {
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    var starting by remember { mutableStateOf<Job?>(null) }
    fun open(dir: String, agent: Agent?) {
        // One session for one tap: the open can wait for a DNS lookup, and a second tap opened a second session.
        if (starting?.isActive == true) return
        started()
        starting = scope.launch { nav.go(Route.Terminal(app.sessions.open(dir, agent))) }
    }
    fun chat(dir: String, agent: Agent) {
        started()
        nav.go(Route.Chat(app.chats.open(dir, agent)))
    }

    LifecycleResumeEffect(ready) {
        if (ready) scope.launch { app.repos.refresh() }
        onPauseOrDispose {}
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Automa") },
                actions = {
                    if (ready) IconButton(onClick = { open(Env.HOME, agent = null) }) { Icon(Icons.Terminal, "New shell") }
                    IconButton(onClick = { nav.go(Route.Settings) }) { Icon(Icons.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            if (ready) {
                ExtendedFloatingActionButton(
                    onClick = { cloning = true },
                    // The button has no spoken text of its own: TalkBack reads only the icon.
                    icon = { Icon(Icons.Add, "Clone a repository") },
                    text = { Text("Clone") },
                )
            }
        },
    ) { padding ->
        if (!ready) {
            LaunchedEffect(setup) { if (setup is Setup.State.Checking) app.setup.check() }
            SetupPanel(setup, onStart = { app.scope.launch { app.setup.run() } }, Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            if (tabs.isNotEmpty() || chats.isNotEmpty()) {
                item(key = "sessions") { SectionHeader("Open sessions") }
                items(chats, key = { "chat-${it.id}" }) { chat ->
                    ListItem(
                        onClick = { nav.go(Route.Chat(chat.id)) },
                        leadingContent = { Icon(Icons.Robot, null) },
                        supportingContent = { ChatStatus(app.chats.driver(chat.id)) },
                        trailingContent = {
                            IconButton(onClick = { app.chats.close(chat.id) }) { Icon(Icons.Close, "Close ${chat.title}") }
                        },
                    ) { Text(chat.title) }
                }
                items(tabs, key = { "tab-${it.id}" }) { tab ->
                    ListItem(
                        onClick = { nav.go(Route.Terminal(tab.id)) },
                        leadingContent = { Icon(Icons.Terminal, null) },
                        supportingContent = { Text(tab.exit?.let { "Ended with code $it" } ?: tab.dir) },
                        trailingContent = {
                            IconButton(onClick = { app.sessions.close(tab.id) }) { Icon(Icons.Close, "Close ${tab.title}") }
                        },
                    ) { Text(tab.title) }
                }
            }
            item(key = "h-home") { SectionHeader("No project") }
            item(key = "home") {
                // One tap runs Claude Code in the home folder. Without it, the row opens the sheet with the other agents.
                val claude = Agent.Claude in agents
                ListItem(
                    onClick = { if (claude) chat(Env.HOME, Agent.Claude) else home = true },
                    leadingContent = { Icon(Icons.Home, null) },
                    supportingContent = { Text(if (claude) "In your home folder" else "Agents and a shell. Install Claude Code in Settings.") },
                    trailingContent = if (claude) {
                        {
                            Row {
                                IconButton(onClick = { open(Env.HOME, Agent.Claude) }) { Icon(Icons.Terminal, "Claude Code in the terminal") }
                                IconButton(onClick = { home = true }) { Icon(Icons.More, "Other agents in the home folder") }
                            }
                        }
                    } else {
                        null
                    },
                ) { Text(if (claude) "Claude Code" else "Home folder") }
            }
            item(key = "repos") { SectionHeader("Repositories") }
            error?.let { text ->
                item(key = "error") {
                    Text(
                        text,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (repos.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No repositories. Clone one, or open a shell and use git.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            items(repos, key = { "repo-${it.name}" }) { repo ->
                ListItem(
                    onClick = { opening = repo },
                    leadingContent = { Icon(Icons.Folder, null) },
                    supportingContent = repo.branch?.let { { Text(it) } },
                ) { Text(repo.name) }
            }
            // Room for the Clone button.
            item(key = "end") { Spacer(Modifier.height(88.dp)) }
        }
    }

    // Also while a clone runs or has an error: the sheet comes back after a rotation or the app lock.
    if (ready && (cloning || clone != null)) CloneSheet(onDismiss = { cloning = false })
    val installed = listOf(Agent.Opencode) + Agent.ON_DEMAND.filter { it in agents }
    if (home) {
        OpenSheet(
            "Home folder",
            "No project",
            agents = installed,
            onDismiss = { home = false },
            onChat = { agent -> home = false; chat(Env.HOME, agent) },
            onTerminal = { agent -> home = false; open(Env.HOME, agent) },
        )
    }
    opening?.let { repo ->
        val dir = "${Env.REPOS}/${repo.name}"
        OpenSheet(
            repo.name,
            repo.branch,
            agents = installed,
            onDismiss = { opening = null },
            onChat = { agent -> opening = null; chat(dir, agent) },
            onTerminal = { agent -> opening = null; open(dir, agent) },
            onDelete = { opening = null; deleting = repo },
        )
    }
    deleting?.let { repo ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${repo.name}?") },
            text = { Text("Automa deletes the folder on this phone, also the changes that you did not push.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    error = null
                    // The app scope: the list is read again after the delete, also when this screen closes. The error shows on
                    // the screen (review KM-P-05).
                    app.scope.launch { runCatching { app.repos.delete(repo.name) }.onFailure { error = userText(it) } }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** What a chat does now, so that the list shows which one waits for the user. */
@Composable
private fun ChatStatus(driver: Driver?) {
    val status = remember(driver) { driver?.state?.map(::status)?.distinctUntilChanged() ?: emptyFlow() }
    val text by status.collectAsStateWithLifecycle(remember(driver) { now(driver) })
    Text(text, color = if (text == WAITS) MaterialTheme.colorScheme.primary else Color.Unspecified)
}

private fun now(driver: Driver?) = driver?.state?.value?.let(::status).orEmpty()

private fun status(s: ChatState) = when {
    s.login != null -> "Needs a login or a setting"
    s.ended != null -> "Ended"
    s.asks.isNotEmpty() -> WAITS
    s.starting -> "Starting"
    s.busy -> "Working"
    else -> "Ready"
}

private const val WAITS = "Waits for your answer"
