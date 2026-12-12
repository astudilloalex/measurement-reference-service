#!/usr/bin/env bash
set -euo pipefail
revision=fbcca024bbd9c61d5fc2dd877355ce1823316638
dir=${API_RESPONSE_CHECKOUT:-.deps/$revision}
if [[ ! -d "$dir" && -z ${API_RESPONSE_CHECKOUT:-} ]]; then
    git init -q "$dir"
    git -C "$dir" fetch -q --depth=1 https://github.com/astudilloalex/java-shared-libraries.git "$revision"
    git -C "$dir" checkout -q --detach FETCH_HEAD
fi
[[ $(git -C "$dir" rev-parse HEAD) == "$revision" && -z $(git -C "$dir" status --porcelain) ]] ||
    { echo 'Expected the clean pinned api-response revision' >&2; exit 1; }
