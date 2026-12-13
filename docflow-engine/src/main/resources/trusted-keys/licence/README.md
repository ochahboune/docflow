# trusted-keys/licence/

Rotated-out Ed25519 **licence** public keys. Any `*.pub` here is tried in
turn against a signed `licence.json` envelope, in addition to the current
production key at `/docflow.pub`.

**Rotation flow:**
1. Keep the current key at `/docflow.pub`.
2. When rotating, generate the new keypair with `docflow-licence rotate-key`
   and move the previous `docflow.pub` into this folder under a dated name
   (`op-2026-12.pub`). The new pub becomes `/docflow.pub` and ships.
3. Licences issued against the old key keep working until operators have
   renewed under the new key.

**Only files that end in `.pub` are loaded.** Other files (including this
README) are ignored.

**Security note:** in release builds (`BuildInfo.RELEASE_BUILD == true`)
these are the *only* alternative licence keys the engine trusts. The
runtime properties `docflow.licence.public-key-file` and
`docflow.licence.public-keys-dir` are ignored — a client cannot graft a
foreign trust anchor via a CLI flag.
