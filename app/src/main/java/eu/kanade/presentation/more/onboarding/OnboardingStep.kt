package eu.kanade.presentation.more.onboarding

import androidx.compose.runtime.Composable

internal interface OnboardingStep {

    val isComplete: Boolean

    /** Whether going on now skips something the user can do in the settings later. */
    val isLeftForLater: Boolean get() = false

    @Composable
    fun Content()
}
