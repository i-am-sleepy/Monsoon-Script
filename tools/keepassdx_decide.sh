#!/bin/bash
# Decides whether the weekly KeePassDX watcher (.github/workflows/keepassdx-watch.yml, D48) should open a test branch. Pure logic, no network, so it can be tested:
#   PIN_SHA=<pinned commit> PIN_TAG=<tag of the pin, may be empty> TAG=<newest release tag> TAG_SHA=<commit of that tag> PUBLISHED=<ISO time of the release>
#   [NOW=<ISO time>] [FORCE=true] [BRANCH_EXISTS=true]  tools/keepassdx_decide.sh
# Prints "go=true|false", "reason=..." and "age_days=N" (lines for $GITHUB_OUTPUT).
set -u
now=${NOW:-$(date -u +%FT%TZ)}
age_days=-1
if [ -n "${PUBLISHED:-}" ] && [ "${PUBLISHED}" != "null" ]; then
  age_days=$(( ( $(date -u -d "$now" +%s) - $(date -u -d "$PUBLISHED" +%s) ) / 86400 ))
fi
go=false
if [ -z "${TAG:-}" ] || [ "${TAG}" = "null" ] || [ -z "${TAG_SHA:-}" ]; then
  reason="no release found"
elif [ "${TAG_SHA}" = "${PIN_SHA:-}" ]; then
  reason="the pin already is ${TAG}"
elif [ -n "${PIN_TAG:-}" ] && [ "$(printf '%s\n%s\n' "${PIN_TAG}" "${TAG}" | sort -V | tail -n 1)" = "${PIN_TAG}" ]; then
  reason="the pin ${PIN_TAG} is not older than ${TAG}"
elif [ "${BRANCH_EXISTS:-}" = "true" ]; then
  reason="a test branch for ${TAG} already exists (delete it to test again)"
elif [ "$age_days" -lt 7 ] && [ "${FORCE:-}" != "true" ]; then
  reason="${TAG} is only ${age_days} days old (waiting 7 days, D48)"
else
  go=true
  reason="${TAG} (${age_days} days old) is newer than the pin ${PIN_TAG:-unknown}"
fi
echo "go=$go"
echo "reason=$reason"
echo "age_days=$age_days"
