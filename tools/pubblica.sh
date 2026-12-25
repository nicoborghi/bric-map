#!/usr/bin/env bash
# Compila l'app con la Liguria inclusa, la firma con la chiave definitiva e la pubblica su GitHub.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${BRIC_DATA:?manca BRIC_DATA}"
REPO=nicoborghi/bric-map
V=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
[ -f keystore.properties ] || { echo "Manca la chiave: prima tools/crea_chiave.sh"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Ci sono modifiche non salvate in un commit"; exit 1; }
git fetch -q origin main
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo "Prima: git push"; exit 1; }
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug -PbundleMap="$BRIC_DATA/out/liguria"
./gradlew :app:assembleRelease -PbundleMap="$BRIC_DATA/out/liguria"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
cp app/build/outputs/apk/release/app-release.apk "$T/bric.apk"
CERT=$("$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs "$T/bric.apk")
echo "$CERT"
if grep -q "Android Debug" <<< "$CERT"; then echo "Firmato con la chiave di debug: non pubblico"; exit 1; fi
(cd "$T" && sha256sum bric.apk > bric.apk.sha256)
awk -v v="$V" '/^## /{p = ($2 == v)} p && !/^## /' CHANGELOG.md > "$T/note.md"
gh release create "v$V" -R "$REPO" --target main --title "Bric $V" --notes-file "$T/note.md" --latest "$T/bric.apk" "$T/bric.apk.sha256"
