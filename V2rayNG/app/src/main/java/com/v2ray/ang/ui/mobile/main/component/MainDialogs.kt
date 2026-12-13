package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.compose.DeleteConfirmDialog

data class ServerDeleteTarget(
    val guid: String,
    val profileName: String,
) {
    companion object {
        val Saver = listSaver<ServerDeleteTarget?, String>(
            save = { target -> target?.let { listOf(it.guid, it.profileName) }.orEmpty() },
            restore = { ServerDeleteTarget(it[0], it[1]) },
        )
    }
}

@Composable
fun MainDialogs(
    showDelAllConfirm: Boolean,
    onDismissDelAll: () -> Unit,
    onConfirmDelAll: () -> Unit,
    showDelDuplicateConfirm: Boolean,
    onDismissDelDuplicate: () -> Unit,
    onConfirmDelDuplicate: () -> Unit,
    showDelInvalidConfirm: Boolean,
    onDismissDelInvalid: () -> Unit,
    onConfirmDelInvalid: () -> Unit,
    showRemoveConfirm: ServerDeleteTarget?,
    onDismissRemove: () -> Unit,
    onConfirmRemove: (String) -> Unit,
    showVerifiedBuildConfirm: Boolean,
    onDismissVerifiedBuild: () -> Unit,
    onConfirmVerifiedBuild: () -> Unit,
    showManualVerifiedConfirm: Boolean,
    onDismissManualVerified: () -> Unit,
    onConfirmManualVerified: () -> Unit,
) {
    if (showDelAllConfirm) {
        DeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_visible_profiles),
            onConfirm = onConfirmDelAll,
            onDismiss = onDismissDelAll
        )
    }
    if (showDelDuplicateConfirm) {
        DeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_duplicate_profiles),
            onConfirm = onConfirmDelDuplicate,
            onDismiss = onDismissDelDuplicate
        )
    }
    if (showDelInvalidConfirm) {
        DeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_invalid_profiles),
            onConfirm = onConfirmDelInvalid,
            onDismiss = onDismissDelInvalid
        )
    }
    if (showVerifiedBuildConfirm) {
        AlertDialog(
            onDismissRequest = onDismissVerifiedBuild,
            title = { Text(stringResource(R.string.healthy_build_verified_pool)) },
            text = { Text(stringResource(R.string.healthy_build_verified_confirmation)) },
            confirmButton = {
                TextButton(onClick = onConfirmVerifiedBuild) {
                    Text(stringResource(R.string.action_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissVerifiedBuild) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    if (showManualVerifiedConfirm) {
        AlertDialog(
            onDismissRequest = onDismissManualVerified,
            title = { Text(stringResource(R.string.healthy_manual_verified_test)) },
            text = { Text(stringResource(R.string.healthy_manual_verified_confirmation)) },
            confirmButton = {
                TextButton(onClick = onConfirmManualVerified) {
                    Text(stringResource(R.string.action_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissManualVerified) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    showRemoveConfirm?.let { target ->
        DeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_profile),
            itemName = target.profileName,
            onConfirm = { onConfirmRemove(target.guid) },
            onDismiss = onDismissRemove
        )
    }
}
