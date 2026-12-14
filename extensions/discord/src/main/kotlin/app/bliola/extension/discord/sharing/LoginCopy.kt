// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.sharing

/** Follows the account Phoenix sends its requests as, and [store]s its token, or null once it logs out. */
internal class LoginCopy(private val store: (String?) -> Unit) {
    private var stored: String? = null
    private var loggedOut: String? = null

    @Synchronized
    fun onRequest(url: String, headers: List<Pair<String, String>>) {
        if (!url.startsWith("https://discord.com/api/")) return
        // A value with a scheme, such as Bearer, is an app's token and not the account's.
        val token = headers.firstOrNull { it.first.equals("Authorization", ignoreCase = true) }?.second?.takeIf { ' ' !in it } ?: return
        if (url.substringBefore('?').endsWith("/auth/logout")) {
            loggedOut = token
            stored = null
            store(null)
        } else if (token != stored && token != loggedOut) {
            stored = token
            store(token)
        }
    }
}
