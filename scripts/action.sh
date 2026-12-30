#!/usr/bin/env bash
# HEAD must be the merge commit that GitHub builds for the pull request, and the base is its first parent. The base branch as it is now
# is no base: in a stack it may have been rewritten since, and the report would then include other pull requests.
set -euo pipefail

# In a container job, git refuses a checkout that another user owns, and actions/checkout trusts it only for its own commands.
GIT_CONFIG_VALUE_0="$(pwd -P)"
export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=safe.directory GIT_CONFIG_VALUE_0

read -r _ base head <<< "$(git rev-list --parents --max-count=1 HEAD)"
if [ "$GITHUB_EVENT_NAME" != pull_request ] || [ "$head" != "$PULL_REQUEST_HEAD" ]; then
  echo "::error::Wiremap needs the merge commit of a pull request and its parents: run it on: pull_request, after actions/checkout with its default ref and fetch-depth: 2"
  exit 1
fi

wiremap="$GITHUB_ACTION_PATH/bin/wiremap"
title="### Architecture change"
marker="<!-- wiremap -->"

folders=()
while IFS= read -r -d '' model; do
  folder="${model%/wiremap/model.txt}"
  [ "$folder" != "$model" ] || folder=.
  git --literal-pathspecs diff --quiet "$base" HEAD -- "$folder" || folders+=("$folder")
done < <(git ls-files -z -- ':(glob)**/wiremap/model.txt')

failed=0
report=""
if [ "${#folders[@]}" -eq 0 ]; then
  echo "The pull request changes no folder with a Wiremap model."
else
  # Paths and snippets come from the pull request, and the runner would run a workflow command in them. It reads stdout and stderr
  # separately, so both go to one stream for all of the output to be between the two tokens.
  exec 2>&1
  token="wiremap-$RANDOM$RANDOM$RANDOM$RANDOM"
  echo "::stop-commands::$token"
  for folder in "${folders[@]}"; do
    echo "wiremap check --root $folder"
    "$wiremap" check --root "$folder" || failed=1
    change="$("$wiremap" report --base "$base" --link --root "$folder")" ||
      change="$title"$'\n\n'"The change can't be reported: see the job's log."
    if [[ "$change" != "$title"$'\n\nNo architecture change'* ]]; then
      place=""
      if [ "$folder" != . ]; then
        place=" in \`$folder\`"
      elif [ "${#folders[@]}" -gt 1 ]; then
        place=" in the repository root"
      fi
      report+="$title$place${change#"$title"}"$'\n\n'
    fi
  done
  echo "::$token::"
fi

printf '%s' "$report" >> "$GITHUB_STEP_SUMMARY"

comment() {
  local api="repos/$GITHUB_REPOSITORY" head earlier body
  head="$(gh api "$api/pulls/$PULL_REQUEST" --jq .head.sha)" || return 1
  if [ "$head" != "$PULL_REQUEST_HEAD" ]; then
    echo "The pull request has a newer commit, whose run comments on it."
    return 0
  fi
  earlier="$(gh api "$api/issues/$PULL_REQUEST/comments?per_page=100" --paginate \
    --jq ".[] | select(.user.login == \"github-actions[bot]\" and (.body | startswith(\"$marker\"))) | .id")" || return 1
  body="$marker"$'\n'"${report:-"$title"$'\n\nNo architecture change.'}"
  # GitHub refuses a longer comment.
  if [ "${#body}" -gt 65536 ]; then
    body="$marker"$'\n'"$title"$'\n\n'"The report is too long for a comment: it is in the [job summary]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID)."
  fi
  if [ -n "$earlier" ]; then
    printf '%s' "$body" | gh api "$api/issues/comments/${earlier%%$'\n'*}" --silent --method PATCH -F body=@-
  elif [ -n "$report" ]; then
    printf '%s' "$body" | gh api "$api/issues/$PULL_REQUEST/comments" --silent --method POST -F body=@-
  fi
}

comment || echo "::warning::Wiremap could not comment on the pull request, which needs the permission pull-requests: write. The report, if there is one, is in the job summary."

exit "$failed"
