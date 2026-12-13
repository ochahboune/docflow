# Docflow — gestion des clés de signature

Document interne Aryamind. **Ne jamais pousser les fichiers de clés
privées dans Git**, ni dans aucun dossier synchronisé (OneDrive,
Dropbox, Google Drive, iCloud, Nextcloud…).

Trois surfaces de signature indépendantes :

| Clé                   | Rôle                                                       | Vit où                                                       |
|-----------------------|------------------------------------------------------------|--------------------------------------------------------------|
| **Licence**           | Signer les `licence.json` clients.                        | Support amovible chiffré **ou** HSM / jeton PKCS#11.         |
| **Module**            | Signer les paquets `.dfmod`.                              | Idem — jamais au même endroit que la clé licence.            |
| **Code signing** Windows | Signer `Docflow.exe` et `Docflow-Setup-*.exe`.         | Jamais un `.pfx` local : HSM cloud (DigiCert KeyLocker, SSL.com eSigner). Voir `docs/code-signing.md`. |

Les clés licence et module sont en **Ed25519**, protégées par passphrase
(PBKDF2 310 000 itérations, AES-GCM), **ou** maintenues sur un jeton
PKCS#11 (mode `--pkcs11`).

Les deux surfaces (licence / module) sont séparées à dessein : si une
clé fuit, l'autre protège toujours son périmètre.

---

## 1. Création sur une machine hors ligne

Faites ceci **sur un ordinateur sans réseau** (ou retirez le câble
Ethernet / WiFi pendant la génération), de préférence un Live USB
Linux (Tails, Debian live) en lecture seule, et stockez le résultat
immédiatement sur une clé USB chiffrée. Ne laissez aucune copie sur
le disque système.

### Clé licence

```bash
# Monter la clé USB sur /media/usb (ou lettre E:\ sur Windows).
docflow-licence init --key /media/usb/docflow-keys --name prod
# → prod.priv.pem (chiffré, 0600) + prod.pub
# → attention : la CLI alertera si le chemin tombe sur le disque système
#   ou dans un dossier synchronisé cloud.

# Copier la clé publique dans le moteur, puis recompiler.
cp /media/usb/docflow-keys/prod.pub \
   docflow-engine/src/main/resources/docflow.pub
mvn -pl docflow-engine clean package -Pobfuscate -DskipTests
```

### Clé module (indépendante)

```bash
docflow-module init --key /media/usb/docflow-keys --name prod-module
cp /media/usb/docflow-keys/prod-module.pub \
   docflow-engine/src/main/resources/docflow-module.pub
mvn -pl docflow-engine clean package -Pobfuscate -DskipTests
```

> **Pourquoi deux clés ?** Si la clé licence fuit, l'attaquant peut
> émettre des licences mais pas de modules ; inversement si la clé
> module fuit. Les surfaces d'attaque restent orthogonales.

---

## 2. Signer depuis un jeton matériel (recommandé)

Un jeton PKCS#11 (YubiKey PIV récente, nShield, Luna, SoftHSM pour
tester) garde la clé privée en matériel : elle **n'existe plus en
RAM** côté ordinateur, donc un infostealer ne peut rien extraire.

```bash
docflow-licence issue \
  --pkcs11   /usr/lib/x86_64-linux-gnu/libykcs11.so \
  --slot     0 \
  --key-label docflow-sign \
  --client   "Atlas Conseil SARL" \
  --until    2027-12-31 \
  --allow    cra-facture \
  --out      licence.json

docflow-module pack \
  --pkcs11   /usr/lib/.../libykcs11.so \
  --slot     0 \
  --key-label docflow-module \
  --jar      target/docflow-mapping-cra-facture-1.0.0.jar \
  --out      dist/cra-facture-1.0.0.dfmod \
  --id       cra-facture --version 1.0.0 \
  --notes-file CHANGELOG-fr.md
```

Le jeton doit supporter **Ed25519** (ou EdDSA). La CLI échoue avec un
message français si l'algorithme n'est pas supporté ; dans ce cas,
revenez au mode `--key` sur support amovible.

---

## 3. Sauvegarde

Tout ce qui est perdu est irrécupérable :

- `prod.priv.pem` et `prod-module.priv.pem` (chiffrés, mais perdre la
  clé = plus d'émission).
- Les passphrases : coffre-fort physique **ET** gestionnaire de mots
  de passe hors ligne (KeePassXC).
- `~/.docflow-licence/registry.sqlite` — sinon on ne sait plus qui a
  quelle licence.
- `docflow-engine/src/main/resources/docflow.pub`
- `docflow-engine/src/main/resources/docflow-module.pub`
- `docflow-engine/src/main/resources/trusted-keys/licence/*.pub`
- `docflow-engine/src/main/resources/trusted-keys/module/*.pub`

**Deux copies, deux lieux :**

```bash
tar czf - /media/usb/docflow-keys/ \
          docflow-engine/src/main/resources/docflow.pub \
          docflow-engine/src/main/resources/docflow-module.pub \
          docflow-engine/src/main/resources/trusted-keys/ \
  | gpg --symmetric --cipher-algo AES256 \
        --output ~/backups/docflow-keys-$(date +%F).tar.gz.gpg
```

1. **Copie A** : clé USB chiffrée gardée dans le coffre.
2. **Copie B** : chez un tiers de confiance (notaire, banque, associé
   habilité), scellée et datée.

Ré-exécuter cette sauvegarde :

- après chaque `init` / `rotate-key`,
- au minimum tous les 6 mois (et vérifier que la copie B est encore
  lisible).

---

## 4. Rotation planifiée

```bash
# Depuis la machine hors ligne, support amovible branché.
docflow-licence rotate-key \
  --db  /media/usb/docflow-keys/registry.sqlite \
  --key /media/usb/docflow-keys \
  --name prod-2

# L'ancienne prod.pub reste dans trusted-keys/licence/ pour que les
# licences déjà émises continuent à vérifier.
cp docflow-engine/src/main/resources/docflow.pub \
   docflow-engine/src/main/resources/trusted-keys/licence/prod-$(date +%Y-%m).pub
cp /media/usb/docflow-keys/prod-2.pub \
   docflow-engine/src/main/resources/docflow.pub

mvn -pl docflow-engine clean package -Pobfuscate -DskipTests
```

Idem pour les modules (`docflow-module init --name prod-module-2` +
copie de l'ancien `.pub` dans `trusted-keys/module/`).

---

## 5. En cas de perte / vol d'une clé

1. **Déclencher immédiatement une rotation** (§4). La nouvelle clé
   devient la clé de référence pour toutes les émissions suivantes.
2. **Rebâtir le moteur avec la nouvelle clé compilée** et republier
   les binaires (SBOM + release notes marquées *security*).
3. **Ré-émettre toutes les licences actives** : `docflow-licence list`
   donne la liste ; pour chacune, `renew --key nouvelle-clé.priv.pem`.
4. **Republier chaque module** signé par la nouvelle clé module.
5. **Retirer du trust store** la clé compromise :
   `rm docflow-engine/src/main/resources/trusted-keys/{licence,module}/clé-compromise.pub`
   puis rebuilder. Les licences / modules signés par la clé compromise
   seront alors rejetés.
6. Conserver la trace écrite (date, scope, actions prises) pour le
   dossier compliance.

En cas de vol, considérer que les signatures faites **avant** la date
du vol sont toujours valables si elles n'ont pas pu être rejouées.
Après la date du vol, tout ce qui porte la clé compromise doit être
traité comme hostile.
