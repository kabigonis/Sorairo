package com.kabigonis.sorairo

import android.content.Context
import android.widget.Toast

/** The launcher activity while it is on screen. Kept so other code that sets it still compiles. */
internal var liveActivity: MainActivity? = null

/**
 * Pop-up messages are turned off: this does nothing on purpose. Every message in the app goes through here, so it can
 * be switched back on in one place.
 */
@Suppress("UNUSED_PARAMETER")
internal fun sorairoToast(context: Context, message: CharSequence, length: Int = Toast.LENGTH_SHORT) {
}
