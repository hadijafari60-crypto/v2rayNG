package com.v2ray.ang.healthy

internal data class VerifiedFailoverCandidates(
    val picker: List<String>,
    val backups: List<String>,
)

internal sealed interface VerifiedGuardDecision {
    data object NoAction : VerifiedGuardDecision
    data class RetryAfter(val delayMillis: Long) : VerifiedGuardDecision
    data object AwaitValidatedInternet : VerifiedGuardDecision
    data class SwitchServer(
        val guid: String,
        val notifyPoolExhausted: Boolean = false,
    ) : VerifiedGuardDecision
}

/**
 * Pure guard state machine. Runtime scheduling and service restart are owned by the caller.
 *
 * A single failed probe never changes the selected server. The same server must fail again
 * after the configured delay, and failover is prohibited without validated underlying internet.
 */
internal class VerifiedFailoverPolicy {
    private var pendingFailureGuid: String? = null
    private val failedGuids = linkedSetOf<String>()
    private var backupFallbackNotified = false

    fun onProbeResult(
        activeGuid: String,
        succeeded: Boolean,
        validatedUnderlyingInternet: Boolean,
        candidates: VerifiedFailoverCandidates,
    ): VerifiedGuardDecision {
        if (succeeded) {
            if (pendingFailureGuid == activeGuid) pendingFailureGuid = null
            failedGuids.remove(activeGuid)
            return VerifiedGuardDecision.NoAction
        }

        if (pendingFailureGuid != activeGuid) {
            pendingFailureGuid = activeGuid
            return VerifiedGuardDecision.RetryAfter(RETRY_DELAY_MILLIS)
        }

        if (!validatedUnderlyingInternet) {
            return VerifiedGuardDecision.AwaitValidatedInternet
        }

        pendingFailureGuid = null
        failedGuids += activeGuid
        val nextPicker = candidates.picker.firstOrNull { it !in failedGuids }
        if (nextPicker != null) {
            return VerifiedGuardDecision.SwitchServer(nextPicker)
        }

        val firstBackup = candidates.backups.firstOrNull { it !in failedGuids }
        if (firstBackup != null) {
            pendingFailureGuid = null
            val notify = !backupFallbackNotified
            backupFallbackNotified = true
            return VerifiedGuardDecision.SwitchServer(firstBackup, notifyPoolExhausted = notify)
        }

        return VerifiedGuardDecision.NoAction
    }

    /** A service restart invalidates an in-flight retry, but keeps this session's fail history. */
    fun onServiceStopped() {
        pendingFailureGuid = null
    }

    fun onManualSelectionChanged() {
        pendingFailureGuid = null
        failedGuids.clear()
        backupFallbackNotified = false
    }

    companion object {
        const val RETRY_DELAY_MILLIS = 20_000L
        const val PICKER_SIZE = 5
    }
}
