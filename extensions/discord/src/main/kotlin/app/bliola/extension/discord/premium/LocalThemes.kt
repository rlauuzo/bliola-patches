// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.premium

import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.readString
import app.bliola.extension.discord.settings.writeString
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GatewayEvent
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.json.DiscordObject
import app.reseam.discord.phoenix.rest.GetUserSettingsProto
import app.reseam.discord.phoenix.rest.ModifyUserSettingsProto
import app.reseam.discord.phoenix.rest.Rest
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

// Discord's PreloadedUserSettings (type 1): AppearanceSettings (field 13) holds theme (1) and
// ClientThemeSettings (3), whose Nitro options are background_gradient_preset_id (2) and
// custom_user_theme_settings (4).
private const val PRELOADED_SETTINGS = "1"
private const val PRELOADED_SETTINGS_TYPE = 1
private const val VERSIONS = 1
private const val APPEARANCE = 13
private const val THEME = 1
private const val CLIENT_THEME_SETTINGS = 3
private const val BACKGROUND_GRADIENT_PRESET_ID = 2
private const val CUSTOM_USER_THEME_SETTINGS = 4
private const val STORAGE_KEY_PREFIX = "local_theme_"

private class UserSettingsProto(override val json: JSONObject) : DiscordObject {
    private val settings get() = json.optJSONObject("settings")
    val type: Int get() = settings?.optInt("type", -1) ?: -1
    var proto: String
        get() = settings?.optString("proto").orEmpty()
        set(value) {
            settings?.put("proto", value)
        }
    val partial: Boolean get() = json.optBoolean("partial")
}

private object UserSettingsProtoUpdate :
    GatewayEvent<UserSettingsProto>("USER_SETTINGS_PROTO_UPDATE", ::UserSettingsProto)

// When "Sync across clients" is on, Phoenix saves theme choices through ModifyUserSettingsProto,
// which Discord rejects or strips for non-Nitro accounts and overwrites on READY/updates. This
// keeps client_theme_settings locally while letting all other synced settings pass through.
internal object LocalThemes {
    private val installed = AtomicBoolean()
    private val lock = Any()

    // Tests can swap persistence so unit tests do not depend on Android SharedPreferences.
    internal var readPersisted: (String) -> String? = ::readString
    internal var writePersisted: (String, String?) -> Unit = ::writeString

    private var currentUserId: String? = null
    private var savedClientTheme: ByteArray? = null
    private var lastServerProto: ByteArray? = null

