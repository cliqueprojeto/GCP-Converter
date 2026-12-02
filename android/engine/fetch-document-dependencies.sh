#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 ]]; then
  echo "Uso: $0 <pasta para as bibliotecas de documentos>" >&2
  exit 2
fi
lock="$(dirname "$0")/document-dependencies.tsv"
mkdir -p "$1"
destination=$(realpath "$1")
scratch=$(mktemp)
trap 'rm -f "$scratch"' EXIT

while IFS=$'\t' read -r digest artifact; do
  [[ "$digest" == \#* ]] && continue
  [[ "$digest" =~ ^[0-9a-f]{64}$ && "$artifact" == *.jar ]]
  name=${artifact##*/}
  if [[ -f "$destination/$name" ]] &&
      printf '%s  %s\n' "$digest" "$destination/$name" | sha256sum --check --status; then
    continue
  fi
  curl -fsSL --retry 2 "https://repo.maven.apache.org/maven2/$artifact" -o "$scratch"
  printf '%s  %s\n' "$digest" "$scratch" | sha256sum --check --status
  install -m 0644 "$scratch" "$destination/$name"
done < "$lock"
