package com.tgmedia.app.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.delay

@Composable
fun AuthScreen(modifier: Modifier = Modifier) {
    val state by TelegramAuth.state.collectAsState()
    val error by TelegramAuth.error.collectAsState()

    // True while the person is typing another phone number from the code or password step.
    var changingNumber by remember { mutableStateOf(false) }
    val canChange = state is AuthState.WaitCode || state is AuthState.WaitPassword

    Column(
        modifier = modifier.fillMaxSize().imePadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("TG Media", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(24.dp))

        if (changingNumber && canChange) {
            InputStep(
                title = "Enter the correct phone number",
                label = "Phone number (+91...)",
                button = "Next",
                keyboard = KeyboardType.Phone,
                secret = false,
                initial = DEFAULT_CODE,
                onSubmit = {
                    changingNumber = false
                    TelegramAuth.submitPhone(cleanPhone(it))
                }
            )
            TextButton(onClick = { changingNumber = false }) { Text("Back") }
        } else when (val s = state) {
            is AuthState.Starting -> CircularProgressIndicator()
            is AuthState.WaitPhone -> InputStep(
                title = "Log in with your Telegram account",
                label = "Phone number (+91...)",
                button = "Next",
                keyboard = KeyboardType.Phone,
                secret = false,
                initial = DEFAULT_CODE,
                onSubmit = { TelegramAuth.submitPhone(cleanPhone(it)) }
            )
            is AuthState.WaitCode -> {
                InputStep(
                    title = s.sentTo,
                    label = "Code",
                    button = "Verify",
                    keyboard = KeyboardType.Number,
                    secret = false,
                    onSubmit = { TelegramAuth.submitCode(it) }
                )
                if (s.canResend) ResendButton(s)
            }
            is AuthState.WaitPassword -> InputStep(
                title = if (s.hint.isNotEmpty()) "Two-step password (hint: " + s.hint + ")" else "Two-step verification password",
                label = "Password",
                button = "Confirm",
                keyboard = KeyboardType.Password,
                secret = true,
                onSubmit = { TelegramAuth.submitPassword(it) }
            )
            is AuthState.Ready -> {
                Text("Logged in successfully", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { TelegramAuth.logout() }) { Text("Logout") }
            }
            is AuthState.LoggingOut -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text("Logging out...")
            }
            is AuthState.Unsupported -> Text("Unsupported login step: " + s.name)
            is AuthState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
        }

        if (canChange && !changingNumber) {
            TextButton(onClick = { changingNumber = true }) { Text("Change number") }
        }

        val e = error
        if (e != null) {
            Spacer(Modifier.height(16.dp))
            Text(e, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun InputStep(
    title: String,
    label: String,
    button: String,
    keyboard: KeyboardType,
    secret: Boolean,
    initial: String = "",
    onSubmit: (String) -> Unit
) {
    // The cursor starts after any text already filled in.
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val text = field.text
    Text(title, style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = field,
        onValueChange = { field = it },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(12.dp))
    Button(
        onClick = { onSubmit(if (secret) text else text.trim()) },
        enabled = text.isNotBlank() && text.trim() != initial
    ) { Text(button) }
}

private const val DEFAULT_CODE = "+91"

/** Removes spaces and dashes, and a second 91 or a leading 0 typed after +91. */
private fun cleanPhone(raw: String): String {
    var p = raw.filter { it.isDigit() || it == '+' }
    if (p.startsWith(DEFAULT_CODE)) {
        var rest = p.removePrefix(DEFAULT_CODE)
        if (rest.length == 12 && rest.startsWith("91")) rest = rest.drop(2)
        if (rest.length == 11 && rest.startsWith("0")) rest = rest.drop(1)
        p = DEFAULT_CODE + rest
    }
    return p
}

@Composable
private fun ResendButton(step: AuthState.WaitCode) {
    var left by remember(step) { mutableStateOf(step.waitSec) }
    // Goes up on every tap, so a failed resend can be tried again after a short wait.
    var tries by remember(step) { mutableStateOf(0) }
    LaunchedEffect(step, tries) {
        if (tries > 0) left = 30
        while (left > 0) {
            delay(1000)
            left--
        }
    }
    TextButton(
        onClick = {
            left = 30
            tries++
            TelegramAuth.resendCode()
        },
        enabled = left <= 0
    ) { Text(if (left > 0) "Resend code in " + left + "s" else "Resend code") }
}
