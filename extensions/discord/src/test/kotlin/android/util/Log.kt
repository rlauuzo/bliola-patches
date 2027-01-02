// SPDX-License-Identifier: AGPL-3.0-or-later

package android.util

import java.util.concurrent.CopyOnWriteArrayList

/** Keeps the warnings a test causes, as unit tests get only stubs of Android's log that throw. */
object Log {
    val warnings = CopyOnWriteArrayList<String>()

    @JvmStatic
    fun w(tag: String, message: String, error: Throwable): Int {
        warnings += "$tag: $message"
        return 0
    }
}
