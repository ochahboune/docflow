# Docflow — Code signing (Windows)

Les CA EV / OV ne délivrent **plus** de certificats de signature de code
sous forme de fichier `.pfx` : la clé privée doit vivre dans un module
matériel. Docflow signe donc `Docflow.exe`, les DLLs du lanceur,
`Docflow-Setup-*.exe` et `unins*.exe` via un fournisseur HSM cloud.

Le choix du fournisseur se fait au niveau du workflow release-windows
par le secret **`SIGNING_PROVIDER`**. Valeurs supportées :

| Valeur                | Fournisseur                           | Mode                                                                 |
|-----------------------|---------------------------------------|----------------------------------------------------------------------|
| `digicert-keylocker`  | DigiCert KeyLocker                    | `smctl` configure `signtool.exe` qui pousse l'empreinte à signer vers le HSM. |
| `sslcom-esigner`      | SSL.com eSigner CodeSignTool          | `CodeSignTool.bat` envoie le binaire à l'API eSigner.                |
| `none` (ou vide)      | Pas de signature                      | Le job renomme `Docflow-Setup-*.exe` → `Docflow-Setup-*-UNSIGNED.exe`. Avertissement bruyant en logs. |

Toute autre valeur fait **échouer** le job — pas de retour silencieux
vers l'état non signé.

Après la signature, le job exécute systématiquement :

```
signtool verify /pa /v <chaque fichier>
```

Un fichier non signé alors qu'un fournisseur est configuré fait tomber
le job (exit 1). Toutes les signatures portent un **horodatage RFC 3161**
— les binaires restent vérifiables après expiration du certificat.

---

## Quel fournisseur choisir

| Critère                 | DigiCert KeyLocker                              | SSL.com eSigner                                      |
|-------------------------|-------------------------------------------------|------------------------------------------------------|
| Coût annuel OV          | ~€ 500                                          | ~€ 180                                               |
| Coût annuel EV          | ~€ 650                                          | ~€ 280                                               |
| SmartScreen "instantané" (EV) | oui                                       | oui                                                  |
| CI friendly             | oui — `smctl` + `signtool` sur le runner        | oui — CLI jar `CodeSignTool.bat`                     |
| Débit max               | ~50 signatures / minute                         | ~10 signatures / minute (quota 2FA)                  |
| Pré-requis Setup        | installer MSI de `smctl` + certificat client P12 | télécharger `CodeSignTool.zip` + secret TOTP        |

En pratique :

- Démarrage rapide, petit volume → **SSL.com eSigner**.
- Volume plus grand ou intégration déjà DigiCert → **DigiCert KeyLocker**.

---

## Secrets GitHub à configurer

Allez dans *Settings → Secrets and variables → Actions* du dépôt
`ochahboune/docflow` et créez :

### Pour tous les modes actifs

| Nom                      | Contenu                                              |
|--------------------------|------------------------------------------------------|
| `SIGNING_PROVIDER`       | `digicert-keylocker` **ou** `sslcom-esigner` **ou** `none`. |

### DigiCert KeyLocker (`SIGNING_PROVIDER=digicert-keylocker`)

| Nom                                | Contenu                                                                                                |
|-------------------------------------|-------------------------------------------------------------------------------------------------------|
| `SM_HOST`                          | URL de votre instance KeyLocker, e.g. `https://clientauth.one.digicert.com`.                          |
| `SM_API_KEY`                       | API key copiée depuis le portail.                                                                     |
| `SM_CLIENT_CERT_FILE_B64`          | Le fichier `.p12` d'authentification client encodé base64 (`base64 -w0 cert.p12`).                    |
| `SM_CLIENT_CERT_PASSWORD`          | Mot de passe du `.p12`.                                                                               |
| `SM_CODE_SIGNING_CERT_SHA1_HASH`   | Empreinte SHA-1 du certif de signature de code (visible via `smctl keypair list` après setup local).  |

### SSL.com eSigner (`SIGNING_PROVIDER=sslcom-esigner`)

| Nom                | Contenu                                                     |
|--------------------|-------------------------------------------------------------|
| `ES_USERNAME`      | Votre identifiant SSL.com.                                  |
| `ES_PASSWORD`      | Mot de passe du compte.                                     |
| `ES_TOTP_SECRET`   | Le secret TOTP d'eSigner (fourni à l'activation 2FA).       |
| `ES_CREDENTIAL_ID` | ID du credential de signature (visible dans *My Orders → Signing Credentials*). |

---

## Que fait le job quand `SIGNING_PROVIDER` est absent ?

- Avertissement en logs : "SIGNING_PROVIDER not set — binaries unsigned."
- `Docflow-Setup-1.2.3.exe` est renommé `Docflow-Setup-1.2.3-UNSIGNED.exe`
  avant l'étape *Attach to release* — impossible de livrer un installeur
  signé-apparent sans l'avoir vraiment signé.
- Aucune vérification `signtool verify` n'est exécutée (rien à vérifier).

---

## Vérifier manuellement une signature

Sur une machine Windows, clic-droit → *Propriétés → Signatures numériques*.
En CLI :

```
signtool verify /pa /v Docflow-Setup-1.2.3.exe
```

La sortie doit mentionner un timestamp RFC 3161 et une chaîne de
confiance remontant à une racine du Windows Root Store.
