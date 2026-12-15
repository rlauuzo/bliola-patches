// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.premium

import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.readString
import app.bliola.extension.discord.settings.writeString
import app.bliola.extension.discord.settings.writeStringAsync
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GatewayEvent
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.json.DiscordObject
import app.reseam.discord.phoenix.rest.GetUserSettingsProto
import app.reseam.discord.phoenix.rest.ModifyUserSettingsProto
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityChecked
import app.reseam.discord.phoenix.ui.accessibilityDisabled
import app.reseam.discord.phoenix.ui.accessibilitySelected
import app.reseam.discord.phoenix.ui.enabled
import app.reseam.discord.phoenix.ui.opacity
import app.reseam.discord.phoenix.ui.pointerEvents
import app.reseam.discord.phoenix.ui.role
import app.reseam.discord.phoenix.ui.view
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
private const val NITRO_SELECTED_KEY_PREFIX = "local_theme_nitro_"
private const val MAX_BASE_SWATCH_CODE = 4
private const val FIRST_NITRO_SWATCH_CODE = 99

private val TEXT = view { kind("text") }
private val SWITCH_ROW = view { has(View::role, "switch") }
private val ROW_SUBTITLE = view { matching(TEXT); follows(TEXT) }
// The Appearance -> Theme card holds the theme picker row(s) and the "Sync across clients" switch row (with subtitle).
private val THEME_SYNC_SWITCHES = listOf(
    "settings.appearance.theme",
    "settings.appearance.light_theme",
    "settings.appearance.dark_theme",
).map { themeRowId ->
    view {
        matching(SWITCH_ROW)
        contains(ROW_SUBTITLE)
        within(view { child(SWITCH_ROW); contains(view { accessibilityId(themeRowId); on("press") }) })
    }
}
private val ThemeSwatch = KeyedIds("settings.appearance.theme:")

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
    internal var writePersistedAsync: (String, String?) -> Unit = ::writeStringAsync

    private var currentUserId: String? = null
    private var savedClientTheme: ByteArray? = null
    private var lastServerProto: ByteArray? = null
    private var nitroThemeSelected = false
    private var nitroThemeKnown = false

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
            Views.on(ThemeSwatch, "press") { _, id, _ ->
                if (active(switch)) onThemeSwatchPressed(id)
                true
            }
            Views.edit(ThemeSwatch) { id ->
                if (active(switch) && accessibilitySelected == true) onSelectedThemeSwatch(id)
            }
            for (syncSwitch in THEME_SYNC_SWITCHES) {
                Views.edit(syncSwitch) {
                    if (shouldDisableThemeSync(switch, accessibilityChecked)) {
                        opacity = 0.5f
                        enabled = false
                        accessibilityDisabled = true
                        pointerEvents = "none"
                    }
                }
                Views.on(syncSwitch, "press") { row, _ -> !shouldDisableThemeSync(switch, row.accessibilityChecked) }
            }
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            currentUserId = null
            savedClientTheme = null
            lastServerProto = null
            nitroThemeSelected = false
            nitroThemeKnown = false
        }
    }

    /**
     * Classifies a `settings.appearance.theme:<id>` swatch: `false` for free base themes (0..4),
     * `true` for Nitro custom (99) and gradient presets (100+), or `null` for unrecognized IDs.
     */
    internal fun classifyThemeSwatch(id: String): Boolean? {
        val code = id.toIntOrNull() ?: return null
        return when {
            code in 0..MAX_BASE_SWATCH_CODE -> false
            code >= FIRST_NITRO_SWATCH_CODE -> true
            else -> null
        }
    }

    internal fun shouldDisableThemeSync(switch: Switch, checked: Boolean?): Boolean =
        active(switch) && checked != true && synchronized(lock) { nitroThemeSelected }

    internal fun onThemeSwatchPressed(id: String) {
        // Only clear saved local theme on an explicit free base theme tap; custom theme (99) opens
        // an editor that the user may cancel, so Nitro selection is confirmed by accessibilitySelected.
        if (classifyThemeSwatch(id) != false) return
        synchronized(lock) {
            saveLocked(null)
            setNitroSelectedLocked(false)
        }
    }

    internal fun onSelectedThemeSwatch(id: String) {
        val nitro = classifyThemeSwatch(id) ?: return
        synchronized(lock) {
            if (!nitro) saveLocked(null)
            setNitroSelectedLocked(nitro)
        }
    }

    private fun onReady(switch: Switch, ready: Ready) {
        val userId = ready.json.optJSONObject("user")?.optString("id")?.ifEmpty { null }
        val isActive = active(switch)
        val raw = ready.json.optString("user_settings_proto")
        val decoded = if (isActive && raw.isNotEmpty()) decodeProto(raw) else null
        var syncUiChanged = false
        val rewritten = synchronized(lock) {
            if (userId != currentUserId) {
                currentUserId = userId
                savedClientTheme = loadSavedLocked(userId)
                lastServerProto = null
                val previous = nitroThemeSelected
                loadNitroSelectedLocked(userId)
                syncUiChanged = nitroThemeSelected != previous
            }
            if (decoded != null) {
                lastServerProto = stripClientTheme(decoded)
                savedClientTheme?.let { encodeBase64(injectClientTheme(decoded, it)) }
            } else {
                null
            }
        }
        if (rewritten != null) ready.userSettingsProto = rewritten
        if (syncUiChanged) Views.refresh()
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
                val changed = synchronized(lock) {
                    saveLocked(null)
                    setNitroSelectedLocked(false)
                }
                if (changed) Views.refresh()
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

        var syncUiChanged = false
        val synthetic = synchronized(lock) {
            saveLocked(nextTheme)
            syncUiChanged = setNitroSelectedLocked(nextTheme != null)
            if (remainingTop.none { it.number != VERSIONS }) {
                lastServerProto?.let { base ->
                    val responseBytes = if (nextTheme != null) injectClientTheme(base, nextTheme) else stripClientTheme(base)
                    encodeBase64(responseBytes)
                }
            } else {
                null
            }
        }
        if (syncUiChanged) Views.refresh()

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
        switch.enabled && LocalNitro.hasKnownPerks() && !LocalNitro.hasRealClientThemes()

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

    private fun loadNitroSelectedLocked(userId: String?) {
        if (savedClientTheme != null) {
            nitroThemeSelected = true
            nitroThemeKnown = true
            return
        }
        val persisted = nitroSelectedKey(userId)?.let(readPersisted)
        when (persisted) {
            "1" -> {
                nitroThemeSelected = true
                nitroThemeKnown = true
            }
            "0" -> {
                nitroThemeSelected = false
                nitroThemeKnown = true
            }
            else -> {
                nitroThemeSelected = false
                nitroThemeKnown = false
            }
        }
    }

    private fun setNitroSelectedLocked(selected: Boolean): Boolean {
        val visualChanged = nitroThemeSelected != selected
        val persistChanged = !nitroThemeKnown || visualChanged
        nitroThemeKnown = true
        nitroThemeSelected = selected
        if (persistChanged) {
            nitroSelectedKey(currentUserId)?.let { writePersistedAsync(it, if (selected) "1" else "0") }
        }
        return visualChanged
    }

    private fun storageKey(userId: String?): String? = userId?.let { "$STORAGE_KEY_PREFIX$it" }

    private fun nitroSelectedKey(userId: String?): String? = userId?.let { "$NITRO_SELECTED_KEY_PREFIX$it" }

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
