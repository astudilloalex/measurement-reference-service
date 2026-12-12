#!/usr/bin/env bash
set -euo pipefail
revision=fbcca024bbd9c61d5fc2dd877355ce1823316638
url=https://github.com/astudilloalex/java-shared-libraries.git

verify_checkout() {
    local dir=$1 root head changes
    root=$(git -C "$dir" rev-parse --show-toplevel) || return 1
    head=$(git -C "$dir" rev-parse --verify HEAD) || return 1
    changes=$(git --no-optional-locks -C "$dir" status --porcelain) || return 1
    [[ "$root" -ef "$dir" && "$head" == "$revision" && -z "$changes" && -f "$dir/api-response/settings.gradle.kts" ]] ||
        { echo 'Expected the clean pinned api-response revision' >&2; return 1; }
}

if [[ -n ${API_RESPONSE_CHECKOUT:-} ]]; then
    verify_checkout "$API_RESPONSE_CHECKOUT"
    exit 0
fi

# Serialize the managed cache only. A reader never sees an unverified checkout.
mkdir -p .deps
exec 9<.deps
flock -x 9
dir=.deps/$revision
# The lock also protects the private staging path left behind by SIGKILL.
stage=.deps/.bootstrap-$revision
rm -rf -- "$stage"
if [[ -L "$dir" ]]; then echo "Refusing managed checkout symlink" >&2; exit 1; fi
if git --git-dir="$dir/.git" rev-parse --verify HEAD >/dev/null 2>&1; then
    verify_checkout "$dir"
    exit 0
fi

mkdir -m 700 "$stage"
trap 'rm -rf -- "$stage"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP
git init -q "$stage/checkout"
git -C "$stage/checkout" fetch -q --depth=1 "$url" "$revision"
git -C "$stage/checkout" checkout -q --detach FETCH_HEAD
verify_checkout "$stage/checkout"

# Old versions could leave an unborn repository at the final path.
if [[ -d "$dir" ]]; then mv -T -- "$dir" "$stage/incomplete"; fi
mv -T -- "$stage/checkout" "$dir"
