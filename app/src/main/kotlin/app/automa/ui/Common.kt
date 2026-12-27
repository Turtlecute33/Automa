package app.automa.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.GeneralSecurityException
import javax.net.ssl.SSLException

/** The one place that turns an exception into text for the user. */
fun userText(e: Throwable): String = when (e) {
    is UnknownHostException -> "No connection to the server"
    is SocketTimeoutException -> "The connection timed out"
    is SSLException -> "The secure connection failed"
    is GeneralSecurityException -> "The keys cannot be opened now. Try again."
    is IOException, is IllegalArgumentException -> e.message ?: "The operation failed"
    else -> "The operation failed (${e.javaClass.simpleName})"
}

/** Opens an https [url] in the browser. Nothing happens when the device has no browser. */
fun openLink(context: Context, url: String) {
    if (url.startsWith("https://")) { val _ = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } }
}

/** The keyboard must not learn from the fields in [content] (secrets). DESIGN §7. */
@Composable
fun PrivateTextInput(content: @Composable () -> Unit) = InterceptPlatformTextInput(
    interceptor = { request, next ->
        next.startInputMethod(
            PlatformTextInputMethodRequest { info ->
                request.createInputConnection(info).also {
                    info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            },
        )
    },
    content = content,
)

/**
 * A field for a key or another secret: hidden text, a password keyboard, and no copy. [onChange] gets the text, at most
 * [max] characters. The text is not in the saved state of the screen.
 */
@Composable
fun SecretField(label: String, max: Int, onChange: (String) -> Unit) {
    // Not rememberTextFieldState(): it saves the text.
    val field = remember { TextFieldState() }
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { change(it.take(max)) } }
    PrivateTextInput {
        OutlinedSecureTextField(
            field,
            label = { Text(label) },
            // Compose gives the real text of a secure field to each accessibility service: only dots go out (review SEC-29).
            modifier = Modifier.fillMaxWidth().semantics { editableText = AnnotatedString("•".repeat(field.text.length)) },
        )
    }
}

/** No screenshots, no screen recording and no recents preview while this is shown. DESIGN §7. */
@Composable
fun SecureWindow() {
    val activity: Activity? = LocalActivity.current
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** The title of a group of list rows. */
@Composable
fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}
