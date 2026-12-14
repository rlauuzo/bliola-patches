// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.sharing

import kotlin.test.Test
import kotlin.test.assertEquals

class LoginCopyTest {
    private val stores = mutableListOf<String?>()
    private val login = LoginCopy(stores::add)

    private fun request(token: String, path: String = "/api/v9/users/@me", host: String = "discord.com") =
        login.onRequest("https://$host$path", listOf("authorization" to token))

    @Test
    fun `stores each account once when it is first used`() {
        request("a")
        request("a")
        request("b")

        assertEquals(listOf<String?>("a", "b"), stores)
    }

    @Test
    fun `removes the login on logout, and a late request does not bring it back`() {
        request("a")
        request("a", path = "/api/v9/auth/logout?source=settings")
        request("a")

        assertEquals(listOf("a", null), stores)
    }

    @Test
    fun `stores the next account after a logout`() {
        request("a", path = "/api/v9/auth/logout")
        request("b")

        assertEquals(listOf(null, "b"), stores)
    }

    @Test
    fun `ignores other hosts and the tokens of apps`() {
        request("a", host = "example.com")
        request("a", host = "discord.com.example.com")
        request("Bearer a")

        assertEquals(emptyList(), stores)
    }
}
