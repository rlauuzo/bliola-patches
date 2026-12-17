// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.servers

import app.reseam.discord.phoenix.discord.Guild
import app.reseam.discord.phoenix.discord.GuildMember
import app.reseam.discord.phoenix.rest.GetCurrentGuildMember
import app.reseam.discord.phoenix.rest.GetGuild
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.rest.RestResponse
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Server data Phoenix keeps only in its own cache, fetched from Discord once a session per server and shared by the
 * server features. A failed fetch is forgotten, so the next call fetches again. Discord's objects may lack any field,
 * so read them through their `json` with `opt`, not their typed getters, which throw.
 */
internal object GuildData {
    private val guilds = ConcurrentHashMap<String, CompletableFuture<Guild>>()
    private val ownMembers = ConcurrentHashMap<String, CompletableFuture<GuildMember>>()

    /** The server, with its approximate member and online counts. */
    fun guild(server: String): CompletableFuture<Guild> =
        guilds.once(server) { Rest.get(GetGuild, server, query = mapOf("with_counts" to "true")) }

    /** The user's own membership of the server. */
    fun ownMember(server: String): CompletableFuture<GuildMember> =
        ownMembers.once(server) { Rest.get(GetCurrentGuildMember, server) }

    private fun <T> ConcurrentHashMap<String, CompletableFuture<T>>.once(
        server: String,
        fetch: () -> CompletableFuture<RestResponse<T>>
    ): CompletableFuture<T> {
        val fetched = computeIfAbsent(server) { fetch().thenApply { it.body } }
        fetched.whenComplete { _, error -> if (error != null) remove(server, fetched) }
        return fetched
    }
}
