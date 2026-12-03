#!/usr/bin/env bash
# release.sh: cut a reins release end to end. See RELEASING.md.
#
#   scripts/release.sh X.Y.Z [--dry-run] [--notes FILE] [--reviewed NOTE]
#                            [--skip-review] [--accept-review REASON]
#                            [--skip-checks] [--no-live] [--from STEP]
#
# Run it from a worktree on a branch (never from the live checkout), clean,
# whose HEAD fast-forwards origin/master and github/master. Steps, in order:
#   review   a fresh Claude session, read-only, reviews everything since the
#            previous tag; a block verdict or a blocker finding stops the
#            release (see "The release review" below)
#   checks   scripts/check-all.sh (--skip-checks skips it, loudly)
#   bump     reins.versionCode +1, reins.versionName and CLIENT_VERSION, and
#            the commit `release: reins vX.Y.Z` (the Doom lint refuses a
#            summary that starts with the version)
#   push     master to origin, then the live checkout fast-forwarded to it
#            (refused if dirty or not a fast-forward), then master to github
#   tag      vX.Y.Z at the release commit, pushed to origin and github
#   build    the signed release APKs and the AppImage, checked: versionCode,
#            versionName, and the APK's signature
#   publish  gh release create on nisfeb/reins with the three assets
#   state    scripts/fleet-state.sh, the state of the world after it, for
#            every machine of the fleet registry that is not retired
# Every step checks whether it is already done and says so, so a run that
# stopped midway is resumed by running it again, or with --from STEP.
#
# Review gate: when desk/sur, desk/mar (the marks other ships read), the
# desk's state version (the newest state-N in desk/app/reins.hoon) or any
# protocol number changed since the previous tag, the release is refused
# unless --reviewed NOTE names the review of that change (a lattice wiki
# page, say). NOTE is recorded in the release notes.
#
# The release review: the Claude CLI bundled with the harness (this
# checkout's harness/node_modules, else the live checkout's) is run with
# only Read, Grep, Glob and git diff, log and show, for at most 20 minutes,
# and must answer with a verdict and findings as JSON. The findings go to
# ~/reins-release/vX.Y.Z-review.md and a "Reviewed: N findings ..." line
# goes into the release notes. A block verdict or any blocker stops the
# release unless --accept-review REASON is given; REASON is recorded in both
# places. A timeout, a failed CLI or an answer without the JSON is "the
# review could not run", which also stops the release. A rerun on the same
# commit uses the review it has (delete vX.Y.Z-review.json to review
# again). It is separate from the review gate above, which records a
# person's or a cross-component review of a protocol change.
#   REINS_REVIEW_MODEL    the reviewer's model (default: the CLI's)
#   REINS_REVIEW_TIMEOUT  seconds the reviewer gets (default 1200)
#   REINS_REVIEW_CMD      a command line run instead of the bundled CLI: the
#                         prompt on stdin, the CLI's JSON on stdout (tests)
#
#   --notes FILE   the release notes (needed for publish)
#   --skip-review  skip the review step, loudly
#   --accept-review REASON  release over a blocking review, for REASON
#   --no-live      pass --no-live to check-all.sh (no fleet suites)
#   --dry-run      check everything and print each step; change nothing
#                  (it does fetch both remotes, which only updates
#                  remote-tracking refs)
set -euo pipefail
source "$(dirname "$0")/lib/ops.sh"
cd "$REPO"

STEPS=(review checks bump push tag build publish state)
version='' notes='' reviewed='' skipchecks='' skipreview='' acceptreview='' nolive='' from=review
while (($#)); do
  case $1 in
    --dry-run) DRY=1 ;;
    --notes) notes=${2:?--notes needs a file}; shift ;;
    --reviewed) reviewed=${2:?--reviewed needs a note}; shift ;;
    --skip-checks) skipchecks=1 ;;
    --skip-review) skipreview=1 ;;
    --accept-review) acceptreview=${2:?--accept-review needs a reason}; shift ;;
    --no-live) nolive=1 ;;
    --from) from=${2:?--from needs a step}; shift ;;
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    -*) die "unknown option $1" ;;
    *) [[ -z "$version" ]] || die "one version only"; version=$1 ;;
  esac
  shift
