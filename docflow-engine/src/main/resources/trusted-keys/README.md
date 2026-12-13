# trusted-keys/

Rotated-out Ed25519 public keys baked into the release jar. Two subjects:

- `licence/` — rotated-out licence keys, tried after `/docflow.pub`.
- `module/`  — rotated-out module keys, tried after `/docflow-module.pub`.

Each subfolder has its own README with the rotation procedure.

**Only files under those two subfolders are loaded.** Stray `*.pub` files
sitting at the root of `trusted-keys/` are ignored so an accident doesn't
silently add a new trust anchor to the wrong subject.
