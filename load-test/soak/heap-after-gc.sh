#!/usr/bin/env bash
# Heap after collection of each member, per hour, from the GC log the overlay turns on (-Xlog:gc). The member
# image is a JRE with no jcmd, so the log is the only view of its heap. Run it while the members' containers
# still exist: a recreated container starts a new log.
#
#   heap-after-gc.sh [hours the run lasted]
#
# Hours count from the first collection any member logged. A member, or a member's hour, with no collection read
# is reported as unknown and the script exits 1: it never prints a figure it did not read. Hours run to the last
# one any member logged, or to the argument: give it, or logs that all start late read as a shorter run.
set -uo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/common.sh"

wanted="${1:-0}"
[[ "$wanted" =~ ^[0-9]+$ ]] || { echo "usage: heap-after-gc.sh [hours the run lasted]" >&2; exit 2; }

summary="$(summary_file heap-after-gc)"
: > "$summary"
provenance_begin "$summary"

# One line per collection: <member> <docker timestamp> <heap after, KiB>.
collections=""
failed=0
for m in "${members[@]}"; do
  lines=""
  cid="$(docker ps -aq --filter "label=com.docker.compose.project=$project" --filter "label=com.docker.compose.service=$m" 2>/dev/null)" || cid=""
  cid="${cid%%$'\n'*}"
  if [ -n "$cid" ] && log="$(docker logs --timestamps "$cid" 2>/dev/null)"; then
    lines="$(printf '%s\n' "$log" | awk -v member="$m" '
      /\[gc *\] GC\([0-9]+\) Pause (Young|Full) / && match($0, /->[0-9]+[KMG]\(/) {
        after = substr($0, RSTART + 2, RLENGTH - 3)
        unit = substr(after, length(after))
        kib = (after + 0) * (unit == "G" ? 1048576 : unit == "M" ? 1024 : 1)
        print member, $1, kib
      }')"
  fi
  if [ -z "$lines" ]; then
    note "$summary" "$m: unknown (no collection read from its log)"
    failed=1
    continue
  fi
  collections+="$lines"$'\n'
done

report="$(printf '%s' "$collections" | awk -v members="${members[*]}" -v wanted="$wanted" '
  # Seconds since 1970 of a UTC timestamp, without gawk: days_from_civil, then the time of day.
  function seconds(t,    y, m, d, era, yoe, doy, doe) {
    y = substr(t, 1, 4) + 0; m = substr(t, 6, 2) + 0; d = substr(t, 9, 2) + 0
    if (m <= 2) { y--; m += 12 }
    era = int(y / 400); yoe = y - era * 400
    doy = int((153 * (m - 3) + 2) / 5) + d - 1
    doe = yoe * 365 + int(yoe / 4) - int(yoe / 100) + doy
    return (era * 146097 + doe - 719468) * 86400 + substr(t, 12, 2) * 3600 + substr(t, 15, 2) * 60 + substr(t, 18, 2)
  }
  { member[NR] = $1; at[NR] = seconds($2); kib[NR] = $3; if (NR == 1 || at[NR] < first) { first = at[NR]; from = $2 } }
  END {
    for (i = 1; i <= NR; i++) {
      hour = int((at[i] - first) / 3600) + 1
      if (hour > hours) hours = hour
      key = member[i] " " hour
      seen[member[i]] = 1
      if (!(key in n)) { low[key] = kib[i]; high[key] = kib[i] }
      n[key]++
      if (kib[i] < low[key]) low[key] = kib[i]
      if (kib[i] > high[key]) high[key] = kib[i]
      last[key] = kib[i]
    }
    if (NR == 0) exit 0
    if (wanted + 0 > hours) hours = wanted + 0
    printf "hours=%d counted from %s\n", hours, from
    count = split(members, name, " ")
    for (k = 1; k <= count; k++) {
      # A member with no collection at all has had its own line already.
      if (!(name[k] in seen)) continue
      for (hour = 1; hour <= hours; hour++) {
        key = name[k] " " hour
        if (!(key in n)) {
          printf "%s hour=%d unknown (no collection read)\n", name[k], hour
          missing = 1
          continue
        }
        printf "%s hour=%d collections=%d heapAfterGcMiB min=%.1f max=%.1f last=%.1f\n", name[k], hour, n[key], \
          low[key] / 1024, high[key] / 1024, last[key] / 1024
      }
    }
    exit missing
  }')" || failed=1
[ -z "$report" ] || note "$summary" "$report"
exit "$failed"
