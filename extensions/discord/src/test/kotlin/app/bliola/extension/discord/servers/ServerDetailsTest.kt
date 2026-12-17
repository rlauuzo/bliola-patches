// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.servers

import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.json.JSONObject

class ServerDetailsTest {
    private val locale = Locale.getDefault()
    private val zone = TimeZone.getDefault()

    @BeforeTest
    fun fixLocale() {
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @AfterTest
    fun restoreLocale() {
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    @Test
    fun `reads each detail from the server and the membership`() {
        val guild = JSONObject(
            """{"approximate_member_count":12345,"roles":[{},{},{}],"premium_subscription_count":7,"premium_tier":2,"verification_level":4}"""
        )
        val member = JSONObject("""{"joined_at":"2021-03-04T05:06:07.000000+00:00"}""")

        assertEquals(
            listOf(
                "Created" to "January 1, 2015",
                "Joined" to "March 4, 2021",
                "Members" to "12,345",
                "Roles" to "3",
                "Boosts" to "7 (level 2)",
                "Verification" to "Highest"
            ),
            detailRows(SERVER, guild, member)
        )
    }

    @Test
    fun `reads the microseconds of a join time as a fraction of a second`() {
        val member = JSONObject("""{"joined_at":"2021-03-04T23:59:30.999999+00:00"}""")

        assertEquals("March 4, 2021", detailRows(SERVER, JSONObject(), member).toMap()["Joined"])
    }

    @Test
    fun `leaves out what Discord did not send or does not know`() {
        val guild = JSONObject("""{"verification_level":9}""")
        val member = JSONObject("""{"joined_at":"yesterday"}""")

        assertEquals(listOf("Created"), detailRows(SERVER, guild, member).map { it.first })
    }

    private companion object {
        // The first snowflake id, made at Discord's epoch.
        const val SERVER = "0"
    }
}
