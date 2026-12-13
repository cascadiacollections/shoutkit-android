#!/usr/bin/env bash
#
# Runs the Jazzer fuzz tests in fuzzing mode: coverage-guided, one target after another, each
# for a fixed time. A normal test run only replays the committed inputs; this is the run that
# looks for new ones.
#
# A fuzz target is a function annotated @FuzzTest in a *FuzzTest.kt file. Jazzer fuzzes one
# target per JVM, so each gets its own Gradle invocation. Inputs it finds interesting are kept
# in <module>/.cifuzz-corpus (git-ignored) and reused by the next run. A failing input is
# written next to the target's committed inputs, under
# <module>/src/test/resources/.../<Class>Inputs/<target>/, where the normal unit tests replay
# it from then on.
#
# Usage: .github/scripts/fuzz.sh [duration] [filter]
#   duration  time per target, as Jazzer reads it: 30s, 5m, 1h (default 1m)
#   filter    only run targets whose ":module Class.target" contains this text

set -euo pipefail

cd "$(git rev-parse --show-toplevel)"

duration="${1:-1m}"
filter="${2:-}"

if ! [[ "$duration" =~ ^[0-9]+[smh]$ ]]; then
    echo "error: duration must look like 30s, 5m or 1h, got '$duration'" >&2
    exit 2
fi

# ":core:playback IcyMetadataParserFuzzTest.parseTrack", one per line.
targets=$(
    git ls-files --cached --others --exclude-standard -- '*FuzzTest.kt' | sort | while IFS= read -r file; do
        module=":$(echo "${file%%/src/test/*}" | tr '/' ':')"
        class=$(basename "$file" .kt)
        awk -v prefix="$module $class." '
            /@FuzzTest/ { armed = 1; next }
            armed && /fun [A-Za-z0-9_]+\(/ { sub(/.*fun /, ""); sub(/\(.*/, ""); print prefix $0; armed = 0 }
        ' "$file"
    done
)

ran=0
failed=()
while IFS=' ' read -r module target; do
    [ -n "$module" ] || continue
    if [ -n "$filter" ] && [[ "$module $target" != *"$filter"* ]]; then continue; fi
    ran=$((ran + 1))
    echo "==> Fuzzing $module $target for $duration"
    if ! JAZZER_FUZZ=1 JAZZER_MAX_DURATION="$duration" \
        ./gradlew "$module:testDebugUnitTest" --tests "*.$target" --console=plain; then
        failed+=("$module $target")
    fi
done <<< "$targets"

if [ "$ran" -eq 0 ]; then
    echo "error: no fuzz target matches '$filter'" >&2
    exit 2
fi

echo ""
if [ "${#failed[@]}" -gt 0 ]; then
    echo "${#failed[@]} of $ran fuzz target(s) failed:" >&2
    printf '  %s\n' "${failed[@]}" >&2
    echo "Failing inputs, if any were saved (commit them with the fix):" >&2
    git ls-files --others --exclude-standard -- '*FuzzTestInputs/*' | sed 's/^/  /' >&2
    exit 1
fi
echo "Fuzzed $ran target(s) for $duration each without a finding."
