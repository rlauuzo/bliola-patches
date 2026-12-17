// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.json.JSONObject
import org.junit.BeforeClass

class MembersTest {
    // Role 1 is colored and low, 2 uncolored and high, 3 colored and in between. 4 kicks, 5 is an administrator, and
    // 6 moderates members, a permission past 32 bits. The server's id is its @everyone role's.
    private val roles = ServerRoles(
        JSONObject(
            """{"id":"10","owner_id":"99","roles":[
            {"id":"10","permissions":"0"},
            {"id":"1","color":255,"position":1,"permissions":"0"},
            {"id":"2","color":0,"position":9,"permissions":"0"},
            {"id":"3","color":65280,"position":5,"permissions":"0"},
            {"id":"4","position":2,"permissions":"2"},
            {"id":"5","position":3,"permissions":"8"},
            {"id":"6","position":4,"permissions":"1099511627776"}]}"""
        )
    )

    private fun member(vararg roles: String) = Member(roles.toList(), null)

    @Test
    fun `colors a name with its highest colored role`() {
        assertEquals(65280, roles.color(listOf("1", "2", "3")))
        assertEquals(255, roles.color(listOf("1", "2", "missing")))
        assertNull(roles.color(listOf("2", "4")))
    }

    @Test
    fun `tags the owner, then the highest staff rank a member's roles give`() {
        assertEquals(StaffTag.OWNER, staffTag(roles, "99", member()))
        assertEquals(StaffTag.ADMIN, staffTag(roles, "7", member("4", "5")))
        assertEquals(StaffTag.MOD, staffTag(roles, "7", member("6")))
        assertEquals(StaffTag.MOD, staffTag(roles, "7", member("4")))
        assertNull(staffTag(roles, "7", member("1", "2")))
    }

    @Test
    fun `counts the permissions of the @everyone role`() {
        val everyoneKicks = ServerRoles(JSONObject("""{"id":"10","roles":[{"id":"10","permissions":"2"}]}"""))
        assertEquals(StaffTag.MOD, staffTag(everyoneKicks, "7", member()))
    }

    @Test
    fun `reads members from Ready's supplement in the order of its servers`() {
        FakeDiscord.received(
            "READY_SUPPLEMENTAL",
            """{"guilds":[{"id":"20"},{"id":"21"}],"merged_members":[[{"user_id":"7","roles":["1"]}],[{"user_id":"7","roles":["2"],"nick":"Seven"}]]}"""
        )
        assertEquals(listOf("1"), Members.memberOf("20", "7")?.roles)
        assertEquals("Seven", Members.memberOf("21", "7")?.nick)
    }

    // A message's members name no user: the author's is the author, a mention's the user mentioned.
    @Test
    fun `reads the members a message carries and its users`() {
        FakeDiscord.received(
            "MESSAGE_CREATE",
            """{"id":"30","channel_id":"9","guild_id":"22","author":{"id":"7"},"member":{"roles":["3"]},"content":"hi <@8>",
            "mentions":[{"id":"8","username":"eight","global_name":"Eight","member":{"roles":["4"],"nick":"Ocho"}}]}"""
        )
        assertEquals(listOf("3"), Members.memberOf("22", "7")?.roles)
        assertEquals("Ocho", Members.memberOf("22", "8")?.nick)
        val users = Members.usersOf("30")
        assertEquals("7", users?.author)
        assertEquals(listOf("Eight"), users?.mentions?.map { it.globalName })
    }

    @Test
    fun `gives a bot's message no author`() {
        FakeDiscord.received("MESSAGE_CREATE", """{"id":"31","channel_id":"9","guild_id":"22","author":{"id":"5","bot":true},"member":{"roles":["5"]}}""")
        assertNull(Members.usersOf("31")?.author)
        assertNull(Members.memberOf("22", "5"))
    }

    @Test
    fun `follows no members while no switch that uses them is on`() {
        board.set(user, false)
        try {
            FakeDiscord.received("MESSAGE_CREATE", """{"id":"91","channel_id":"1","guild_id":"22","author":{"id":"95"},"member":{"roles":["7"]}}""")
            assertNull(Members.usersOf("91"))
        } finally {
            board.set(user, true)
        }
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var user: Switch

        @JvmStatic
        @BeforeClass
        fun install() {
            FakeDiscord.install()
            // On for every test but the one that turns it off, as a switch that uses members is.
            user = board.add("coloredNames", "Chat", "Colored names", "", default = true, Applies.AT_ONCE)
            Members.follow(user)
        }
    }
}
