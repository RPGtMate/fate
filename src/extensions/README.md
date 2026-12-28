# Extensions

A mod changes a character sheet. An extension is a mod that adds to the app itself. Everything the app needs for them is in this folder;
the author's side is in `docs/MOD_API.md` §2c.

| File | What it does |
| --- | --- |
| `index.ts` | which extensions there are, their pages, `setup` in the order of their dependencies, the `host` they get |
| `characters.ts` | `host.characters`; listens to the database table, so the services and stores of the app do not know about it |
| `store.ts` | `host.store`, entries `mod:<id>:<key>` in the existing `kv` table (no database upgrade) |
| `requirements.ts` | no installation without what the mod needs |
| `withRequirements.ts` | the Mod Store offers to install that too |
| `routes.ts`, `ExtensionPage.vue` | the address and frame of a page |
| `ExtensionSections.vue`, `ExtensionSection.vue` | sections at the end of a sheet |
| `CharacterView.vue` | the sheet of any character, with a context of its own |

## Where the app knows about them

Small changes only. Without an installed extension the app looks and works as before.

| Place | Change |
| --- | --- |
| `src/main.ts` | `registerExtensions()` before the app is mounted, `startExtensions()` after |
| `src/router/index.ts` | `...extensionRoutes` |
| `src/views/AppTabs.vue` | the buttons are a list, with the extensions' tabs before Settings |
| `src/views/SettingsPage.vue` | their pages before "About" |
| `src/components/CharacterSheet/CharacterSheet.vue` | `<ExtensionSections>` after the last section |
| `src/mods/assembleMod.ts`, `src/mods/loader.ts` | the new capability |
| `src/mods/installService.ts` | the check for missing mods in `fetchManifest`, the store is deleted in `remove` |
| `src/views/mods/parts/ModStoreDetailModal.vue` | the installation runs inside `withRequirements` |
| `src/mods/sdk.ts` | SDK 3.1.0 (an addition: existing mods go on as they are) |
| `packages/mod-types` | the types in `extension.ts`, named in `bundle.ts`, `manifest.ts`, `validateBundleShape.ts` |

## Native code

An extension is JavaScript and cannot bring native code. If one needs it, the app gets an ordinary Capacitor plugin, and the extension asks
for it by name: `host.native('Name')` is undefined in a build without it, so the extension can say so or do without.