done
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "usage: release.sh X.Y.Z [options] (see --help)"
[[ " ${STEPS[*]} " == *" $from "* ]] || die "--from is one of: ${STEPS[*]}"
tag=v$version
if [[ -n "$notes" ]]; then [[ -f "$notes" ]] || die "no notes file $notes"; notes=$(cd "$(dirname "$notes")" && pwd)/$(basename "$notes"); fi
runs() { # STEP: exit 0 when STEP is at or after --from
  local s seen=''
  for s in "${STEPS[@]}"; do [[ $s == "$from" ]] && seen=1; [[ $s == "$1" ]] && { [[ -n "$seen" ]]; return; }; done
  return 1
}
declare -a DONE=()
done_step() { DONE+=("$(printf '%-8s %s' "$1" "$2")"); }

# ---- github as nisfeb, the token never on argv or in output ----------------
GHTOK=''
gh_token() {
  [[ -n "$GHTOK" ]] && return 0
  GHTOK=$(gh auth token -u nisfeb 2>/dev/null) || die "no gh token for the nisfeb account (gh auth login, as nisfeb)"
  [[ -n "$GHTOK" ]] || die "no gh token for the nisfeb account"
}
ghn() { gh_token; GH_TOKEN=$GHTOK gh "$@"; }
# shellcheck disable=SC2016
GH_HELPER='!f() { echo username=x-access-token; echo "password=$GH_TOKEN"; }; f'
git_gh() { gh_token; GH_TOKEN=$GHTOK git -c credential.helper= -c credential.helper="$GH_HELPER" "$@"; }

# ---- preflight ---------------------------------------------------------------
hr "preflight $tag"
[[ "$(git rev-parse --show-toplevel)" != "$(cd "$LIVE" && pwd -P)" ]] ||
  die "this is the live checkout ($LIVE); release from a worktree on a branch"
branch=$(git symbolic-ref -q --short HEAD) || die "HEAD is detached; release from a branch"
[[ -z "$(git status --porcelain)" ]] || die "the worktree is not clean (git status)"
say "  branch $branch at $(git rev-parse --short HEAD)"
git fetch -q origin 2>/dev/null || die "git fetch origin failed"
git_gh fetch -q github 2>/dev/null || die "git fetch github failed (as nisfeb)"
git fetch -q origin 'refs/tags/*:refs/tags/*' 2>/dev/null || true
for r in origin github; do
  git merge-base --is-ancestor "$r/master" HEAD || die "HEAD does not fast-forward $r/master; rebase onto it first"
done
say "  fast-forwards origin/master ($(git rev-parse --short origin/master)) and github/master ($(git rev-parse --short github/master))"
[[ -z "$(git -C "$LIVE" status --porcelain)" ]] || die "the live checkout $LIVE is not clean; it must stay clean (fix it by hand)"
[[ "$(git -C "$LIVE" symbolic-ref -q --short HEAD)" == master ]] || die "the live checkout is not on master"
git merge-base --is-ancestor "$(git -C "$LIVE" rev-parse master)" origin/master ||
  die "the live checkout's master is ahead of origin/master; it must never be"
git merge-base --is-ancestor "$(git -C "$LIVE" rev-parse master)" HEAD ||
  die "HEAD does not fast-forward the live checkout's master"
[[ -d "$LIVE/harness/node_modules" && ! -L "$LIVE/harness/node_modules" ]] ||
  die "$LIVE/harness/node_modules is not a real directory"
