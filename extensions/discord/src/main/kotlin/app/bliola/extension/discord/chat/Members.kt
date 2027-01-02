// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.Redraws
import app.bliola.extension.discord.phoenix.onSharePage
import app.bliola.extension.discord.servers.GuildData
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.discord.BitwisePermissionFlags
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GatewayEvent
import app.reseam.discord.phoenix.gateway.GuildMemberUpdate
import app.reseam.discord.phoenix.gateway.GuildMembersChunk
import app.reseam.discord.phoenix.gateway.GuildRoleCreate
import app.reseam.discord.phoenix.gateway.GuildRoleDelete
import app.reseam.discord.phoenix.gateway.GuildRoleUpdate
import app.reseam.discord.phoenix.gateway.GuildUpdate
import app.reseam.discord.phoenix.gateway.PassiveUpdateV2
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.gateway.ReadySupplemental
import app.reseam.discord.phoenix.gateway.Resumed
import app.reseam.discord.phoenix.gateway.VoiceStateUpdate
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.WebSocket
import app.reseam.discord.phoenix.json.RawObject
import app.reseam.discord.phoenix.rest.GetChannel
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.Component
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_MEMBERS = 5000
private const val MAX_MESSAGES = 1000
private const val REFETCH_NS = 30_000_000_000L

// How long a request for members waits for others to join it, and for Discord's own request, which the gateway answers
// in about 200 ms.
private const val GATHER_NS = 300_000_000L

// The gateway closes a connection that sends more than 120 messages a minute.
private const val ASK_SPACING_NS = 1_000_000_000L

// Discord's gateway takes up to 100 users in a request for members.
private const val MAX_REQUESTED = 100

// Discord's identify and resume, the first message it sends on each gateway connection.
private val GATEWAY_OPENINGS = listOf("{\"op\":2,", "{\"op\":6,")

// The member list Discord shows beside a chat, which the runtime has no event for.
private val GuildMemberListUpdate = GatewayEvent("GUILD_MEMBER_LIST_UPDATE", ::RawObject)

/** A member's role ids and server nickname. */
internal data class Member(val roles: List<String>, val nick: String?)

/** A user a message mentions. */
internal data class Mention(val id: String, val globalName: String?, val username: String?)

/** The channel of a message, its author, null for a bot or webhook, and the users it mentions. */
internal data class MessageUsers(val channel: String, val author: String?, val mentions: List<Mention>)

/**
 * Server members as Discord's gateway sends them, the users of messages, and each server's roles, for the features
 * that mark members by role. Call [follow] when a feature registers its hooks. Reads return null until their data is
 * in, and views are drawn again once it comes or changes.
 */
internal object Members {
    /** What [fetch] gives by id. A failed fetch is tried again after a while, not at every draw. */
    private class Fetched<T : Any>(private val fetch: (String) -> CompletableFuture<T>) {
        val values = ConcurrentHashMap<String, T>()
        private val fetchedAt = ConcurrentHashMap<String, Long>()

        /** Null until the value is in, which draws the views again. */
        operator fun get(id: String): T? {
            values[id]?.let { return it }
            val now = System.nanoTime()
            var due = false
            fetchedAt.compute(id) { _, at -> if (at == null || now - at > REFETCH_NS) now.also { due = true } else at }
            if (due) {
                // Before Discord's first request Rest throws without sending one, so the next draw may try again.
                runCatching { fetch(id) }.onFailure { fetchedAt.remove(id) }.getOrNull()?.thenAccept {
                    values[id] = it
                    Redraws.request(drawn)
                }
            }
            return null
        }
    }

    // A new session replaces these, so a fetch the last one started keeps its value to itself.
    private class Session {
        val roles = Fetched { server -> GuildData.guild(server).thenApply { ServerRoles(it.json) } }

        // The server of each channel, empty for direct messages.
        val servers = Fetched { channel ->
            Rest.get(GetChannel, channel).thenApply { Optional.ofNullable(it.body.json.opt("guild_id") as? String) }
        }
    }

