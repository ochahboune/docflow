---
description: Scaffold a new client change-request file and validate the tree.
allowed-tools:
  - Bash(ls:*)
  - Bash(cat:*)
  - Bash(mkdir:*)
  - Bash(grep:*)
  - Bash(find:*)
  - Bash(date:*)
  - Bash(scripts/change-requests/validate.sh:*)
  - Read
  - Write
---

# /change-request `<client-slug> "<title>"`

Open a new change request for a client. Produces a well-formed markdown file
under `change-requests/<client-slug>/<yyyy-mm-dd>-<slug>.md` seeded from
`change-requests/_template.md`, with the next available `id` and the right
`createdAt`. Then validates the whole tree.

## Inputs

- `$1` = `<client-slug>` — kebab-case folder name. Must already exist OR you
  create it explicitly (the first CR for a client is a deliberate act).
- `$2` = `<title>` — short sentence. The slug of the filename is derived
  from this.

## Workflow

### 1. Resolve the next id

```bash
YEAR="$(date +%Y)"
# Find the highest CR-<YEAR>-NNNN already present, add 1.
NEXT=$(find change-requests -type f -name "*.md" -print0 \
  | xargs -0 grep -h "^id: CR-${YEAR}-" 2>/dev/null \
  | sed "s/^id: CR-${YEAR}-\([0-9]\{4\}\).*/\1/" \
  | sort -n | tail -1)
NEXT=$(printf "%04d" "$(( ${NEXT:-0} + 1 ))")
ID="CR-${YEAR}-${NEXT}"
```

### 2. Resolve the file path

```bash
CLIENT="$1"
TODAY="$(date +%Y-%m-%d)"
# slugify the title: lowercase ASCII, spaces + punctuation → dashes.
SLUG=$(echo "$2" | iconv -t ASCII//TRANSLIT//IGNORE | tr '[:upper:]' '[:lower:]' \
  | tr -c 'a-z0-9' '-' | sed -E 's/-+/-/g;s/^-|-$//g')
FILE="change-requests/${CLIENT}/${TODAY}-${SLUG}.md"
mkdir -p "change-requests/${CLIENT}"
[ -e "$FILE" ] && { echo "Refuse to overwrite $FILE"; exit 1; }
```

### 3. Write the file from the template

Read `change-requests/_template.md` with the Read tool and emit the same body
with the frontmatter filled in:

```yaml
id: <ID>
client: <CLIENT>
title: <$2 verbatim, double-quoted>
requester: TODO — fill in
createdAt: <TODAY>
status: DRAFT
```

Leave the three required body sections (`## Description`, `## Impact`,
`## Effort`) as empty-with-placeholder — the operator will fill them.

### 4. Validate

```bash
scripts/change-requests/validate.sh
```

If it fails, fix the file and re-run; never commit a CR that doesn't pass
the validator.

### 5. Final report (print to chat)

```
CR opened:  <FILE>
id:         <ID>
client:     <CLIENT>
status:     DRAFT

Next steps:
  1. Fill in the Description / Impact / Effort sections.
  2. Set status: PROPOSED once ready to send to the client.
  3. Record the client's written approval in validatedBy / validatedOn
     when they confirm — see docs/change-requests.md.
```

Never commit on behalf of the operator — leave the file untracked so they
decide when to stage it.
