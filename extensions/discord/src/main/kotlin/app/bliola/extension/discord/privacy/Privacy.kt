// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Privacy")

package app.bliola.extension.discord.privacy

import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.enabledAtLaunch
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.respond
import app.reseam.discord.phoenix.rest.AcknowledgeGuild
import app.reseam.discord.phoenix.rest.AcknowledgeGuildFeature
import app.reseam.discord.phoenix.rest.AcknowledgeMessage
import app.reseam.discord.phoenix.rest.AcknowledgePinnedMessages
import app.reseam.discord.phoenix.rest.AcknowledgeUserFeature
import app.reseam.discord.phoenix.rest.BulkUpdateReadStates
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.rest.TriggerTypingIndicator
import java.net.URI

// Must stay in sync with the `blockCrashReports` SwitchedFeature key and default in PrivacyPatch.kt.
private const val BLOCK_CRASH_REPORTS_KEY = "blockCrashReports"
private const val BLOCK_CRASH_REPORTS_DEFAULT = true

fun blockAnalytics(switch: Switch) = switch.gated {
    // Discord's docs leave the analytics and client metrics routes out.
    Host.on(Networking.Request) { request ->
        val analytics = request.method == "POST" && isAnalyticsUrl(request.url)
        if (analytics) request.respond(204)
        !analytics
    }
}

// Crash reporting initializes on Application startup before Phoenix runs, so the patch hooks Sentry and
// Phoenix's DSN lookup via [filterCrashDsn] using this switch's launch-time value.
fun blockCrashReports(@Suppress("UNUSED_PARAMETER") switch: Switch) {}

/** Returns an empty DSN when crash reporting is blocked at launch; Sentry treats an empty DSN as disabled. */
fun filterCrashDsn(dsn: String?): String? =
    filterCrashDsn(dsn, enabledAtLaunch(BLOCK_CRASH_REPORTS_KEY, default = BLOCK_CRASH_REPORTS_DEFAULT))

internal fun filterCrashDsn(dsn: String?, blocked: Boolean): String? = if (blocked) "" else dsn

fun hideTypingIndicator(switch: Switch) = switch.gated {
    Rest.answer(TriggerTypingIndicator) { it.request.respond(204) }
}

fun localReadState(switch: Switch) = switch.gated {
    Rest.answer(AcknowledgeMessage) { it.respond { token = null } }
    Rest.answer(AcknowledgeGuildFeature) { it.respond { token = null } }
    Rest.answer(AcknowledgeUserFeature) { it.respond { token = null } }
    Rest.answer(BulkUpdateReadStates) { it.request.respond(204) }
    Rest.answer(AcknowledgeGuild) { it.request.respond(204) }
    Rest.answer(AcknowledgePinnedMessages) { it.request.respond(204) }
}

internal fun isAnalyticsUrl(url: String): Boolean =
    runCatching {
        val path = URI(url).path?.trimEnd('/') ?: return@runCatching false
        path.endsWith("/science") || path.endsWith("/metrics/v2")
    }.getOrDefault(false)
