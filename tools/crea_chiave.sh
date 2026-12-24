#!/usr/bin/env bash
# Crea la chiave di firma, fuori dal repository. Va fatto UNA volta sola.
set -euo pipefail
DIR="${GIU_KEY_DIR:-$HOME/giu-chiave}"; REPO="$(cd "$(dirname "$0")/.." && pwd)"
KEYTOOL="$(command -v keytool || echo "${JAVA_HOME:-/usr}/bin/keytool")"
[ -e "$DIR/giu.jks" ] && { echo "Esiste già: $DIR/giu.jks. Non la sovrascrivo."; exit 1; }
umask 077; mkdir -p "$DIR"
read -rsp "Password della chiave (almeno 8 caratteri): " P; echo
read -rsp "Ripetila: " Q; echo
[ "$P" = "$Q" ] && [ ${#P} -ge 8 ] || { echo "Le password non coincidono o sono troppo corte."; exit 1; }
export P
"$KEYTOOL" -genkeypair -keystore "$DIR/giu.jks" -storetype PKCS12 -alias giu -keyalg RSA -keysize 4096 -validity 20000 -dname "CN=Giu" -storepass:env P -keypass:env P
printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=giu\nkeyPassword=%s\n' "$DIR/giu.jks" "$P" "$P" > "$DIR/keystore.properties"
ln -sfn "$DIR/keystore.properties" "$REPO/keystore.properties"
cat <<T

Fatto. Copia ORA la cartella $DIR in due posti diversi (chiavetta e gestore di password).
Se la perdi, gli aggiornamenti non si installeranno più sopra l'app esistente.

Dopo aver creato il repository su GitHub, dai la chiave ad Actions:
  base64 -w0 "$DIR/giu.jks" | gh secret set GIU_KEYSTORE_BASE64 -R nicoborghi/giu-map
  gh secret set GIU_KEYSTORE_PASSWORD -R nicoborghi/giu-map
T
