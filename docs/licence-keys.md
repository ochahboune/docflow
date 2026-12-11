# Docflow — gestion des clés de signature + sauvegardes

Document interne Aryamind. **À conserver hors ligne**, séparé du dépôt
public. Trois objets critiques :

| Objet                       | Rôle                                                  | Où il vit                                       |
|-----------------------------|-------------------------------------------------------|-------------------------------------------------|
| Clé privée licence          | Signer les fichiers `licence.json` clients.           | `~/.docflow-licence/<nom>.priv.pem` (chiffré).  |
| Clé privée module           | Signer les paquets `.dfmod`.                          | `~/.docflow-licence/<nom>.priv.pem` (chiffré).  |
| Base registre               | Trace de toute licence émise + audit.                 | `~/.docflow-licence/registry.sqlite`.           |

Les deux clés privées sont **AES-GCM**, dérivées par PBKDF2 (310 000 itérations).
Perdre la passphrase ⇒ la clé est perdue. Perdre la clé ⇒ aucune nouvelle
licence (ou mise à jour de module) signable, les anciennes continuent à
fonctionner tant que le `.pub` correspondant reste dans le trust store du
moteur (voir *rotation* ci-dessous).

## 1. Première initialisation

### Clé licence (une fois par génération de clé)

```bash
docflow-licence init --key ~/.docflow-licence --name prod
# → prod.priv.pem (chiffré, 0600) + prod.pub
# Copier prod.pub dans docflow-engine/src/main/resources/docflow.pub
# puis rebuilder le moteur :
cp ~/.docflow-licence/prod.pub docflow-engine/src/main/resources/docflow.pub
mvn -pl docflow-engine clean package -Pobfuscate -DskipTests
```

### Clé module (indépendante de la clé licence)

```bash
docflow-module init --key ~/.docflow-licence --name prod-module
# → prod-module.priv.pem + prod-module.pub
cp ~/.docflow-licence/prod-module.pub \
   docflow-engine/src/main/resources/docflow-module.pub
mvn -pl docflow-engine clean package -Pobfuscate -DskipTests
```

> **Pourquoi deux clés séparées ?** Si la clé licence fuit, l'attaquant peut
> émettre des licences mais pas de modules ; si la clé module fuit,
> l'inverse. On garde les deux surfaces d'attaque orthogonales.

## 2. Sauvegarde

### Quoi sauvegarder

- `~/.docflow-licence/*.priv.pem` — les clés chiffrées ET leurs passphrases
  (passphrase sur un support séparé, voir §3).
- `~/.docflow-licence/registry.sqlite` — sinon on ne sait plus qui a quelle
  licence.
- `docflow-engine/src/main/resources/docflow.pub`
- `docflow-engine/src/main/resources/docflow-module.pub`
- `docflow-engine/src/main/resources/trusted-keys/*.pub` (clés tournées).

### Comment

**Deux copies, deux lieux** :

1. Chiffrer le dossier `~/.docflow-licence/` + les quatre fichiers `.pub` en
   un tar.gz chiffré :
   ```bash
   tar czf - ~/.docflow-licence \
              docflow-engine/src/main/resources/docflow.pub \
              docflow-engine/src/main/resources/docflow-module.pub \
              docflow-engine/src/main/resources/trusted-keys \
     | gpg --symmetric --cipher-algo AES256 \
           --output ~/backups/docflow-keys-$(date +%F).tar.gz.gpg
   ```
2. **Copie A** sur une clé USB chiffrée gardée dans le coffre.
3. **Copie B** chez un tiers de confiance (notaire, banque, ou associé
   habilité), scellée et datée.

Ré-exécuter cette sauvegarde :

- après chaque `init` / `rotate-key`,
- au minimum tous les 6 mois (vérifier l'intégrité des copies pendant
  qu'on y est).

## 3. Gestion des passphrases

- **Jamais sur le même support que la clé.** Si la clé est sur une USB, la
  passphrase est sur papier dans un autre tiroir.
- Un gestionnaire de mots de passe offline (KeePassXC, Bitwarden
  self-hosted) convient pour la copie opérationnelle.
- Partager l'accès à au moins **deux** personnes autorisées
  (l'indisponibilité d'un seul humain ne doit pas bloquer les
  renouvellements urgents).

## 4. Rotation d'une clé

Quand la clé d'un collaborateur part en retraite ou qu'on soupçonne une
compromission :

```bash
# 1. Nouvelle paire
docflow-licence rotate-key --db ~/.docflow-licence/registry.sqlite \
                            --key ~/.docflow-licence --name prod-2027
# 2. L'ancienne .pub reste dans trust-keys/ pour que les licences déjà émises
#    continuent à vérifier.
mv docflow-engine/src/main/resources/docflow.pub \
   docflow-engine/src/main/resources/trusted-keys/prod-2026.pub
cp ~/.docflow-licence/prod-2027.pub \
   docflow-engine/src/main/resources/docflow.pub
# 3. Rebuilder une release Docflow — les clients devront la déployer avant
#    la prochaine émission de licence signée par la nouvelle clé.
mvn -pl docflow-engine clean package -Pobfuscate -DskipTests
# 4. Détruire l'ancienne priv (une fois CERTAIN que la nouvelle fonctionne).
shred -u ~/.docflow-licence/prod-2026.priv.pem
```

Voir aussi `docflow-licence audit` : chaque rotation écrit une ligne
`ROTATE_KEY`.

## 5. Restauration après sinistre

1. Restaurer `~/.docflow-licence/` depuis une sauvegarde chiffrée.
2. Vérifier l'intégrité du registre :
   ```bash
   sqlite3 ~/.docflow-licence/registry.sqlite \
     "SELECT COUNT(*) AS licences FROM licence;
      SELECT COUNT(*) AS audit_rows FROM audit;"
   ```
3. Émettre un CR interne (voir `docs/change-requests.md`) décrivant
   l'incident + la date de restauration. Les clients n'ont **rien** à
   refaire côté installation : leur `licence.json` reste valide tant que
   le `.pub` associé est présent dans le trust store du moteur.

## 6. Ce qui NE doit JAMAIS arriver

- La clé privée dans le dépôt git (même chiffrée).
- La clé privée dans un artefact de CI, une release, ou un jar public.
- La passphrase par e-mail / messagerie non chiffrée.
- Un fichier `*.priv.pem` dans `/tmp` ou `~/Downloads`.
- Deux `.priv.pem` avec la même passphrase (préférer un gestionnaire par
  clé).

Toute violation = rotation immédiate (voir §4) + ticket post-mortem.
