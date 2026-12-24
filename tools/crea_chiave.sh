#!/usr/bin/env bash
# Crea la chiave di firma, fuori dal repository. Va fatto UNA volta sola.
set -euo pipefail
DIR="${BRIC_KEY_DIR:-$HOME/bric-chiave}"; REPO="$(cd "$(dirname "$0")/.." && pwd)"
KEYTOOL="$(command -v keytool || echo "${JAVA_HOME:-/usr}/bin/keytool")"
[ -e "$DIR/bric.jks" ] && { echo "Esiste già: $DIR/bric.jks. Non la sovrascrivo."; exit 1; }
umask 077; mkdir -p "$DIR"
read -rsp "Password della chiave (almeno 8 caratteri): " P; echo
read -rsp "Ripetila: " Q; echo
[ "$P" = "$Q" ] && [ ${#P} -ge 8 ] || { echo "Le password non coincidono o sono troppo corte."; exit 1; }
export P
"$KEYTOOL" -genkeypair -keystore "$DIR/bric.jks" -storetype PKCS12 -alias bric -keyalg RSA -keysize 4096 -validity 20000 -dname "CN=Bric" -storepass:env P -keypass:env P
printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=bric\nkeyPassword=%s\n' "$DIR/bric.jks" "$P" "$P" > "$DIR/keystore.properties"
ln -sfn "$DIR/keystore.properties" "$REPO/keystore.properties"
cat <<T

Fatto. Copia ORA la cartella $DIR in due posti diversi (chiavetta e gestore di password).
Se la perdi, gli aggiornamenti non si installeranno più sopra l'app esistente.

Dopo aver creato il repository su GitHub, dai la chiave ad Actions:
  base64 -w0 "$DIR/bric.jks" | gh secret set BRIC_KEYSTORE_BASE64 -R nicoborghi/bric-map
  gh secret set BRIC_KEYSTORE_PASSWORD -R nicoborghi/bric-map
T
