package com.alo.downloader.ui.accounts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.alo.downloader.R
import com.alo.downloader.core.login.LoginProblem

@Composable
internal fun AddressBar(address: String, onAddressChange: (String) -> Unit, onGo: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = address,
            onValueChange = onAddressChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
        )
        TextButton(onClick = onGo) { Text(stringResource(R.string.site_open)) }
    }
}

@Composable
internal fun LoginProblemCard(text: String, showImportHint: Boolean, onReload: () -> Unit, onOtherWay: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer)
            if (showImportHint) {
                Text(
                    stringResource(R.string.login_problem_import_hint),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onClick = onReload) { Text(stringResource(R.string.reload)) }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onOtherWay) { Text(stringResource(R.string.login_try_other_way)) }
            }
        }
    }
}

@Composable
internal fun loginProblemText(kind: LoginProblem, detail: String, label: String): String = when (kind) {
    LoginProblem.RATE_LIMITED -> stringResource(R.string.login_problem_rate_limited, label)
    LoginProblem.BLOCKED -> stringResource(R.string.login_problem_blocked, label, detail.toIntOrNull() ?: 0)
    LoginProblem.SERVER_ERROR -> stringResource(R.string.login_problem_server, label, detail.toIntOrNull() ?: 0)
    LoginProblem.HTTP_ERROR -> stringResource(R.string.login_problem_http, label, detail.toIntOrNull() ?: 0)
    LoginProblem.NETWORK -> stringResource(R.string.login_problem_network, detail)
    LoginProblem.BLANK -> stringResource(R.string.login_problem_blank)
    LoginProblem.GOOGLE_SIGN_IN -> stringResource(R.string.login_problem_google, label)
}
