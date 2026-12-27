#!/usr/bin/env bash
# Run once on your own computer (Git Bash on Windows, macOS or Linux). Creates ALO's release
# signing key and stores it in the GitHub repository's secrets, so every release is signed
# with the same key and installs over the previous one.
# Needs: openssl, and the GitHub CLI logged in (gh auth login).
#
#   bash tools/setup-signing.sh            create the key and store it
#   bash tools/setup-signing.sh --upload   store the saved key again (after a failed upload)
#   bash tools/setup-signing.sh --force    replace an existing key; the old files are kept
set -euo pipefail

REPO="404raishin/ALO-downloader"
DIR="${ALO_SIGNING_DIR:-$HOME/alo-signing}"
KEY_ALIAS="alo"
SECRETS="ALO_KEYSTORE_BASE64 ALO_KEYSTORE_PASSWORD ALO_KEY_ALIAS ALO_KEY_PASSWORD"

die() { echo "Error: $*" >&2; exit 1; }

MODE="${1:-create}"
case "$MODE" in
  create | --force | --upload) ;;
  *) die "unknown option $MODE (use --upload or --force)" ;;
esac

command -v openssl >/dev/null || die "openssl was not found"
command -v gh >/dev/null || die "the GitHub CLI (gh) was not found: https://cli.github.com"
existing=$(gh secret list -R "$REPO") || die "gh cannot read the secrets of $REPO. Run: gh auth login"

if [ "$MODE" = create ]; then
  if [ -e "$DIR/release.p12" ]; then
    die "a key already exists in $DIR. --upload stores it on GitHub again, --force makes a new one"
  fi
  for name in $SECRETS; do
    if printf '%s\n' "$existing" | grep -q "^$name[[:space:]]"; then
      die "$REPO already has the secret $name. A new key cannot update installed apps; --force replaces it anyway"
    fi
  done
fi

umask 077
mkdir -p "$DIR"
# Relative file names from here on: a Windows openssl does not understand /c/... paths.
cd "$DIR"

if [ "$MODE" != --upload ]; then
  if [ -e release.p12 ]; then
    old="old-$(date +%Y%m%d-%H%M%S)"
    mkdir "$old"
    mv release.p12 password.txt "$old/"
    echo "The previous key was moved to $DIR/$old"
  fi
  trap 'rm -f key.pem cert.pem req.cnf new.p12' EXIT
  # The name is in a file because Git Bash rewrites "-subj /CN=..." into a Windows path.
  printf '[req]\nprompt = no\ndistinguished_name = dn\n[dn]\nCN = ALO Downloader\n' > req.cnf
  # tr: a Windows openssl ends its lines with CRLF.
  STORE_PASSWORD=$(openssl rand -hex 24 | tr -d '\r\n')
  [ "${#STORE_PASSWORD}" -eq 48 ] || die "openssl could not make a password"
  export STORE_PASSWORD
  openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 10950 -config req.cnf \
    -keyout key.pem -out cert.pem 2>/dev/null || die "openssl could not create the key"
  openssl pkcs12 -export -inkey key.pem -in cert.pem -name "$KEY_ALIAS" \
    -passout env:STORE_PASSWORD -out new.p12 || die "openssl could not create the keystore"
  printf '%s\n' "$STORE_PASSWORD" > password.txt
  mv new.p12 release.p12
fi

[ -s release.p12 ] && [ -s password.txt ] || die "no saved key in $DIR"
STORE_PASSWORD=$(tr -d '\r\n' < password.txt)

store() { gh secret set "$1" -R "$REPO" >/dev/null || die "could not store $1. The key is saved in $DIR; try again with --upload"; }
openssl base64 -A -in release.p12 | store ALO_KEYSTORE_BASE64
printf '%s' "$STORE_PASSWORD" | store ALO_KEYSTORE_PASSWORD
printf '%s' "$KEY_ALIAS" | store ALO_KEY_ALIAS
printf '%s' "$STORE_PASSWORD" | store ALO_KEY_PASSWORD

cat <<EOF
Done. The next release of $REPO is signed with this key.

BACK UP THIS FOLDER NOW, for example on a USB stick or in your password manager:
  $DIR
It holds release.p12 (the key) and password.txt (its password). GitHub never shows the
secrets again: if you lose both, installed apps cannot be updated any more.
Do not share it or put it into a repository.
EOF
