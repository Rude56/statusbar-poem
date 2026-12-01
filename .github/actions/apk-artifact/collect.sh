#!/usr/bin/env bash
set -euo pipefail
case "$VARIANT" in
  debug) suffix=-debug ;;
  release) suffix= ;;
  *) echo 'Expected debug or release' >&2; exit 1 ;;
esac
src="app/build/outputs/apk/$VARIANT/app-$VARIANT.apk"
tools="$ANDROID_HOME/build-tools/37.0.0"
"$tools/apksigner" verify "$src"
badging=$("$tools/aapt2" dump badging "$src")
package=${badging%%$'\n'*}
name_re=" versionName='([A-Za-z0-9._-]+)'"
code_re=" versionCode='([0-9]+)'"
[[ "$package" =~ $name_re ]] || { echo 'Invalid APK version name' >&2; exit 1; }; version=${BASH_REMATCH[1]}
[[ "$package" =~ $code_re ]] || { echo 'Invalid APK version code' >&2; exit 1; }; code=${BASH_REMATCH[1]}
name="statusbar-poem-$version$suffix"
path="out/$name.apk"
mkdir -p out
cp -- "$src" "$path"
hash=$(sha256sum "$path"); hash=${hash%% *}
printf 'name=%s\npath=%s\n' "$name" "$path" >> "$GITHUB_OUTPUT"
printf '`%s.apk` · versionCode `%s` · SHA-256 `%s`\n' "$name" "$code" "$hash" >> "$GITHUB_STEP_SUMMARY"
