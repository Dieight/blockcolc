#!/bin/sh
# Exercise the same control flow as the deploy EXIT trap without running any
# real service, opening a connection, or touching a release directory.
set -eu
. "$(dirname "$0")/../tools/rollback-preflight.sh"
rollback_compatible() {
  if [ -z "$events" ]; then events="check"; return "$first"; fi
  events="$events check"
  return "$second"
}
sudo() {
  [ "$1" = "-n" ] && [ "$2" = "systemctl" ] && [ "$4" = "blockcolc-cloud" ] || exit 2
  events="$events $3"
  case "$3" in stop) return "$stop";; start) return 0;; *) exit 2;; esac
}
verify() {
  first=$1 second=$2 stop=$3 expected_result=$4 expected_events=$5 events=''
  result=0
  stop_for_rollback || result=$?
  [ "$result" = "$expected_result" ] && [ "$events" = "$expected_events" ] || {
    echo "unexpected: status=$result, events=$events" >&2
    exit 1
  }
}
verify 1 0 0 1 'check'
verify 0 0 1 1 'check stop'
verify 0 1 0 1 'check stop check start'
verify 0 0 0 0 'check stop check'
echo "Rollback preflight: 4 scenarios passed."
