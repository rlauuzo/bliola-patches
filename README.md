# Bliola

Patches for Phoenix, Discord's new native Android client, for use with [Morphe](https://morphe.software). They turn on
Phoenix for every account. They can also hide promotions, keep deleted messages, translate chats, upload original images
and videos, and block analytics.

The name joins *blu* and *viola*, Italian for blurple. This project is not affiliated with Discord, Morphe or Reseam.

## Before you start

- You need an arm64-v8a phone for every patch except `Clone`, `Disable Play Store updates` and `Use Bliola icons`.
- You need an APKM file of the Discord version in the table below.
- [Discord's policy](https://discord.com/safety/platform-manipulation-policy-explainer) does not allow modified clients.
  Discord may act against your account if you use Bliola.

## How to use these patches

Click the button below, or add this URL to Morphe Manager: https://github.com/rlauuzo/bliola-patches

<a href="https://morphe.software/add-source?github=rlauuzo/bliola-patches">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

Most features have a switch. To find them, open your profile in Discord and tap the **Bliola** icon next to the settings
button.

## Patches list

<!-- PATCHES_START -->
> **[v1.0.0-dev.36](https://github.com/rlauuzo/bliola-patches/releases/tag/v1.0.0-dev.36)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`dev`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**23 patches** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**Discord**](PATCHES.md#discord-comdiscord) | 23 | `358.15 - Stable` | [`com.discord`](https://play.google.com/store/apps/details?id=com.discord) |
<!-- PATCHES_END -->

## Building locally

Run `./gradlew buildAndroid`. The patches file is `patches/build/libs/patches-*.mpp`, which
[Morphe Desktop](https://github.com/MorpheApp/morphe-desktop) applies like any other.

## License

[AGPL-3.0-or-later](LICENSE). See [NOTICE](NOTICE) for the work this project builds on.
