package com.cressu.screendock.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.cressu.screendock.R
import com.cressu.screendock.ui.theme.Palette

/** Back while mirroring / playing: confirm before ending the sender's session. */
@Composable
fun StopStreamingDialog(onStop: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        containerColor = Palette.bgRaised,
        titleContentColor = Palette.textPrimary,
        textContentColor = Palette.textSecondary,
        title = { Text(stringResource(R.string.stop_streaming_title)) },
        text = { Text(stringResource(R.string.stop_streaming_body)) },
        confirmButton = {
            TextButton(onClick = onStop) { Text(stringResource(R.string.stop_streaming_yes), color = Palette.error) }
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(stringResource(R.string.stop_streaming_no), color = Palette.accent) }
        },
    )
}
