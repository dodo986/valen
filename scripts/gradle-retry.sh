#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
#
# Runs Gradle, and tries again when it could not get as far as building: a plugin repository or
# Maven Central that is briefly unreachable (a 5xx, a reset connection, a DNS hiccup) fails a
# release that nothing about the code caused. v1.0.0-beta.4 died exactly that way: the release
# job's Gradle home was empty, the plugin portal answered once with nothing, and the run stopped at
# "Version number" with the foojay toolchain plugin "not found" — the tag then had to be released
# again by hand.
#
# A failure the build itself caused is not retried: only one whose output names a repository that
# did not answer is.
#
#   scripts/gradle-retry.sh -q --no-daemon -Pvalen.version=1.2.3 printVersion
#
# VALEN_GRADLE_TRIES (default 3) sets how many times it may run. Everything Gradle prints still
# goes to stdout (a caller may capture it); the retry lines go to stderr.
set -uo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
tries=${VALEN_GRADLE_TRIES:-3}
log=$(mktemp)
trap 'rm -f "$log"' EXIT

# What a repository that did not answer looks like. Gradle says "was not found in any of the
# following sources" when a plugin could not be fetched at all, "Could not GET/HEAD/download" when
# a module (or the wrapper's own distribution) could not be fetched, and names the HTTP status when
# the server answered badly.
transient='was not found in any of the following sources|Could not (resolve|GET|HEAD|download|install)|Could not determine the dependencies|Connection (reset|refused|timed out)|Read timed out|Remote host terminated|SSL (handshake|peer)|status code 5[0-9][0-9]|HTTP response code: 5[0-9][0-9]|(Bad Gateway|Service Unavailable|Gateway Time-?out|Internal Server Error)'

status=1
for try in $(seq 1 "$tries"); do
  : >"$log"
  ( cd "$root" && ./gradlew "$@" ) 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  [ "$status" = 0 ] && exit 0
  # A real build failure (a test, a compile error, a bad property) is the answer: keep it.
  if [ "$try" = "$tries" ] || ! grep -qE "$transient" "$log"; then
    exit "$status"
  fi
  wait=$((try * 15))
  echo "gradle-retry: attempt $try of $tries did not reach a repository; trying again in ${wait}s" >&2
  sleep "$wait"
done
exit "$status"