    private val members = Recent<Pair<String, String>, Member>(MAX_MEMBERS)
    private val messages = Recent<String, MessageUsers>(MAX_MESSAGES)
    private val drawn = CopyOnWriteArraySet<Component>()
    private val following = AtomicBoolean()
    private val worker = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "bliola-members").apply { isDaemon = true } }

    // All guarded by [wanted]. [askedAt] and [lastAsk] hold only requests on the open connection.
    private val wanted = LinkedHashSet<Pair<String, String>>()
    private val askedAt = latest<Pair<String, String>, Long>(MAX_MEMBERS)
    private var lastAsk: Long? = null

    @Volatile
    private var session = Session()

    @Volatile
    private var openedSocketId: Int? = null

    @Volatile
    private var loggedInSocketId: Int? = null

    /** [server]'s roles and [user]'s membership of it. */
    fun inServer(server: String, user: String): Pair<ServerRoles, Member>? {
        val roles = session.roles[server]
        val member = memberOf(server, user) ?: return null.also { want(server, user) }
        return roles?.let { it to member }
    }

    fun memberOf(server: String, user: String): Member? = members[server to user]

    fun usersOf(message: String): MessageUsers? = messages[message]

    /** The server [channel] is in, null for direct messages too. The server rail may show another one than the chat's. */
    fun serverOf(channel: String): String? = session.servers[channel]?.orElse(null)

    /**
     * Follows members until Discord restarts, for a feature that marks them in the views of [component]. Call it inside
     * the feature's `switch.gated` of a switch that applies after a restart, so Discord's gateway events are parsed for
     * members only in a session such a switch launched on.
     */
    fun follow(component: Component) {
        drawn += component
        if (!following.compareAndSet(false, true)) return
        // A throw in a gateway handler would undo the other features' edits of the event, so every field is read as
        // optional.
        Phoenix.ungated {
            readMessages(null) { message -> read(message.json) }
            Host.on(WebSocket.SendText) { send ->
                val opening = send.payload.decodeToString(endIndex = minOf(send.payload.size, GATEWAY_OPENINGS[0].length))
                // The share page's connection closes with that page.
                if (opening in GATEWAY_OPENINGS && !onSharePage.get()) {
                    loggedInSocketId = null
                    openedSocketId = send.id
                }
                true
            }
            Host.on(WebSocket.Close) { close ->
                if (close.id == loggedInSocketId) loggedInSocketId = null
                true
            }
            Gateway.on(Ready) { ready ->
                if (onSharePage.get()) return@on true
                // A new session may be another account's, and the servers' roles may have changed meanwhile.
                members.clear()
                synchronized(wanted) { wanted.clear() }
                loggedIn()
                session = Session()
                GuildData.clear()
                mergedMembers(ready.json)
                // Views drawn before, of messages Phoenix saved, wait for what was just cleared.
                Redraws.request(drawn)
                true
            }
            Gateway.on(Resumed) {
                if (!onSharePage.get()) loggedIn()
                true
            }
            Gateway.on(ReadySupplemental) { mergedMembers(it.json); true }
            Gateway.on(GuildMembersChunk) { stored(it.json.opt("guild_id"), it.json.optJSONArray("members").objects()); true }
            Gateway.on(PassiveUpdateV2) { stored(it.json.opt("guild_id"), it.json.optJSONArray("updated_members").objects()); true }
            Gateway.on(GuildMemberUpdate) { stored(it.json.opt("guild_id"), listOf(it.json)); true }
            Gateway.on(VoiceStateUpdate) { state ->
                refreshIf(store(state.json.opt("guild_id"), state.json.optJSONObject("member"), state.json.opt("user_id")))
                true
            }
            Gateway.on(GuildMemberListUpdate) { list ->
                val ops = list.json.optJSONArray("ops").objects()
                val items = ops.flatMap { op -> op.optJSONArray("items").objects() + listOfNotNull(op.optJSONObject("item")) }
                stored(list.json.opt("guild_id"), items.mapNotNull { it.optJSONObject("member") })
                true
            }
            Gateway.on(GuildRoleCreate) { event ->
                event.json.optJSONObject("role")?.let { role -> changed(event.json.opt("guild_id")) { it.withRole(role) } }
                true
            }
            Gateway.on(GuildRoleUpdate) { event ->
                event.json.optJSONObject("role")?.let { role -> changed(event.json.opt("guild_id")) { it.withRole(role) } }
                true
            }
            Gateway.on(GuildRoleDelete) { event ->
                (event.json.opt("role_id") as? String)?.let { id -> changed(event.json.opt("guild_id")) { it.withoutRole(id) } }
                true
            }
            Gateway.on(GuildUpdate) { event ->
                (event.json.opt("owner_id") as? String)?.let { owner -> changed(event.json.opt("id")) { it.withOwner(owner) } }
                true
            }
        }
    }

    // A server's roles fetched this session follow the changes Discord's gateway sends, and the views are drawn again when
    // they change. A server whose roles are not in yet loses its cached fetch, since server details may have fetched it
    // before the change.
    private fun changed(server: Any?, change: (ServerRoles) -> ServerRoles) {
        if (server !is String) return
        var changed = false
        val roles = session.roles.values.computeIfPresent(server) { _, roles -> change(roles).also { changed = it !== roles } }
        if (roles == null) GuildData.forgetGuild(server) else if (changed) Redraws.request(drawn)
    }

    // Discord asks the gateway for the authors of messages it loads, but a restarted Discord takes the members of the
    // messages it saved from its own cache, unseen. So a member a view still waits for is asked for after a moment, the
    // way Discord asks, and arrives in a member chunk.
    private fun want(server: String, user: String) {
        synchronized(wanted) { if (wanted.add(server to user) && wanted.size == 1) askSoon() }
    }

    private fun askSoon() {
        val spacingLeft = lastAsk?.let { it + ASK_SPACING_NS - System.nanoTime() } ?: 0
        worker.schedule(::ask, maxOf(GATHER_NS, spacingLeft), TimeUnit.NANOSECONDS)
    }

    private fun loggedIn() {
        loggedInSocketId = openedSocketId
        synchronized(wanted) {
            // Requests sent on the previous connection may have gone unanswered.
            askedAt.clear()
            lastAsk = null
            if (wanted.isNotEmpty()) askSoon()
        }
    }

    // Without a connection the members stay wanted until one logs in. A member not found is asked for again after a while,
    // not at every draw.
    private fun ask() {
        val socketId = loggedInSocketId ?: return
        val now = System.nanoTime()
        val asked = synchronized(wanted) {
            wanted.filter { key -> memberOf(key.first, key.second) == null && askedAt[key].let { it == null || now - it > REFETCH_NS } }
                .onEach {
                    askedAt[it] = now
                    lastAsk = now
                }
                .also { wanted.clear() }
        }
        asked.groupBy({ it.first }, { it.second }).forEach { (server, users) ->
            users.chunked(MAX_REQUESTED).forEach { ids ->
                val request = JSONObject().put("op", 8).put(
                    "d",
                    JSONObject().put("guild_id", JSONArray().put(server)).put("user_ids", JSONArray(ids)).put("presences", false)
                )
                Host.call(WebSocket.SendText, WebSocket.SendText(socketId, request.toString().toByteArray()))
            }
        }
    }

    // A message in a server carries its author's membership and that of each user it mentions, without their users.
    // An edit may carry only what changed, so a message without its author changes nothing.
    private fun read(message: JSONObject) {
        val id = message.opt("id") as? String ?: return
        val channel = message.opt("channel_id") as? String ?: return
        val user = message.optJSONObject("author") ?: return
        val author = user.opt("id") as? String ?: return
        val person = user.opt("bot") != true && message.opt("webhook_id") !is String
        val mentions = message.optJSONArray("mentions").objects()
        val users = MessageUsers(
            channel,
            author.takeIf { person },
            mentions.mapNotNull { user ->
                (user.opt("id") as? String)?.let { Mention(it, user.opt("global_name") as? String, user.opt("username") as? String) }
            }
        )
        var awaited = messages.update(id) { users }
        // Discord names the server in gateway events, but not in the history it answers with.
        val server = message.opt("guild_id")
        if (server is String && session.servers.values.putIfAbsent(channel, Optional.of(server)) == null) awaited = true
        if (person) awaited = store(server, message.optJSONObject("member"), author) || awaited
        mentions.forEach { user -> awaited = store(server, user.optJSONObject("member"), user.opt("id")) || awaited }
        refreshIf(awaited)
    }

    // Ready and its supplement list the servers' members in the order of their servers.
    private fun mergedMembers(ready: JSONObject) {
        val guilds = ready.optJSONArray("guilds") ?: return
        val merged = ready.optJSONArray("merged_members") ?: return
        var awaited = false
        for (index in 0 until minOf(guilds.length(), merged.length())) {
            val server = guilds.optJSONObject(index)?.opt("id")
            merged.optJSONArray(index).objects().forEach { awaited = store(server, it) || awaited }
        }
        refreshIf(awaited)
    }

    private fun stored(server: Any?, list: List<JSONObject>) {
        var awaited = false
        list.forEach { awaited = store(server, it) || awaited }
        refreshIf(awaited)
    }

    /**
     * Keeps [member] of [server], whose user is [user] or the one it names, and tells whether a view waits for it. A
     * member names its user in `user`, or in `user_id` in Ready's merged members. A field the member leaves out keeps
     * its known value.
     */
    private fun store(server: Any?, member: JSONObject?, user: Any? = null): Boolean {
        if (server !is String || member == null) return false
        val id = user as? String ?: member.optJSONObject("user")?.opt("id") as? String ?: member.opt("user_id") as? String ?: return false
        val roles = member.optJSONArray("roles")?.let { array -> (0 until array.length()).mapNotNull { array.opt(it) as? String } }
        return members.update(server to id) { known ->
            Member(roles ?: known?.roles ?: return@update null, if (member.has("nick")) member.opt("nick") as? String else known?.nick)
        }
    }

    private fun refreshIf(awaited: Boolean) {
        if (awaited) Redraws.request(drawn)
    }
}

