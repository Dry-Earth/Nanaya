# Third-party notices

## Termux terminal-emulator and terminal-view

Nanaya bundles the `terminal-emulator` and `terminal-view` libraries from the Termux project:

- Source: https://github.com/termux/termux-app
- Modules: `terminal-emulator`, `terminal-view`
- License: Apache License 2.0 (see `third_party/termux-terminal/LICENSE`)
- Copyright: Termux contributors and Jack Palevich (Android-Terminal-Emulator)

Only these two Apache-2.0 modules are used. The GPLv3 Termux app, termux-shared and the Termux service/bootstrap are not included.

## Linbox / NeXtep workspace engine

Nanaya bundles an adapted workspace engine in the `:workspace` module:

- Linbox fork: https://github.com/Dry-Earth/linbox
- Upstream: https://github.com/lujinxin/NeXtep
- License: Apache License 2.0 (see `workspace/LICENSE`)
- Copyright: NeXtep / Linbox contributors

The engine was repackaged under `io.github.dryearth.Nanaya.workspace`, the standalone
Linbox settings UI was removed, and the hooks were restricted to Android 15+. See
`workspace/README.md` for the full list of modifications.
