package app.automa.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.automa.app
import app.automa.git.Remote
import app.automa.git.Repos
import app.automa.ui.Icons
import app.automa.ui.userText

/**
 * Clone `owner/repo`, an https link, or account repositories after a GitHub login (DESIGN §6). The user can select
 * more than one account repository; they clone one after the other, and an error does not stop the others.
 */
@Composable
fun CloneSheet(onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val clone by app.repos.clone.collectAsStateWithLifecycle()
    val busy = clone?.running == true
    val login by app.prefs.login.collectAsStateWithLifecycle()
    val local by app.repos.list.collectAsStateWithLifecycle()
    val cloned = remember(local) { local.mapTo(HashSet()) { it.name } }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var input by rememberSaveable { mutableStateOf("") }
    var remotes by remember { mutableStateOf<List<Remote>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var started by remember { mutableStateOf(false) }

    LaunchedEffect(login) {
        if (login != null) remotes = runCatching { app.github.remotes() }.getOrElse { error = userText(it); emptyList() }
    }

    // The job runs in the app scope (Repos.start). The sheet closes when all are cloned; else it shows the errors, and the
    // repositories with an error stay selected.
    LaunchedEffect(clone) {
        val now = clone
        when {
            now == null -> if (started) onDismiss()
            now.running -> started = true
            else -> selected = selected.filterTo(HashSet()) { it in now.errors }
        }
    }

    fun clone(specs: List<String>) {
        error = null
        app.repos.start(app.scope, specs)
    }

    // The selection, else the typed name.
    val specs = selected.toList().ifEmpty { listOf(input).filter { it.isNotBlank() } }

    ModalBottomSheet(onDismissRequest = { app.repos.cancel(); onDismiss() }) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Clone a repository", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(300) },
                label = { Text("owner/repo or https link") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { clone(listOf(input)) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { clone(specs) }, enabled = !busy && specs.isNotEmpty()) {
                    Text(if (selected.size > 1) "Clone ${selected.size}" else "Clone")
                }
                if (busy) LoadingIndicator()
            }
            clone?.takeIf { it.running && it.line.isNotEmpty() }?.let {
                Text(it.line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            val errors = clone?.errors.orEmpty().map { (spec, e) -> "$spec: ${userText(e)}" } + listOfNotNull(error)
            if (errors.isNotEmpty()) Text(errors.joinToString("\n"), color = MaterialTheme.colorScheme.error)
            if (login == null) {
                Text(
                    "Log in to GitHub in Settings to see your repositories and to clone private ones.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        val list = remotes
        if (login != null && list == null) {
            LoadingIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally))
        }
        if (!list.isNullOrEmpty()) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 8.dp)) {
                items(list, key = { it.name }) { remote ->
                    val here = Repos.source(remote.name)?.name in cloned
                    val checked = remote.name in selected
                    ListItem(
                        checked = checked || here,
                        onCheckedChange = { selected = if (checked) selected - remote.name else selected + remote.name },
                        enabled = !busy && !here,
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        supportingContent = when {
                            here -> { { Text("Cloned") } }
                            remote.description.isNotBlank() -> { { Text(remote.description, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
                            else -> null
                        },
                        leadingContent = { Checkbox(checked = checked || here, onCheckedChange = null, enabled = !busy && !here) },
                        trailingContent = if (remote.private) {
                            { Icon(Icons.Lock, "Private") }
                        } else {
                            null
                        },
                    ) { Text(remote.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