    fun install(switch: Switch) {
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            Gateway.edit(Ready) { ready -> onReady(switch, ready) }
            Gateway.edit(UserSettingsProtoUpdate) { update -> onProtoUpdate(switch, update) }
            Rest.on(ModifyUserSettingsProto) { request -> onModifyProto(switch, request) }
            Rest.onResponse(ModifyUserSettingsProto) { request, response ->
                if (request.userSettingsProtoType != PRELOADED_SETTINGS || response.status !in 200..299) return@onResponse
                val raw = response.body.settings
                if (raw.isEmpty()) return@onResponse
                onFullServerProto(switch, raw)?.let { response.body.settings = it }
            }
            Rest.onResponse(GetUserSettingsProto) { request, response ->
                if (request.userSettingsProtoType != PRELOADED_SETTINGS || response.status !in 200..299) return@onResponse
                val raw = response.body.settings
                if (raw.isEmpty()) return@onResponse
                onFullServerProto(switch, raw)?.let { response.body.settings = it }
            }
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            currentUserId = null
            savedClientTheme = null
            lastServerProto = null
        }
    }

    private fun onReady(switch: Switch, ready: Ready) {
        val userId = ready.json.optJSONObject("user")?.optString("id")?.ifEmpty { null }
        val isActive = active(switch)
        val raw = ready.json.optString("user_settings_proto")
        val decoded = if (isActive && raw.isNotEmpty()) decodeProto(raw) else null
        val rewritten = synchronized(lock) {
            if (userId != currentUserId) {
                currentUserId = userId
                savedClientTheme = loadSavedLocked(userId)
                lastServerProto = null
            }
            if (decoded != null) {
                lastServerProto = stripClientTheme(decoded)
                savedClientTheme?.let { encodeBase64(injectClientTheme(decoded, it)) }
            } else {
                null
            }
        }
        if (rewritten != null) ready.userSettingsProto = rewritten
    }

    private fun onProtoUpdate(switch: Switch, update: UserSettingsProto) {
        if (!active(switch) || update.type != PRELOADED_SETTINGS_TYPE) return
        val raw = update.proto
        if (raw.isEmpty()) return
        val decoded = decodeProto(raw) ?: return
        val rewritten = synchronized(lock) {
            val clean = stripClientTheme(decoded)
            lastServerProto = if (update.partial) {
                lastServerProto?.let { mergePartial(it, clean) }
            } else {
                clean
            }
            val saved = savedClientTheme ?: return@synchronized null
            if (!update.partial || hasAppearance(decoded)) {
                encodeBase64(injectClientTheme(decoded, saved))
            } else {
                null
            }
        }
        if (rewritten != null) update.proto = rewritten
    }

    private fun onFullServerProto(switch: Switch, raw: String): String? {
        if (!active(switch)) return null
        val decoded = decodeProto(raw) ?: return null
        return synchronized(lock) {
            lastServerProto = stripClientTheme(decoded)
            val saved = savedClientTheme ?: return@synchronized null
            encodeBase64(injectClientTheme(decoded, saved))
        }
    }

    private fun onModifyProto(switch: Switch, request: ModifyUserSettingsProto): Boolean {
        if (!active(switch) || request.userSettingsProtoType != PRELOADED_SETTINGS) return true
        val raw = request.body.settings
        if (raw.isEmpty()) return true
        val fields = decodeProto(raw)?.let { runCatching { protoFields(it) }.getOrNull() } ?: return true
        val appearanceEntries = fields.filter { it.number == APPEARANCE && it.type == WIRE_LENGTH_DELIMITED }
        if (appearanceEntries.isEmpty()) return true
        val appearanceFields = appearanceEntries.flatMap { entry ->
            runCatching { protoFields(entry.value) }.getOrNull() ?: return true
        }
        val clientThemeEntries = appearanceFields.filter {
            it.number == CLIENT_THEME_SETTINGS && it.type == WIRE_LENGTH_DELIMITED
        }
        val hasTheme = appearanceFields.any { it.number == THEME }

        if (clientThemeEntries.isEmpty()) {
            if (hasTheme) {
                synchronized(lock) { saveLocked(null) }
            }
            return true
        }

        val mergedClientTheme = concat(clientThemeEntries)
        val nextTheme = mergedClientTheme.takeIf(::hasClientTheme)

        val strippedAppearance = appearanceFields.filterNot { it.number == CLIENT_THEME_SETTINGS }
        val remainingTop = buildList {
            for (field in fields) {
                if (field.number != APPEARANCE) add(field)
            }
            if (strippedAppearance.isNotEmpty()) {
                add(messageField(APPEARANCE, strippedAppearance))
            }
        }

        val synthetic = synchronized(lock) {
            saveLocked(nextTheme)
            if (remainingTop.none { it.number != VERSIONS }) {
                lastServerProto?.let { base ->
                    val responseBytes = if (nextTheme != null) injectClientTheme(base, nextTheme) else stripClientTheme(base)
                    encodeBase64(responseBytes)
                }
            } else {
                null
            }
        }

        if (remainingTop.none { it.number != VERSIONS }) {
            if (synthetic != null) {
                request.respond(200) {
                    settings = synthetic
                    outOfDate = false
                }
                return false
            }
            // No cached server proto yet: send an empty diff so Discord never sees client_theme_settings
            // and answers with the full server proto for onResponse to cache and inject.
            request.body.settings = ""
            return true
        }

        request.body.settings = encodeBase64(protoMessage(remainingTop))
        return true
    }

    private fun active(switch: Switch): Boolean =
        switch.enabled && LocalNitro.isLocallyGranted(LocalNitro.CLIENT_THEMES)

    private fun loadSavedLocked(userId: String?): ByteArray? {
        val key = storageKey(userId) ?: return null
        val encoded = readPersisted(key) ?: return null
        return decodeProto(encoded)?.takeIf(::hasClientTheme)
    }

    private fun saveLocked(clientTheme: ByteArray?) {
        if (clientTheme.contentEquals(savedClientTheme)) return
        savedClientTheme = clientTheme
        val key = storageKey(currentUserId) ?: return
        writePersisted(key, clientTheme?.let(::encodeBase64))
    }

    private fun storageKey(userId: String?): String? = userId?.let { "$STORAGE_KEY_PREFIX$it" }

    private fun decodeProto(encoded: String): ByteArray? =
        runCatching {
            val bytes = decodeBase64(encoded)
            protoFields(bytes)
            bytes
        }.getOrNull()

    private fun hasClientTheme(clientTheme: ByteArray): Boolean {
        val fields = runCatching { protoFields(clientTheme) }.getOrNull() ?: return false
        return fields.any {
            (it.number == BACKGROUND_GRADIENT_PRESET_ID || it.number == CUSTOM_USER_THEME_SETTINGS) &&
                    it.type == WIRE_LENGTH_DELIMITED
        }
    }

    private fun hasAppearance(proto: ByteArray): Boolean =
        runCatching { protoFields(proto) }.getOrNull()
            ?.any { it.number == APPEARANCE && it.type == WIRE_LENGTH_DELIMITED } == true

    private fun injectClientTheme(proto: ByteArray, clientTheme: ByteArray): ByteArray = runCatching {
        val fields = protoFields(proto)
        val appearanceEntries = fields.filter { it.number == APPEARANCE && it.type == WIRE_LENGTH_DELIMITED }
        val appearanceFields = appearanceEntries.flatMap { protoFields(it.value) }
            .filterNot { it.number == CLIENT_THEME_SETTINGS } +
                ProtoField(CLIENT_THEME_SETTINGS, WIRE_LENGTH_DELIMITED, clientTheme)
        val updated = fields.filterNot { it.number == APPEARANCE } + messageField(APPEARANCE, appearanceFields)
        protoMessage(updated)
    }.getOrDefault(proto)

    private fun stripClientTheme(proto: ByteArray): ByteArray = runCatching {
        val fields = protoFields(proto)
        val appearanceEntries = fields.filter { it.number == APPEARANCE && it.type == WIRE_LENGTH_DELIMITED }
        if (appearanceEntries.isEmpty()) return proto
        val appearanceFields = appearanceEntries.flatMap { protoFields(it.value) }
        if (appearanceFields.none { it.number == CLIENT_THEME_SETTINGS }) return proto
        val stripped = appearanceFields.filterNot { it.number == CLIENT_THEME_SETTINGS }
        val updated = buildList {
            for (field in fields) {
                if (field.number != APPEARANCE) add(field)
            }
            if (stripped.isNotEmpty()) add(messageField(APPEARANCE, stripped))
        }
        protoMessage(updated)
    }.getOrDefault(proto)

    private fun mergePartial(base: ByteArray, partial: ByteArray): ByteArray = runCatching {
        val baseFields = protoFields(base)
        val partialFields = protoFields(partial)
        val replaced = partialFields.mapTo(HashSet()) { it.number }
        val merged = buildList {
            for (field in baseFields) {
                if (field.number !in replaced) add(field)
            }
            for (field in partialFields) {
                if (field.number != APPEARANCE) add(field)
            }
            val partialAppearance = partialFields.filter { it.number == APPEARANCE && it.type == WIRE_LENGTH_DELIMITED }
            if (partialAppearance.isNotEmpty()) {
                val baseAppearance = baseFields
                    .filter { it.number == APPEARANCE && it.type == WIRE_LENGTH_DELIMITED }
                    .flatMap { protoFields(it.value) }
                val incomingAppearance = partialAppearance.flatMap { protoFields(it.value) }
                val replacedAppearance = incomingAppearance.mapTo(HashSet()) { it.number }
                add(
                    messageField(
                        APPEARANCE,
                        baseAppearance.filterNot { it.number in replacedAppearance } + incomingAppearance
                    )
                )
            }
        }
        protoMessage(merged)
    }.getOrDefault(base)

    private fun concat(fields: List<ProtoField>): ByteArray {
        val total = fields.sumOf { it.value.size }
        val out = ByteArray(total)
        var offset = 0
        for (field in fields) {
            field.value.copyInto(out, offset)
            offset += field.value.size
        }
        return out
    }
}
