#!/usr/bin/env bash
# Obtainium release guard (#35).
#
# Everyone who installed through Obtainium follows this repository with default settings:
# Obtainium takes the newest GitHub Release that isn't a prerelease, installs its APK, and
# compares the tag (v0.1.<count>) with the installed versionName. If that release ever has
# another tag format, no APK, or several assets, every install stops updating and has to be
# fixed by hand. So after anything that could publish a release, check that:
#
#   1. the newest non-prerelease release is tagged v0.1.<number>,
#   2. it has exactly one asset, named revolutions-0.1.<number>.apk with the same number,
#   3. GitHub's "latest release" is that same release, and
#   4. no other non-prerelease release has a higher number (versions only go up).
#
# Needs GH_TOKEN (contents: read) and GITHUB_REPOSITORY. Exits non-zero with a ::error::
# annotation when a rule is broken. With no releases at all it passes (a fresh fork).
set -euo pipefail

repo="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is not set}"
fail() { echo "::error title=Obtainium release guard::$*"; exit 1; }

# Releases come newest first. Drafts are invisible to Obtainium; prereleases are skipped by
# default. Two pages is plenty: only the newest non-prerelease and the highest number matter,
# and branch prereleases are pruned to one per branch.
releases=$(for page in 1 2; do
  gh api "repos/$repo/releases?per_page=100&page=$page" \
    --jq '.[] | select(.draft | not) | select(.prerelease | not) | [.tag_name, .created_at, ([.assets[].name] | join(" "))] | @tsv'
done | sort -t$'\t' -k2,2r)

if [ -z "$releases" ]; then
  echo "No published releases yet; nothing to check."
  exit 0
fi

IFS=$'\t' read -r tag created assets <<<"$(head -n1 <<<"$releases")"
echo "Newest release: $tag ($created), assets: ${assets:-none}"

[[ "$tag" =~ ^v0\.1\.([0-9]+)$ ]] || fail "The newest release is tagged '$tag', not v0.1.<number>. Obtainium would offer it as the update. Delete it or mark it as a prerelease."
number="${BASH_REMATCH[1]}"

read -r -a asset_list <<<"$assets"
[ "${#asset_list[@]}" -eq 1 ] || fail "Release $tag has ${#asset_list[@]} assets (${assets:-none}); it must have exactly one, the APK."
[ "${asset_list[0]}" = "revolutions-0.1.$number.apk" ] || fail "Release $tag's asset is '${asset_list[0]}', expected revolutions-0.1.$number.apk."

latest=$(gh api "repos/$repo/releases/latest" --jq .tag_name 2>/dev/null || true)
[ "$latest" = "$tag" ] || fail "GitHub's latest release is '$latest', but the newest non-prerelease is $tag. Mark $tag as the latest release."

highest=$(cut -f1 <<<"$releases" | sed -nE 's/^v0\.1\.([0-9]+)$/\1/p' | sort -n | tail -n1)
[ "$highest" = "$number" ] || fail "Release v0.1.$highest has a higher number than the newest release $tag. Versions must only go up, or Android refuses the update."

echo "OK: $tag is the latest release, with one asset revolutions-0.1.$number.apk."
