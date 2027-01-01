package com.mygallery.feature.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.theme.GallerySpacing
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.feature.R

@Composable
fun TdlibStatusBanner(
    state: TdlibState,
    modifier: Modifier = Modifier,
) {
    if (state.status == TdlibStatus.IDLE || state.status == TdlibStatus.READY) return

    val isError = state.status == TdlibStatus.ERROR
    val title = stringResource(
        if (isError) R.string.tdlib_error_title else R.string.tdlib_title,
    )
    val message = when {
        isError -> UserErrorMessage.fromMessage(
            state.message,
            stringResource(R.string.tdlib_error_message),
        )
        else -> stringResource(
            when (state.status) {
                TdlibStatus.STARTING -> R.string.tdlib_starting
                TdlibStatus.WAITING_FOR_PARAMETERS -> R.string.tdlib_waiting_parameters
                TdlibStatus.WAITING_FOR_API_CREDENTIALS -> R.string.tdlib_waiting_api_credentials
                TdlibStatus.WAITING_FOR_PHONE_NUMBER -> R.string.tdlib_waiting_phone
                TdlibStatus.WAITING_FOR_CODE -> R.string.tdlib_waiting_code
                TdlibStatus.WAITING_FOR_PASSWORD -> R.string.tdlib_waiting_password
                TdlibStatus.LOGGING_OUT -> R.string.tdlib_logging_out
                TdlibStatus.CLOSING, TdlibStatus.CLOSED -> R.string.tdlib_closed
                else -> R.string.tdlib_authenticating
            },
        )
    }
    val container = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val content = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(GallerySpacing.small),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Row(
            modifier = Modifier.padding(GallerySpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.Error else Icons.Default.Cloud,
                contentDescription = null,
                tint = content,
            )
            Spacer(modifier = Modifier.width(GallerySpacing.medium))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = content,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = content,
                )
            }
        }
    }
}
