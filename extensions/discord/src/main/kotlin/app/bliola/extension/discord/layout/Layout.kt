// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Layout")

package app.bliola.extension.discord.layout

import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.discord.MessageType
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.MessageReactionAdd
import app.reseam.discord.phoenix.gateway.MessageReactionAddMany
import app.reseam.discord.phoenix.rest.GetQuestPlacement
import app.reseam.discord.phoenix.rest.ListCurrentUserQuests
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.ViewMatch
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.backgroundGradientAxis
import app.reseam.discord.phoenix.ui.view

private val SETTINGS = view { accessibilityId("settings-phone") }
private val NITRO_ICON = icon("ic_mana_nitro_wheel")
private val SHOP_ICON = icon("ic_mana_shop")
private val QUESTS_ICON = icon("ic_mana_quests")
private val GIFT_ART = listOf("rn_gift_embed_bg_light", "rn_gift_embed_bg_dark", "rn_media_poop_light", "rn_media_poop_dark").map(::icon)
private val EMOJI_OR_STICKER = Regex("^https://(cdn|media)\\.discordapp\\.(com|net)/(emojis|stickers)/")

fun hideReactions() {
    Messages.edit { it.reactions = null }
    Gateway.drop(MessageReactionAdd)
    Gateway.drop(MessageReactionAddMany)
}

fun hideLinkCards() = Messages.edit { message ->
    message.embeds.removeAll { !EMOJI_OR_STICKER.containsMatchIn(it.url.orEmpty()) }
}

// Phoenix rebuilds a reply's preview from its reference, so replies become plain messages.
fun hideReplyPreviews() = Messages.edit { message ->
    if (message.type != MessageType.REPLY) return@edit
    message.referencedMessage = null
    message.messageReference = null
    message.type = MessageType.DEFAULT
}

fun hideActivityInvites() = Messages.edit { message ->
    message.activity = null
    message.application = null
}

// A gift card holds Discord's gift ids or gift art, whatever state its code is in.
fun hideGiftCards() = (GIFT_ART + view { accessibilityIdStartingWith("gift-embed") }).forEach { part ->
    Views.hide(view { kind("stack"); within(view { accessibilityId("message-row") }); contains(part) })
}

fun hideGiftButton() = Views.hide(view { accessibilityId("composer.gift") })

fun hideQuests() {
    Rest.onResponse(ListCurrentUserQuests) { it.body.quests.clear() }
    Rest.onResponse(GetQuestPlacement) { it.body.quest = null }
    hideEntry(QUESTS_ICON)
}

fun hideNitroButtons() {
    hideEntry(NITRO_ICON)
    ProfileUpsell.hide("profile-upsell-premium")
}

fun hideShopButtons() {
    hideEntry(SHOP_ICON)
    ProfileUpsell.hide("profile-upsell-shop")
}

/** Hides the settings that choose between Phoenix and React Native. */
fun hidePhoenixSwitches() {
    hideRow(view { matching(ROW); accessibilityId("Phoenix"); within(SETTINGS) })
    hideRow(view { accessibilityId("build-status-launch-client") })
}

/** Hides the row in settings and the tab on your profile that show [icon]. */
private fun hideEntry(icon: ViewMatch) {
    hideRow(view { matching(ROW); within(SETTINGS); contains(icon) })
    Views.hide(view { on("press"); within(view { accessibilityId("you-nav") }); contains(icon) })
}

/** The card on your profile that offers Nitro and the Shop. It goes once neither button is left. */
private object ProfileUpsell {
    private val hidden = mutableListOf<ViewMatch>()

    fun hide(id: String) {
        val button = view { accessibilityId(id) }
        Views.hide(view { child(button) })
        hidden += button
        if (hidden.size == 2) {
            Views.hide(view { has(View::backgroundGradientAxis, "vertical"); hidden.forEach { contains(it) } })
        }
    }
}
