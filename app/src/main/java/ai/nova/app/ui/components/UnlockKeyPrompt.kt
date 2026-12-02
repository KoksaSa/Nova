package ai.nova.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.core.auth.AuthState
import kotlinx.coroutines.launch

/**
 * Пароль для ключа шифрования. Появляется, пока ключ не развёрнут на этом телефоне:
 * без него синхронизация не может расшифровать записи, а новые — отправить.
 *
 * Пароль нужен один раз на устройство: развёрнутый ключ сохраняется в Android Keystore.
 */
@Composable
fun UnlockKeyPrompt(c: AppContainer) {
    val auth by c.auth.state.collectAsStateWithLifecycle()
    var dismissed by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val unlocked = remember(tick, auth) { c.dataKeys.unlocked }
    if (dismissed || auth !is AuthState.SignedIn || unlocked) return

    PromptDialog(
        title = "Пароль аккаунта",
        text = "Записи в облаке зашифрованы. Введите пароль, чтобы развернуть ключ на этом телефоне — " +
            "он нужен только для ключа и на сервер не отправляется. Это делается один раз.",
        value = password,
        onChange = { password = it; error = null },
        onConfirm = {
            scope.launch {
                if (c.unlockEncryption(password)) {
                    password = ""
                    error = null
                    tick++
                    // Ключ появился — сразу обмениваемся с облаком.
                    c.onSignedIn()
                } else {
                    error = "Пароль не подошёл к сохранённой копии ключа"
                }
            }
        },
        onDismiss = { dismissed = true },
        confirm = "Развернуть",
        error = error,
        keyboardType = KeyboardType.Password,
        visualTransformation = PasswordVisualTransformation(),
    )
}
