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
  cached="${GCP_DEPENDENCY_CACHE:-}/$name"
  if [[ -n "${GCP_DEPENDENCY_CACHE:-}" && -f "$cached" ]] &&
      printf '%s  %s\n' "$digest" "$cached" | sha256sum --check --status; then
    install -m 0644 "$cached" "$destination/$name"
    continue
  fi
  ok=false
  for attempt in 1 2 3 4 5 6; do
    for mirror in https://repo.maven.apache.org/maven2 https://repo1.maven.org/maven2; do
      if curl -fsSL --retry 2 --retry-delay 5 "$mirror/$artifact" -o "$scratch" &&
          printf '%s  %s\n' "$digest" "$scratch" | sha256sum --check --status; then
        ok=true; break 2
      fi
    done
    sleep $((attempt * 10))
  done
  $ok || { echo "Falha ao baixar $artifact" >&2; exit 1; }
  install -m 0644 "$scratch" "$destination/$name"
  if [[ -n "${GCP_DEPENDENCY_CACHE:-}" ]]; then
    mkdir -p "$GCP_DEPENDENCY_CACHE"
    install -m 0644 "$scratch" "$cached"
  fi
done < "$lock"
