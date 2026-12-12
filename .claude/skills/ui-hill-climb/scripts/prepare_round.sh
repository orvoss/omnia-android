#!/usr/bin/env bash
# Build an anonymized judging folder for one round.
#
# Usage: prepare_round.sh <.ui-climb-dir> <round-number>
#
# Copies round-N/ours, baseline (rounds > 0) and every refs/<name> folder into
# randomly assigned letters:
#   round-N/judge/A, B, C ...   the only thing judges see
#   round-N/map.txt             letter -> real name (never show to judges)
set -euo pipefail

root="${1:?usage: prepare_round.sh <.ui-climb-dir> <round-number>}"
n="${2:?usage: prepare_round.sh <.ui-climb-dir> <round-number>}"
rd="$root/round-$n"

[[ -d "$rd/ours" ]] || { echo "error: $rd/ours not found — take screenshots first" >&2; exit 1; }

sources=("ours:$rd/ours")
# omnia: other variants of ours judged in the same round (e.g. round-N/variant-clean, the clean layout).
for d in "$rd"/variant-*/; do
  [[ -d "$d" ]] && sources+=("$(basename "$d"):${d%/}")
done
# Round 0 is the baseline itself; later rounds include it as a reference.
if [[ "$n" != "0" && -d "$root/baseline" ]]; then sources+=("baseline:$root/baseline"); fi
if [[ -d "$root/refs" ]]; then
  for d in "$root"/refs/*/; do
    [[ -d "$d" ]] && sources+=("ref-$(basename "$d"):${d%/}")
  done
fi

letters=(A B C D E F G H)
if (( ${#sources[@]} > ${#letters[@]} )); then
  echo "error: at most ${#letters[@]} products per round" >&2; exit 1
fi

rm -rf "$rd/judge"; mkdir -p "$rd/judge"
: > "$rd/map.txt"

i=0
while IFS= read -r entry; do
  name="${entry%%:*}"; dir="${entry#*:}"
  l="${letters[$i]}"
  mkdir -p "$rd/judge/$l"
  cp "$dir"/*.png "$rd/judge/$l/"
  echo "$l $name" >> "$rd/map.txt"
  i=$((i+1))
done < <(printf '%s\n' "${sources[@]}" | awk 'BEGIN{srand()} {print rand() "\t" $0}' | sort -n | cut -f2-)

echo "judge dir: $rd/judge"
cat "$rd/map.txt"
