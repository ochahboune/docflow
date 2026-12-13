# trusted-keys/module/

Rotated-out Ed25519 **module** public keys. Any `*.pub` here is tried in
turn against a `.dfmod` signature, in addition to the current production
module key at `/docflow-module.pub`.

**Rotation flow:**
1. Keep the current key at `/docflow-module.pub`.
2. When rotating, generate the new keypair with `docflow-module init
   --name prod-module-2` on an offline machine, move the previous
   `docflow-module.pub` into this folder under a dated name
   (`prod-module-2026-12.pub`). The new pub becomes
   `/docflow-module.pub` and ships.
3. Modules signed under the old key keep installing until the operator
   has repackaged + redelivered them under the new key.

**Only files that end in `.pub` are loaded.** Other files (including this
README) are ignored.

**Security note:** in release builds (`BuildInfo.RELEASE_BUILD == true`)
these are the *only* alternative module keys the engine trusts. The
runtime property `docflow.modules.public-key-file` is ignored.