/**
 * A server's owner and roles, read from its guild object and changed by role and owner updates, each field optional. A
 * change that alters nothing these roles hold returns them, the same object.
 */
internal class ServerRoles private constructor(val owner: String?, private val everyone: String?, private val roles: Map<String, Role>) {
    private data class Role(val color: Int, val position: Int, val permissions: Long)

    constructor(guild: JSONObject) : this(
        guild.opt("owner_id") as? String,
        guild.opt("id") as? String,
        guild.optJSONArray("roles").objects().mapNotNull(::role).toMap()
    )

    /** These roles with [role], a role object, added or replaced. */
    fun withRole(role: JSONObject): ServerRoles {
        val (id, parsed) = role(role) ?: return this
        return if (roles[id] == parsed) this else ServerRoles(owner, everyone, roles + (id to parsed))
    }

    fun withoutRole(id: String) = if (id in roles) ServerRoles(owner, everyone, roles - id) else this

    fun withOwner(owner: String) = if (owner == this.owner) this else ServerRoles(owner, everyone, roles)

    /** The color of the highest of [member]'s roles that has one, as Discord colors names, or null. */
    fun color(member: List<String>): Int? = member.mapNotNull(roles::get).filter { it.color != 0 }.maxByOrNull { it.position }?.color

    /** What [member]'s roles and the server's @everyone role allow. */
    fun permissions(member: List<String>) =
        BitwisePermissionFlags((member + listOfNotNull(everyone)).mapNotNull(roles::get).fold(0L) { bits, role -> bits or role.permissions })

    private companion object {
        fun role(role: JSONObject): Pair<String, Role>? {
            val id = role.opt("id") as? String ?: return null
            // Discord sends permissions as a decimal string, since they outgrow a JSON number.
            val permissions = (role.opt("permissions") as? String)?.toULongOrNull()?.toLong() ?: 0L
            return id to Role(role.optInt("color"), role.optInt("position"), permissions)
        }
    }
}
