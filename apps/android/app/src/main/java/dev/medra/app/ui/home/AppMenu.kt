package dev.medra.app.ui.home

import android.app.Activity

/** What came of asking the system to uninstall an app. */
enum class UninstallOutcome { Removed, Cancelled, Failed }

/**
 * Reads the uninstaller's answer. Whether the package is still there is what counts: the installer can answer "cancelled"
 * after all, and the app being gone means it went. While it is there, OK or cancelled means the person said no, and
 * anything else (the installer's own error codes start at RESULT_FIRST_USER) means the system could not do it.
 */
fun uninstallOutcome(resultCode: Int, stillInstalled: Boolean): UninstallOutcome =
  when {
    !stillInstalled -> UninstallOutcome.Removed
    resultCode == Activity.RESULT_CANCELED || resultCode == Activity.RESULT_OK -> UninstallOutcome.Cancelled
    else -> UninstallOutcome.Failed
  }
