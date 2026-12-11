# trusted-keys/

Rotated-out Ed25519 public keys that must still verify licences signed by
them in the past. Drop additional `*.pub` files here when rotating; they
are baked into the release jar and loaded automatically alongside
`docflow.pub`. Empty on day one — the current key already lives at the
engine root as `/docflow.pub`.

**Only files that end in `.pub` are loaded.** This README is ignored.