pd=$(proto_desk) ph=$(proto_harness) pc=$(proto_client)
[[ "$pd" == "$ph" && "$ph" == "$pc" ]] || die "protocol numbers disagree: desk $pd, harness $ph, client $pc"
say "  protocol $pd everywhere; live checkout clean at $(git -C "$LIVE" rev-parse --short master)"
say "  fleet ($FLEET_SOURCE): $(fleet_machines | tr '\n' ' ' | sed 's/ $//')"

# the previous release: the newest v* tag behind HEAD that is not this one
prev=$(git tag -l 'v[0-9]*' --sort=-v:refname --merged HEAD | grep -vx "$tag" | head -1 || true)
[[ -n "$prev" ]] || die "no previous v* tag behind HEAD"
reasons=()
sm=$(git diff --name-only "$prev" HEAD -- desk/sur desk/mar | tr '\n' ' ' | sed 's/ $//')
[[ -z "$sm" ]] || reasons+=("desk/sur or desk/mar changed: $sm")
sp=$(git show "$prev:desk/app/reins.hoon" | grep -oE '^\+\$  state-[0-9]+' | grep -oE '[0-9]+$' | sort -n | tail -1)
sn=$(src_state_version)
[[ "$sp" == "$sn" ]] || reasons+=("desk state version $sp -> $sn")
for f in desk/lib/reins.hoon harness/src/version.ts "$VERSION_KT"; do
  a=$(git show "$prev:$f" | grep -E '^\+\+  protocol |^export const PROTOCOL |^const val CLIENT_PROTOCOL ' || true)
  b=$(grep -E '^\+\+  protocol |^export const PROTOCOL |^const val CLIENT_PROTOCOL ' "$f" || true)
  [[ "$a" == "$b" ]] || reasons+=("protocol changed in $f")
