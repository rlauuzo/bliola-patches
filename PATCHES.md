# Patches

> Generated from `patches-list.json` — **v1.0.0-dev.6** (`dev`) · **13 patches** across **1 app** · back to [README](README.md)

---

## Discord (com.discord)

**Supported versions:** `357.17 - Stable`

| Patch | Details |
|---|---|
| **Always use Phoenix** | Always starts Phoenix, Discord's new native client, including on accounts without access to it. This patch requires an arm64-v8a device. |
| **Fix sharing with Phoenix** | Loads your channels when you share to Discord, and opens the one you shared to. Discord's share page does not use Phoenix, so this keeps a second copy of your login in the app's private storage until you log out. |
| **Hide Nitro buttons** | Hides the Nitro buttons in settings and on your profile. |
| **Hide Phoenix switches** | Hides the settings that switch back to the old app, as they do nothing with Always use Phoenix. |
| **Hide Shop buttons** | Hides the Shop buttons in settings and on your profile. |
| **Hide activity invites** | Hides invites to activities and games on messages. |
| **Hide gift button** | Hides the gift button next to the message box. |
| **Hide gift cards** | Hides the cards of gift links in chat. |
| **Hide link cards** | Hides the previews of links in chat. Emoji and sticker links keep theirs. |
| **Hide quests** | Hides quests and their buttons in settings and on your profile. |
| **Hide reactions** | Hides the reactions on messages. |
| **Hide reply previews** | Shows replies as plain messages, without the message they reply to. |
| **Share media as file** | Sends the picture or video itself, not its link, when you share from the full-screen viewer. Discord is still testing this feature. |

---
