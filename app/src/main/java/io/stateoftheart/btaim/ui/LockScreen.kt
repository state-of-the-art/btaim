package io.stateoftheart.btaim.ui

import android.app.Activity
import android.app.KeyguardManager

/**
 * Runs [action] now, or, when the app is showing in front of the lock screen, once the user
 * has unlocked the phone (nothing happens if they give up). Everything that is not the remote
 * itself goes through this: the other screens, editing, the phone's clipboard.
 */
fun Activity?.whenUnlocked(action: () -> Unit) {
    val keyguard = this?.getSystemService(KeyguardManager::class.java)
    if (this == null || keyguard == null || !keyguard.isKeyguardLocked) { action(); return }
    keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
        override fun onDismissSucceeded() = action()
    })
}
