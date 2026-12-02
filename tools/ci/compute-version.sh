#!/usr/bin/env bash
# Compute the Palette IVI build version shared by every CI artifact.
#
# Mirrors sima-neat/core tools/compute_version.sh, plus a build timestamp:
#   tag build:    the tag, with a leading "v" stripped     (v0.3.1 -> 0.3.1)
#   branch build: <base>+<branch>.<hash12>.<YYYYMMDDHHMMSS>
#                 (0.1.0+feat-neatride-server-startup.04c64d2a1b3c.20261201081649)
#
# <base> comes from the repository VERSION file. The branch is lowercased and
# reduced to [a-z0-9.-], collapsing adjacent separators; the timestamp is UTC.
# The branch form is a valid
# PEP 440 local version, so the backend wheel and the APK carry the same string.
#
# Optional overrides: VERSION_SHA (commit to name, e.g. a PR head),
# VERSION_BRANCH, BUILD_TIME (YYYYMMDDHHMMSS). Prints key=value lines and
# appends them to $GITHUB_OUTPUT when it is set.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
base="$(tr -d '[:space:]' < "${ROOT_DIR}/VERSION")"
if [[ -z "${base}" ]]; then
  echo "VERSION file is empty" >&2
  exit 1
fi

build_time="${BUILD_TIME:-$(date -u +%Y%m%d%H%M%S)}"
sha="${VERSION_SHA:-${GITHUB_SHA:-$(git -C "${ROOT_DIR}" rev-parse HEAD)}}"
hash="${sha:0:12}"

if [[ "${GITHUB_REF_TYPE:-}" == "tag" && -n "${GITHUB_REF_NAME:-}" ]]; then
  kind="tag"
  version="${GITHUB_REF_NAME}"
  [[ "${version}" =~ ^v[0-9] ]] && version="${version#v}"
  version="$(printf '%s' "${version}" | sed -E 's#[^A-Za-z0-9.+-]+#-#g')"
else
  kind="branch"
  branch="${VERSION_BRANCH:-${GITHUB_HEAD_REF:-${GITHUB_REF_NAME:-}}}"
  if [[ -z "${branch}" ]]; then
    branch="$(git -C "${ROOT_DIR}" rev-parse --abbrev-ref HEAD 2>/dev/null || true)"
  fi
  branch="$(
    printf '%s' "${branch}" \
      | tr '[:upper:]' '[:lower:]' \
      | sed -E 's#[^a-z0-9.-]+#-#g; s#[-.]{2,}#-#g; s#^[-.]+##; s#[-.]+$##'
  )"
  [[ -z "${branch}" || "${branch}" == "head" ]] && branch="detached"
  version="${base}+${branch}.${hash}.${build_time}"
fi

{
  echo "version=${version}"
  echo "kind=${kind}"
  echo "base=${base}"
  echo "sha=${sha}"
  echo "build_time=${build_time}"
} | tee -a "${GITHUB_OUTPUT:-/dev/null}"
