# Patches

> Generated from `patches-list.json` — **v1.0.0-dev.36** (`dev`) · **23 patches** across **1 app** · back to [README](README.md)

---

## Discord (com.discord)

**Supported versions:** `358.15 - Stable`

| Patch | Details |
|---|---|
| **Always use Phoenix** | Always starts Phoenix, Discord's new native client, including on accounts without access to it. This patch requires an arm64-v8a device. |
| **Appearance** | Adds switches in the Bliola menu to show your phone's own emoji and to put the Bliola dog on seven of Discord's app icons. Before you patch again without this patch, turn the dog icons off, or Discord loses its launcher icon. |
| **Calls** | Adds switches in the Bliola menu to stay in DM calls nobody joins and to talk through your phone's microphone while Bluetooth headphones play in media quality. |
| **Clone** | Changes the package name and the app name, so the patched app installs alongside Discord. Purchases and linking a Samsung account may not work in the clone.<br><sub>Options: Package name, App name</sub> |
| **Disable Play Store updates** | Keeps the Play Store from offering updates, and lets you install an older version of Discord over a newer one. To go back to an app without this patch, uninstall this one first. |
| **Favorite any image** | Shows Discord's GIF favorites star for every uploaded image in the media viewer. Discord then treats these images as animated, and this is experimental. |
| **Fix sharing with Phoenix** | Loads your channels when you share to Discord, and opens the one you shared to. Discord's share page does not use Phoenix, so this keeps a second copy of your login in the app's private storage until you log out. |
| **Hide Phoenix switches** | Hides the settings that switch back to the old app, as they do nothing with Always use Phoenix. |
| **Hide chat components** | Adds switches in the Bliola menu to hide activity invites, gift cards, link cards, reactions and reply previews in chat, and a server's top emoji in the emoji picker. |
| **Hide message menu items** | Adds switches in the Bliola menu to hide actions in the menu of a message. |
| **Hide promotions** | Hides Nitro, Shop and gift buttons, quests, the contact sync prompt, and Nitro promotions in group chats and emoji and sticker search. Each has a switch in the Bliola menu. |
| **Hide settings items** | Adds switches in the Bliola menu to hide rows of Discord's settings and the activity cards of the theme preview. |
| **Hide upload menu items** | Adds switches in the Bliola menu to hide items in the upload menus of the message box. |
| **Keep message history** | Adds switches in the Bliola menu to keep messages that others delete and to show earlier versions of edited messages. This saves both in the app's private storage until you log out. |
| **Log Phoenix bridge** | Logs Phoenix's requests, gateway events and views to logcat, for finding what a patch can match after a Discord update. The log holds links, messages and other account data. |
| **Media** | Adds switches in the Bliola menu to upload images and videos as they are or in higher quality, to add files attached while editing a message to that message, and to replace a photo or video you sent. Upload limits stay the same. |
| **Privacy** | Blocks analytics, crash reports and tracking in links you send, and adds switches in the Bliola menu to lock the app, keep your status from going idle, hide your typing indicator and keep read state local. |
| **Servers** | Adds switches in the Bliola menu to mark every server as read from a server's menu and to show a server's creation date, members, roles and boosts in its options. |
| **Share media as file** | Sends the picture or video itself, not its link, when you share from the full-screen viewer. Discord is still testing this feature. |
| **Translate messages** | Adds a switch in the Bliola menu for rows in the message menu that translate a message or a whole chat. This sends the text of messages you translate, and of every message in a chat you turn it on for, to Google. |
| **Tweak chat** | Adds switches in the Bliola menu to copy profile text, delete messages and open masked links without asking, hide or show blocked messages, show seconds and full search dates, reveal spoilers, jump without scrolling or to the first message, preview drafts, color mentions by role, mark server staff, turn off message swipes and reply to or delete your messages with taps. |
| **Unlock Nitro perks** | Unlocks Nitro themes, app icons, stream quality, Freemoji, and sticker links locally, with switches in the Bliola menu. |
| **Use Bliola icons** | Replaces Discord's default app icon, splash screen, and notification icons with the Bliola dog. |

---
