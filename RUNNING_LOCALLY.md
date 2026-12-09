# Lancer Docflow en local avec Claude

## Prérequis

- **Java 21** (`java -version` doit afficher `21.x`)
- **Maven 3.9+** (`mvn -version`)

---

## 1. Compiler le projet

```bash
cd /home/othman/projects/docflow
mvn package -pl docflow-app -am -DskipTests
```

L'archive exécutable se trouve dans `docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar`.

---

## 2. Clé API Anthropic

La clé est déjà configurée dans `docflow-app/src/main/resources/application.properties` — aucune manipulation supplémentaire n'est nécessaire sur ce poste.

Pour un autre poste, remplacer la ligne dans `application.properties` :

```properties
ANTHROPIC_API_KEY=sk-ant-...ta-clé-ici...
```

---

## 3. Lancer l'application

### Option A — Maven (développement)

```bash
cd /home/othman/projects/docflow
mvn spring-boot:run -pl docflow-app
```

### Option B — JAR direct

```bash
java -jar docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar
```

### Option C — Docker Compose

```bash
docker build -t docflow:1.0.0-SNAPSHOT .
docker-compose up
```

---

## 3b. Lancer en mode démo

Le mode démo crée automatiquement un projet « Démo — Factures fournisseurs » avec des données
pré-remplies (3 paires d'exemples, 1 mapping validé, 6 documents traités, 2 candidats).

### Option A — Maven (développement)

```bash
cd /home/othman/projects/docflow
mvn spring-boot:run -pl docflow-app -Dspring-boot.run.profiles=demo
```

### Option B — JAR direct

```bash
java -jar docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar --spring.profiles.active=demo
```

Le log de démarrage doit contenir :
```
INFO  Demo data seeded: 6 docs (project 'Démo — Factures fournisseurs', id=...)
```

> Les données de démo ne sont pas supprimées au redémarrage — elles sont détectées et conservées
> (idempotent). Pour repartir de zéro : `rm -rf ./docflow-data/` puis relancer.

---

## 4. URLs et identifiants

| Accès | URL |
|---|---|
| **Swagger UI** (tester l'API) | http://localhost:8080/api/swagger-ui |
| **OpenAPI JSON** | http://localhost:8080/api/docs |
| **Health check** | http://localhost:8080/api/v1/health |
| **Coût des appels Claude** | http://localhost:8080/api/v1/api-cost |
| **Interface web** | http://localhost:8080/ui |

**Identifiants par défaut** : `admin` / `changeme`

Dans Swagger UI, cliquer **Authorize** (cadenas) et entrer ces identifiants avant d'appeler les endpoints.

---

## 5. Modèles Claude configurés

| Propriété | Défaut | Usage |
|---|---|---|
| `docflow.claude.mapping-model` | `claude-sonnet-4-6` | Génération et correction de mappings |
| `docflow.claude.extraction-model` | `claude-haiku-4-5-20251001` | Extraction de champs sur documents |

Configurable sans recompiler :

```bash
java -jar docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar \
  --docflow.claude.mapping-model=claude-sonnet-4-6 \
  --docflow.claude.extraction-model=claude-haiku-4-5-20251001
```

> Si un model ID invalide est configuré, l'application refuse de démarrer avec un message clair.

---

## 6. Scénario de test rapide (end-to-end)

Toutes les requêtes ci-dessous peuvent se faire via **Swagger UI** ou `curl`.

### 6.1 Créer un projet

```bash
curl -s -u admin:changeme -X POST http://localhost:8080/api/v1/projects \
  -H "Content-Type: application/json" \
  -d '{"name":"Test","cloudPolicy":"local"}' | jq .
```

Noter l'`id` retourné — c'est le `{projectId}`.

### 6.2 Créer une transformation

```bash
curl -s -u admin:changeme -X POST http://localhost:8080/api/v1/projects/{projectId}/transformations \
  -H "Content-Type: application/json" \
  -d '{"name":"Factures fournisseur"}' | jq .
```

Noter l'`id` — c'est le `{transformationId}`.

### 6.3 Générer un mapping via Claude

Claude génère le mapping, le teste, et le corrige automatiquement jusqu'à 2 fois si nécessaire.

```bash
curl -s -u admin:changeme -X POST \
  http://localhost:8080/api/v1/transformations/{transformationId}/generate-mapping \
  -H "Content-Type: application/json" \
  -d '{
    "examples": [{
      "text": "Fournisseur: ACME Corp\nMontant HT: 1200.00\nTVA: 240.00\n",
      "expected": {
        "vendor": "ACME Corp",
        "amount_ht": "1200.00",
        "tva": "240.00"
      }
    }]
  }' | jq .
```

La réponse indique :
- `state` : `DRAFT` (mapping valide) ou `NEEDS_AI` (correction humaine requise)
- `correctionRounds` : nombre de corrections automatiques effectuées
- `failingFields` : champs non extraits correctement

### 6.4 Soumettre et valider le mapping

```bash
# DRAFT → READY_FOR_VALIDATION
curl -s -u admin:changeme -X POST http://localhost:8080/api/v1/mappings/{mappingId}/submit | jq .

# READY_FOR_VALIDATION → VALIDATED
curl -s -u admin:changeme -X POST http://localhost:8080/api/v1/mappings/{mappingId}/validate | jq .
```

### 6.5 Envoyer un document

```bash
curl -s -u admin:changeme -X POST \
  http://localhost:8080/api/v1/projects/{projectId}/documents \
  -F "file=@/chemin/vers/facture.txt" | jq .
```

### 6.6 Traiter le document

```bash
curl -s -u admin:changeme -X POST \
  "http://localhost:8080/api/v1/documents/{docId}/process?transformationId={transformationId}" | jq .
```

Statuts possibles :
- `ACCEPTED` — tous les checks passent
- `REVIEW` — un check a échoué ou ambiguïté de mapping

### 6.7 Exporter les résultats

```bash
# CSV
curl -s -u admin:changeme \
  "http://localhost:8080/api/v1/projects/{projectId}/export?format=csv" -o export.csv

# Excel
curl -s -u admin:changeme \
  "http://localhost:8080/api/v1/projects/{projectId}/export?format=xlsx" -o export.xlsx
```

---

## 7. Données persistées

Base H2 et fichiers uploadés dans `./docflow-data/`.  
Pour repartir de zéro : `rm -rf ./docflow-data/` puis relancer.

---

## 8. Vérifier le coût des appels Claude

```bash
curl -s -u admin:changeme http://localhost:8080/api/v1/api-cost | jq .
```
