package io.github.stardomains3.oxproxion

/**
 * Implemented by screens that can hold unsaved user edits (settings screens, etc.).
 *
 * MainActivity checks this interface before force-popping the back stack
 * (e.g. when the user taps the Reader-mode notification action while sitting
 * on a different screen). If the top fragment reports unsaved changes, the
 * fragment shows its own Stay/Discard dialog instead of silently wiping edits.
 */
interface UnsavedChangesGuard {
    /** True when the user has edits that would be lost by leaving this screen. */
    fun hasUnsavedChanges(): Boolean

    /**
     * Shows the screen's normal "Discard changes?" dialog.
     * [onDiscard] is invoked only if the user confirms they want to leave.
     */
    fun showUnsavedChangesDialog(onDiscard: () -> Unit)
}
