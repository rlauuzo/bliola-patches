# Bliola Patches

## Adding patches

- Group switchable features by domain into a shared `phoenixFeaturePatch` (e.g., `Hide promotions`, `Hide chat components`), with `default = true` on the patch and per-switch defaults on each `SwitchedFeature`.
- Create a standalone patch only when a feature needs a patch-time choice: distinct privacy or ABI tradeoffs (e.g., `Fix sharing with Phoenix`), no runtime switch, or an opt-in experimental feature (`default = false` on the patch, `default = true` on its switch).
- Keep existing `SharedPreferences` switch keys (the extension method name after `->`) stable so users keep their saved settings across updates.

## Releases and PRs

- Target `dev` for feature and fix PRs; `main` is updated via the automated `dev` → `main` PR.
- Use `feat(Discord):` or `fix(Discord):` commits for user-visible changes so semantic-release publishes a release and regenerates `patches-list.json`, `PATCHES.md`, and `README.md` (leave those generated files untouched in PRs).
