#!/usr/bin/env bash
# Crea la chiave di firma, fuori dal repository. Va fatto UNA volta sola.
set -euo pipefail
DIR="${CREUZA_KEY_DIR:-$HOME/creuza-chiave}"; REPO="$(cd "$(dirname "$0")/.." && pwd)"
KEYTOOL="$(command -v keytool || echo "$HOME/micromamba/envs/creuza/lib/jvm/bin/keytool")"
[ -e "$DIR/creuza.jks" ] && { echo "Esiste già: $DIR/creuza.jks. Non la sovrascrivo."; exit 1; }
umask 077; mkdir -p "$DIR"
read -rsp "Password della chiave (almeno 8 caratteri): " P; echo
read -rsp "Ripetila: " Q; echo
[ "$P" = "$Q" ] && [ ${#P} -ge 8 ] || { echo "Le password non coincidono o sono troppo corte."; exit 1; }
export P
"$KEYTOOL" -genkeypair -keystore "$DIR/creuza.jks" -storetype PKCS12 -alias creuza -keyalg RSA -keysize 4096 -validity 20000 -dname "CN=Creuza" -storepass:env P -keypass:env P
printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=creuza\nkeyPassword=%s\n' "$DIR/creuza.jks" "$P" "$P" > "$DIR/keystore.properties"
ln -sfn "$DIR/keystore.properties" "$REPO/keystore.properties"
cat <<T

Fatto. Copia ORA la cartella $DIR in due posti diversi (chiavetta e gestore di password).
Se la perdi, gli aggiornamenti non si installeranno più sopra l'app esistente.

Dopo aver creato il repository su GitHub, dai la chiave ad Actions:
  base64 -w0 "$DIR/creuza.jks" | gh secret set CREUZA_KEYSTORE_BASE64 -R nicoborghi/creuza-map
  gh secret set CREUZA_KEYSTORE_PASSWORD -R nicoborghi/creuza-map
T
