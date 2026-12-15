#!/usr/bin/env bash

# sets eluvio.token in local.properties,
# which the build uses to replace ::TOKEN:: in demos/main/src/main/assets/eluvio.exolist.json


if [[ $# -ne 1 || ! "$1" =~ ^[A-Za-z0-9._=+/-]+$ ]]; then
  echo "usage: $0 <token>" >&2
  exit 1
fi

file="$(cd "$(dirname "$0")" && pwd)/local.properties"
touch "$file"

rest="$(grep -v '^eluvio\.token=' "$file" || true)"
printf '%s\neluvio.token=%s\n' "$rest" "$1" > "$file"

echo "Set eluvio.token in $file. Rebuild and reinstall the app to use it."