done
if ((${#reasons[@]})); then
  say "  review gate (since $prev):"; printf '    %s\n' "${reasons[@]}"
  [[ -n "$reviewed" ]] || die "this release changes cross-ship surface; review it, then pass --reviewed NOTE (the review report's name)"
  say "  reviewed: $reviewed"
else
  say "  review gate: no cross-ship change since $prev"
fi
if runs publish && [[ -z "$notes" ]]; then
  if ghn release view "$tag" -R nisfeb/reins >/dev/null 2>&1; then :
  elif [[ -n "$DRY" ]]; then warn "no --notes FILE: a real run refuses here (publish needs it)"
  else die "publish needs --notes FILE"; fi
fi
if runs build; then
  [[ -x "${JAVA_HOME:=$HOME/jdk-install/jdk-25}/bin/java" ]] || die "no JDK at $JAVA_HOME"
  [[ -f "${RELEASE_KEYSTORE_PROPS:=$HOME/.config/reins/keystore.properties}" ]] ||
    die "no keystore properties at $RELEASE_KEYSTORE_PROPS; the APK would be unsigned"
  export JAVA_HOME RELEASE_KEYSTORE_PROPS ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
  # apksigner runs `java` from PATH, not JAVA_HOME (v0.2.59 died here)
  export PATH="$JAVA_HOME/bin:$PATH"
  AAPT2=$(find "$ANDROID_HOME"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
  APKSIGNER=$(find "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)
  [[ -x "$AAPT2" ]] || die "no aapt2 under $ANDROID_HOME/build-tools"
  [[ -x "$APKSIGNER" ]] || warn "no apksigner under $ANDROID_HOME/build-tools; the signature is checked with aapt2's fallback only"
fi
[[ -n "$DRY" ]] && say "  dry run: nothing below changes anything"

# ---- review -------------------------------------------------------------------
if runs review; then
  hr "review $prev..$(git rev-parse --short HEAD)"
  release_review "$tag" "$prev" "$skipreview" "$acceptreview"
  done_step review "$REVIEW_STATUS"
fi

# ---- checks -------------------------------------------------------------------
if runs checks; then
  hr "checks"
  if [[ -n "$skipchecks" ]]; then
    say "  !!!!!!!! --skip-checks: THE TEST SUITES WERE NOT RUN FOR THIS RELEASE !!!!!!!!"
    done_step checks "SKIPPED (--skip-checks)"
  elif [[ -n "$DRY" ]]; then
    say "  [dry-run] would run: scripts/check-all.sh${nolive:+ --no-live}"
    done_step checks "would run"
  else
    scripts/check-all.sh ${nolive:+--no-live} || die "check-all failed; fix it, or (knowingly) rerun with --skip-checks"
    done_step checks passed
  fi
fi

# ---- bump -------------------------------------------------------------------------
if runs bump; then
  hr "bump"
  if [[ "$(version_name)" == "$version" && "$(git log -1 --format=%s)" == "release: reins $tag" ]]; then
    say "  already bumped: HEAD is release: reins $tag"
    done_step bump "already done"
  else
    [[ "$(version_name)" != "$version" ]] || die "versionName is already $version but HEAD is not the release commit; fix by hand"
    git tag -l "$tag" | grep -q . && die "tag $tag already exists"
    code=$(version_code); next=$((code + 1))
    if [[ -n "$DRY" ]]; then
      say "  [dry-run] would set reins.versionCode $code -> $next, reins.versionName $(version_name) -> $version, CLIENT_VERSION -> \"$version\""
      say "  [dry-run] would commit: release: reins $tag"
      done_step bump "would bump to $version ($next)"
    else
      sed -i -E "s/^reins\.versionCode=.*/reins.versionCode=$next/; s/^reins\.versionName=.*/reins.versionName=$version/" client/gradle.properties
      sed -i -E "s/^const val CLIENT_VERSION = \".*\"/const val CLIENT_VERSION = \"$version\"/" "$VERSION_KT"
      [[ "$(version_name)" == "$version" && "$(version_code)" == "$next" ]] || die "the gradle.properties edit did not take"
      grep -q "^const val CLIENT_VERSION = \"$version\"" "$VERSION_KT" || die "the Version.kt edit did not take"
      git commit -q -m "release: reins $tag" -- client/gradle.properties "$VERSION_KT"
      say "  -> committed release: reins $tag ($(git rev-parse --short HEAD)), versionCode $next"
      done_step bump "versionCode $next, $(git rev-parse --short HEAD)"
    fi
  fi
fi
sha=$(git rev-parse HEAD)
sha_note=$(git rev-parse --short HEAD)
if [[ -n "$DRY" && "$(git log -1 --format=%s)" != "release: reins $tag" ]] && runs bump; then
  # a dry run makes no release commit: name it in what would be done
  sha=RELEASE_COMMIT sha_note="(the release commit bump would make)"
fi
would() { [[ -n "$DRY" ]] && printf 'would: %s' "$1" || printf '%s' "$1"; }

# ---- push --------------------------------------------------------------------------
if runs push; then
  hr "push master $sha_note"
  [[ -n "$DRY" || "$(git log -1 --format=%s)" == "release: reins $tag" ]] || die "HEAD is not the release commit; run from bump"
  if [[ "$(git ls-remote origin refs/heads/master 2>/dev/null | cut -f1)" == "$sha" ]]; then say "  origin already has it"
  else act "push master to origin" git push -q origin "$sha:refs/heads/master"; fi
  livem=$(git -C "$LIVE" rev-parse master)
  if [[ "$livem" == "$sha" ]]; then say "  the live checkout is already at it"
  else
    [[ -z "$(git -C "$LIVE" status --porcelain)" ]] || die "the live checkout became dirty; not touching it"
    [[ "$sha" == RELEASE_COMMIT ]] || git merge-base --is-ancestor "$livem" "$sha" ||
      die "the live checkout's master does not fast-forward to the release"
    act "fast-forward the live checkout ($LIVE) to the release" git -C "$LIVE" merge -q --ff-only "$sha"
    if [[ -z "$DRY" ]]; then
      [[ -d "$LIVE/harness/node_modules" && ! -L "$LIVE/harness/node_modules" ]] || warn "$LIVE/harness/node_modules is no longer a real directory"
      [[ -z "$(git -C "$LIVE" status --porcelain)" ]] || warn "the live checkout is dirty after the fast-forward"
    fi
  fi
  if [[ "$(git_gh ls-remote github refs/heads/master 2>/dev/null | cut -f1)" == "$sha" ]]; then say "  github already has it"
  else act "push master to github (as nisfeb)" git_gh push -q github "$sha:refs/heads/master"; fi
  done_step push "$(would "master at origin, live checkout, github")"
fi

# ---- tag -----------------------------------------------------------------------------
if runs tag; then
  hr "tag $tag"
  if t=$(git rev-parse -q --verify "refs/tags/$tag^{commit}"); then
    [[ "$t" == "$sha" ]] || [[ -n "$DRY" ]] || die "tag $tag exists at ${t:0:7}, not the release commit ${sha:0:7}"
    say "  $tag exists at the release commit"
  else act "tag $tag" git tag "$tag" "$sha"; fi
  for r in origin github; do
    g=git; [[ $r == github ]] && g=git_gh
    if [[ -n "$($g ls-remote "$r" "refs/tags/$tag" 2>/dev/null)" ]]; then say "  $r has $tag"
    else act "push $tag to $r" "$g" push -q "$r" "refs/tags/$tag"; fi
  done
  done_step tag "$(would "$tag on origin and github")"
fi

# ---- build ---------------------------------------------------------------------------------
dist=$REPO/client/dist/release-$version
assets=("reins-$version-arm64-v8a.apk" "reins-$version-universal.apk" "reins-$version-x86_64.AppImage")
# the release signing certificate's SHA-256; every release must carry it
RELEASE_CERT=180f9939063d71d2fd7281c8e63819c45180470388783d4c905a998c5330c5ca
check_apk() { # APK: versionCode, versionName and signature
  local apk=$1 badge vc vn
  # sed reads all of it: head would close the pipe early, aapt2 would die
  # of SIGPIPE, and pipefail would end the release (exit 141)
  badge=$("$AAPT2" dump badging "$apk" 2>/dev/null | sed -n 1p)
  vc=$(sed -nE "s/.*versionCode='([0-9]+)'.*/\1/p" <<<"$badge")
  vn=$(sed -nE "s/.*versionName='([^']+)'.*/\1/p" <<<"$badge")
  [[ "$vc" == "$(version_code)" && "$vn" == "$version" ]] ||
    die "$(basename "$apk"): versionCode $vc versionName $vn, expected $(version_code) $version"
  if [[ -x "${APKSIGNER:-}" ]]; then
    local certs
    certs=$("$APKSIGNER" verify --print-certs "$apk" 2>&1) ||
      die "$(basename "$apk") failed apksigner verify: $(sed -n 1p <<<"$certs")"
    # signed, and by the release key: a debug or wrong key would also verify
    grep -F "certificate SHA-256 digest: $RELEASE_CERT" <<<"$certs" >/dev/null ||
      die "$(basename "$apk") is not signed with the release key ($RELEASE_CERT)"
  else
    unzip -l "$apk" | grep -E 'META-INF/.*\.(RSA|EC|DSA)$' >/dev/null || die "$(basename "$apk") carries no signature block"
  fi
  say "     $(basename "$apk"): versionCode $vc, versionName $vn, signed"
}
if runs build; then
  hr "build"
  if [[ -z "$DRY" ]]; then
    [[ "$(git rev-parse HEAD)" == "$sha" && -z "$(git status --porcelain)" ]] || die "build from the clean release commit"
  fi
  have=1; for a in "${assets[@]}"; do [[ -s "$dist/$a" ]] || have=''; done
  if [[ -n "$have" ]]; then
    say "  the assets are built already in $dist"
    [[ -n "$DRY" ]] || check_apk "$dist/${assets[0]}"; [[ -n "$DRY" ]] || check_apk "$dist/${assets[1]}"
    done_step build "already built"
  else
    [[ -f client/local.properties ]] || act "copy client/local.properties from the main checkout" command cp "$LIVE/client/local.properties" client/local.properties
    act "build the release APKs (signed with $RELEASE_KEYSTORE_PROPS)" bash -c "cd client && ./gradlew --console=plain :androidApp:assembleRelease"
    act "build the AppImage" bash -c "cd client && scripts/build-appimage.sh"
    out=client/androidApp/build/outputs/apk/release
    if [[ -n "$DRY" ]]; then
      say "  [dry-run] would copy $out/androidApp-{arm64-v8a,universal}-release.apk and client/dist/reins-x86_64.AppImage to $dist/ as ${assets[*]}"
      say "  [dry-run] would check each APK with aapt2 dump badging (versionCode as bumped, versionName $version) and apksigner verify"
      done_step build "would build"
    else
      mkdir -p "$dist"
      command cp "$out/androidApp-arm64-v8a-release.apk" "$dist/${assets[0]}"
      command cp "$out/androidApp-universal-release.apk" "$dist/${assets[1]}"
      command cp client/dist/reins-x86_64.AppImage "$dist/${assets[2]}"
      check_apk "$dist/${assets[0]}"; check_apk "$dist/${assets[1]}"
      [[ "$(find "$dist/${assets[2]}" -newer client/gradle.properties)" ]] || warn "the AppImage is older than the version bump"
      done_step build "in $dist"
    fi
  fi
fi

# ---- publish ----------------------------------------------------------------------------------
if runs publish; then
  hr "publish $tag on nisfeb/reins"
  if ghn release view "$tag" -R nisfeb/reins >/dev/null 2>&1; then
    missing=()
    for a in "${assets[@]}"; do
      ghn release view "$tag" -R nisfeb/reins --json assets -q '.assets[].name' | grep -x "$a" >/dev/null || missing+=("$a")
    done
    if ((${#missing[@]})); then
      act "upload the missing assets: ${missing[*]}" ghn release upload "$tag" -R nisfeb/reins "${missing[@]/#/$dist/}"
    else say "  the release exists with all three assets"; fi
    done_step publish "already published"
  else
    body=$(mktemp); cleanup_add "command rm -f '$body'"
    if [[ -n "$notes" ]]; then cat "$notes" >"$body"; fi
    if [[ -n "$reviewed" ]] && ! grep -qF "$reviewed" "$body"; then
      printf '\nReviewed: %s (%s).\n' "$reviewed" "${reasons[*]}" >>"$body"
    fi
    rline=$(review_line "$tag")
    if [[ -n "$rline" ]]; then printf '\n%s\n' "$rline" >>"$body"
    elif [[ -n "$DRY" ]] && runs review; then printf '\nReviewed: (the line the review step would record%s)\n' "${skipreview:+: skipped}" >>"$body"
    else warn "no review record for $tag in $(review_dir): the notes carry no Reviewed line"; fi
    act "create the release with ${assets[*]}" ghn release create "$tag" -R nisfeb/reins --verify-tag \
      --title "$tag" --notes-file "$body" "${assets[@]/#/$dist/}"
    [[ -z "$DRY" ]] || { say "  [dry-run] the notes would be:"; sed 's/^/    | /' "$body"; }
    done_step publish "$([[ -n "$DRY" ]] && echo would publish || echo published)"
  fi
fi

# ---- summary and the state of the world -------------------------------------------------------------
hr "summary"
for d in "${DONE[@]}"; do say "  $d"; done
if runs state; then
  hr "fleet state"
  say "  (the harnesses take the release with Update all; a desk change needs scripts/deploy-desk.sh)"
  scripts/fleet-state.sh || say "  fleet-state: something is stale (above); expected until the harnesses update and the desk is deployed"
fi
