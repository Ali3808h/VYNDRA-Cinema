#!/usr/bin/env sh
# Lightweight, checksum-verified Gradle bootstrap for phone/Codespaces workflows.
set -eu
GRADLE_VERSION="9.2.1"
GRADLE_SHA256="72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f"
GRADLE_HOME_BASE="${GRADLE_USER_HOME:-$HOME/.gradle}/vyndra-bootstrap"
DIST_DIR="$GRADLE_HOME_BASE/gradle-$GRADLE_VERSION"
ZIP_FILE="$GRADLE_HOME_BASE/gradle-$GRADLE_VERSION-bin.zip"
if [ ! -x "$DIST_DIR/bin/gradle" ]; then
  mkdir -p "$GRADLE_HOME_BASE"
  if [ ! -f "$ZIP_FILE" ]; then
    echo "Downloading Gradle $GRADLE_VERSION..."
    if command -v curl >/dev/null 2>&1; then
      curl -fL "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" -o "$ZIP_FILE"
    elif command -v wget >/dev/null 2>&1; then
      wget -O "$ZIP_FILE" "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
    else
      echo "ERROR: curl or wget is required to bootstrap Gradle." >&2
      exit 1
    fi
  fi
  if command -v sha256sum >/dev/null 2>&1; then
    echo "$GRADLE_SHA256  $ZIP_FILE" | sha256sum -c -
  elif command -v shasum >/dev/null 2>&1; then
    echo "$GRADLE_SHA256  $ZIP_FILE" | shasum -a 256 -c -
  else
    echo "ERROR: sha256sum or shasum is required to verify Gradle." >&2
    exit 1
  fi
  unzip -q -o "$ZIP_FILE" -d "$GRADLE_HOME_BASE"
fi
exec "$DIST_DIR/bin/gradle" "$@"
