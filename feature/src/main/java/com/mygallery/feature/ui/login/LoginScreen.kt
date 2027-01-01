package com.mygallery.feature.ui.login

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.feature.R

@Composable
fun LoginScreen(viewModel: LoginViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val closed = state.tdlib.status == TdlibStatus.CLOSED
    val phoneUnavailable = state.tdlib.status == TdlibStatus.AUTHENTICATING &&
        state.step == LoginStep.PHONE

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .padding(24.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.login_title),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = stringResource(R.string.login_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (closed) {
                Text(stringResource(R.string.login_closed))
                Button(
                    onClick = viewModel::restart,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.login_restart))
                }
            } else {
                Crossfade(
                    targetState = state.step,
                    animationSpec = tween(durationMillis = 300),
                ) { step ->
                    when (step) {
                        LoginStep.PHONE -> {
                            OutlinedTextField(
                                value = state.phoneNumber,
                                onValueChange = viewModel::onPhoneNumberChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.login_phone_label)) },
                                placeholder = { Text(stringResource(R.string.login_phone_hint)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                enabled = !state.isSubmitting && !phoneUnavailable,
                            )
                            Button(
                                onClick = viewModel::submitPhoneNumber,
                                modifier = Modifier.fillMaxWidth(),
                                enabled = state.phoneNumber.isNotBlank() &&
                                    !state.isSubmitting && !phoneUnavailable,
                            ) {
                                Text(stringResource(R.string.login_continue))
                            }
                        }
                        LoginStep.CODE -> {
                            Text(stringResource(R.string.login_code_message))
                            OutlinedTextField(
                                value = state.code,
                                onValueChange = viewModel::onCodeChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.login_code_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                                enabled = !state.isSubmitting,
                            )
                            Button(
                                onClick = viewModel::submitAuthenticationCode,
                                modifier = Modifier.fillMaxWidth(),
                                enabled = state.code.isNotBlank() && !state.isSubmitting,
                            ) {
                                Text(stringResource(R.string.login_verify))
                            }
                        }
                        LoginStep.PASSWORD -> {
                            Text(stringResource(R.string.login_password_message))
                            OutlinedTextField(
                                value = state.password,
                                onValueChange = viewModel::onPasswordChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.login_password_label)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                enabled = !state.isSubmitting,
                            )
                            Button(
                                onClick = viewModel::submitPassword,
                                modifier = Modifier.fillMaxWidth(),
                                enabled = state.password.isNotEmpty() && !state.isSubmitting,
                            ) {
                                Text(stringResource(R.string.login_verify_password))
                            }
                        }
                    }
                }

                if (state.isSubmitting || state.tdlib.status == TdlibStatus.AUTHENTICATING) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(32.dp),
                    )
                    Text(
                        text = stringResource(
                            if (phoneUnavailable) R.string.login_connecting else R.string.login_working,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                state.errorMessage?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
