# Bliola

Patches for Discord's new native Android client, for use with [Morphe](https://morphe.software).

Bliola: *blu* + *viola*, Italian for blurple. This project is not affiliated with Discord, Morphe or Reseam.

### How to use these patches

Click the button below, or manually add this repo url to Morphe Manager: https://github.com/rlauuzo/bliola-patches

<a href="https://morphe.software/add-source?github=rlauuzo/bliola-patches">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

## Patches list

<!-- PATCHES_START -->
> **[v1.0.0-dev.32](https://github.com/rlauuzo/bliola-patches/releases/tag/v1.0.0-dev.32)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`dev`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**21 patches** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**Discord**](PATCHES.md#discord-comdiscord) | 21 | `358.15 - Stable` | [`com.discord`](https://play.google.com/store/apps/details?id=com.discord) |
<!-- PATCHES_END -->

## Building locally

Run `./gradlew buildAndroid`. The patches file is `patches/build/libs/patches-*.mpp`, which
[Morphe Desktop](https://github.com/MorpheApp/morphe-desktop) applies like any other.

## License

[AGPL-3.0-or-later](LICENSE). See [NOTICE](NOTICE) for the work this project builds on.
