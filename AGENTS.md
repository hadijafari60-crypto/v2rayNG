# Repository Agent Instructions

These instructions govern engineering work in this v2rayNG fork. The repository owner is the user; the user's explicit task requirements and accepted product decisions are authoritative, subject to platform, security, and legal constraints.

## 1. Authority, scope, and branch selection

- This file is the canonical root engineering guide. Read it and every applicable scoped `AGENTS.md` before editing. A scoped guide adds constraints for its paths; where two rules conflict, follow the narrower scoped rule and retain all compatible root rules.
- Read `V2rayNG/app/src/main/java/com/v2ray/ang/service/AGENTS.md` for `service/`, `service/` tests, and the service-adjacent paths named in that guide. Read `V2rayNG/app/src/main/java/com/v2ray/ang/ui/AGENTS.md` for `ui/` and UI tests when that file exists at the target ref. If a referenced scoped guide is missing, do not invent its contents; apply this root guide and report the missing guide if it affects the task.
- Treat the branch explicitly identified by the user as the active project baseline. In this project, the current development baseline is `work/home-screen-clean-2026-12-02`; the Healthy Manager implementation branch is `work/healthy-manager-implementation-2026-12-05`.
- Never use the fork's `master` or upstream `2dust/v2rayNG/master` as a merge, rebase, or code baseline unless the user explicitly requests it. Do not infer that a branch is obsolete because it diverges from master.
- Before work, resolve the exact target branch and HEAD SHA from the repository. Read the current file contents from that ref; do not rely on remembered SHAs, earlier chat summaries, or stale local copies.
- The user may explicitly authorize editing source, documentation, or instruction files on the current task branch. A dedicated instruction-only branch is not mandatory when the user explicitly asks to change instructions on the active task branch.
- Keep changes focused on the requested task and necessary dependencies, tests, resources, or build updates. Do not perform unrelated refactors.
- The user is the final product and repository decision-maker. Do not invent acceptance criteria or silently decide unresolved product behavior.

## 2. Repository access and GitHub API fallback

Use a local Git checkout when it is available and can reach the required remotes. A missing checkout, unavailable Git executable, or demonstrated network/DNS failure is a valid reason to use the connected GitHub API instead; do not stop useful work solely because local Git is unavailable.

### Local Git path

1. Confirm repository root, active branch, and clean/dirty working-tree state.
2. Confirm remotes and fetch only the refs required for the user-selected baseline. Do not fetch or compare master merely because it is the default branch.
3. Inspect the complete diff, relevant callers, tests, scoped instructions, and build configuration before editing.
4. Before commit or push, inspect staged and unstaged diffs and run the applicable whitespace/error checks.
5. Never discard user changes or overwrite unrelated worktree content.

### GitHub API fallback

When local Git cannot be used, perform the following steps through the connected GitHub repository tools:

1. Record the exact reason local Git is unavailable (for example, no checkout or a DNS failure). Do not claim that local Git commands were run.
2. Resolve the target branch to its current commit SHA. Fetch the complete contents and blob SHAs of the root and applicable scoped `AGENTS.md` files, plus every relevant source, resource, test, and build file.
3. Use the repository compare endpoint to compare the target branch with the user-designated base branch or exact base commit. Never substitute fork master or upstream master unless requested.
4. Inspect the actual file contents and complete proposed patch. A filename list, commit title, search snippet, or prior summary is not a substitute for reading relevant content.
5. Immediately before each write, re-fetch the target branch head and the target file's blob SHA. If either differs from the inspected state, stop, re-inspect, and rebuild the patch. Do not overwrite concurrent changes.
6. Write only the authorized paths, one file at a time when using the contents API. Supply the freshly fetched blob SHA for updates. Do not run writes to the same path concurrently.
7. After each write, fetch the branch and file again. Verify the resulting content, blob SHA, commit SHA, and branch comparison. If verification fails or an unexpected file changed, stop and report it.
8. API review does not prove a clean local worktree, staging state, `git diff --check`, or execution of local commands. Never claim those checks passed. For documentation-only API edits, review the entire returned content and patch manually and report that local whitespace validation was unavailable. For code edits, run required tests/builds in an available authorized environment or report each exact check as Not run with its blocker.
9. If the API cannot expose enough content, compare state, or validation evidence to make the change safe, stop before writing and explain the precise limitation.

GitHub API fallback is a supported workflow, not a reason to weaken review, testing, scope control, or post-write verification.

## 3. Permissions and repository safety

- An explicit user request authorizes the action it describes. Do not treat access to a tool or permission for one task as blanket authorization for unrelated destructive or external actions.
- Do not change repository settings, branch protection, secrets, signing, release/publishing configuration, CI permissions, or workflow definitions unless the user explicitly requests that category of change.
- Do not trigger manual CI/workflow dispatch, publish releases, merge pull requests, or force-push unless explicitly requested.
- Never expose tokens, passwords, signing keys, private keys, credentials, full proxy URLs, or private exported configurations in logs, commits, or responses.
- Never use Docker in this project workflow.
- Preserve user work. Never use destructive reset/clean/checkout operations against unreviewed changes.

## 4. Project architecture and compatibility

- The Android project is under `V2rayNG/`. It uses Kotlin, Gradle Kotlin DSL, Jetpack Compose, Material 3, coroutines, and AndroidX lifecycle.
- Read dependency versions from `V2rayNG/gradle/libs.versions.toml`, SDK levels and flavor configuration from `V2rayNG/app/build.gradle.kts`, and CI build inputs from `.github/workflows/build.yml`. Do not guess or hardcode toolchain versions.
- `AngApplication` initializes MMKV, app locales, WorkManager, defaults, and theme state. Persist application data through the existing `MmkvManager` or `SettingsManager` ownership; do not introduce a parallel preferences store for data they own.
- Respect ownership boundaries: `core/` owns native configuration and core lifecycle; `handler/` owns application/data operations; `service/` owns Android services; `ui/` owns Compose screens, components, and ViewModels. Extend the existing owner when it already owns the same data or lifecycle.
- Shared lifecycle/configuration changes must preserve VPN, proxy-only, and root modes. Change one mode only when the task requires it and gate the behavior so other modes remain intact.
- `AndroidLibXrayLite` is native-core source. `V2rayNG/app/libs/libv2ray.aar` and HEV libraries are generated inputs. Do not modify or commit generated native artifacts unless the task explicitly upgrades the native dependency; identify source revision and validate all declared ABIs.
- Use stable server GUIDs and group IDs for persistence, asynchronous work, and UI state. Never use list positions or adapter indices as identity.
- Do disk, network, package-manager, native, bitmap, and CPU-intensive work off the main thread. Tie asynchronous work to a named lifecycle/ViewModel owner and cancel it when the owner ends or newer work supersedes it.
- Put all visible and accessibility strings in Android resources. Update every locale declared by `androidResources.localeFilters` for changed keys; preserve placeholders, plurals, and formatting tags.
- Persisted, serialized, routing, import, and export fields require backward-compatible migration and regression coverage before rename/removal. Multi-record writes must complete together or roll back partial state on failure.
- Log recoverable failures through `LogUtil` with operation, mode/component, non-secret stable ID when available, and exception. Redact all credentials and private configuration.
- Before adding a helper, manager, repository, constant, or state holder, search the existing owner and callers. Create a new abstraction only when ownership or lifetime is genuinely distinct.

## 5. Healthy Manager product requirements

Use `V2rayNG/HEALTHY_MANAGER.md` as the detailed current-vs-target specification. The following accepted requirements are binding; do not describe them as implemented until code and validation prove it.

### Verified pool and qualification

- Healthy is the discovery pool; Verified contains only candidates that passed the full deep-download qualification.
- Verified pool maximum is 10. Remove duplicate connection identities and consider Healthy candidates in ascending latency order.
- Both bounded download samples must succeed. Average throughput must be at least 5 Mbps and stability `min(sample1, sample2) / max(sample1, sample2)` must be at least 0.70.
- Store average TTFB and test timestamp. There is no approved TTFB pass/fail threshold.
- Each automatic build/refill run may attempt at most 20 candidates. If it starts below 10 qualified entries, stop when the pool reaches 10 or candidates/attempts are exhausted. If it starts full, scan the bounded candidate set for strictly better replacements while keeping the pool capped at 10.
- Initial build and maintenance/refill use the same deep qualification; latency-only admission is insufficient.
- Stage results before publication. A failed or interrupted operation must preserve the previous usable Verified pool and the active selected profile. Do not publish partial stale results.
- Replace a weaker non-selected Verified entry only when a newly qualified candidate strictly outranks it under the approved order: throughput descending, stability descending, TTFB ascending, latency ascending, then GUID ascending. Never replace the active selected entry solely because of ranking.
- Do not switch the active server merely because pool ranking changes.

### Manual deep test and refill

- Manual deep test considers at most the 10 current Verified candidates, ordered by ascending latency.
- Stop immediately after 5 candidates pass; otherwise exhaust the available candidates, up to 10 attempts.
- A completed run with fewer than 5 passers keeps only actual passers; never fill vacancies with untested Healthy entries.
- Each attempt uses two bounded samples of up to 512 KiB each. Maximum payload is approximately 10 MiB for 10 attempts, plus DNS/TLS/HTTP/protocol overhead.
- If the manual result is below 5, end the manual operation and start a separate background refill from Healthy using the same deep qualification.
- Stage manual results and publish only after normal completion. Cancellation/system failure must preserve the previous pool.

### Picker, Guard, and operations

- Picker shows at most the top 5 qualified Verified entries; up to 5 remaining entries are backups. Do not fall back to untested Healthy entries.
- First failed active-server probe does not switch. Wait 20 seconds and probe the same server again. If it recovers, stay on it.
- Switch after a second confirmed failure only when underlying validated internet is available. If underlying internet is unavailable, do not mark the server bad or switch unnecessarily.
- Ordinary failover uses the current five-entry picker set. After it is exhausted, notify the user with deduplication/cooldown and choose the first usable qualified Verified backup.
- Respect manual server selection. Guard must not override a user-selected server outside the defined failure-confirmation path.
- Guard, manual test, automatic refill, and maintenance must coordinate ownership, cancellation, timeouts, resource cleanup, and late-result attribution.
- Manual confirmation is up to about 10 MiB payload; one automatic run is up to about 20 MiB payload, plus network overhead. These are payload estimates, not total traffic caps.
- Unresolved decisions must remain unresolved until the user approves them. In particular: refill cadence/trigger, interaction between the existing minimum switch gap and the 20-second re-probe policy, and notification event identity/cooldown. The deterministic Verified ranking precedence is approved and must not be treated as unresolved.

## 6. Build, tests, and validation

Run Gradle from `V2rayNG/`, using `gradlew.bat` on Windows or `./gradlew` on POSIX. Use the Play Store debug variant unless the task names another distribution.

Before a clean build, initialize submodules recursively and reproduce the HEV/AAR preparation steps in `.github/workflows/build.yml`. The AAR revision must match the `AndroidLibXrayLite` gitlink in the target commit.

Apply the matching checks:

- Documentation-only change: run `git diff --check` when local Git is available. Under API fallback, manually review the complete patch and state that `git diff --check` was Not run.
- Kotlin/Java production change: run the targeted tests for changed behavior, then `:app:testPlaystoreDebugUnitTest` and `:app:compilePlaystoreDebugKotlin`.
- Resources, manifest, Gradle, dependencies, or native packaging change: also run `:app:assemblePlaystoreDebug`.
- F-Droid-only behavior: use the F-Droid variant. Run both variants when shared code branches on flavor, `BuildConfig.DISTRIBUTION`, or flavor-specific resources/dependencies.
- Service lifecycle, framework callbacks, native interaction, permission, accessibility, focus, or state restoration: also validate on an emulator or physical device.
- Add/update JUnit tests under `V2rayNG/app/src/test/java/` for deterministic logic. Tests must assert behavior, not merely names or implementation details.
- A successful compile/APK build does not prove runtime behavior. Green CI does not replace device testing.
- Report each unavailable check under the exact heading `Not run`, including command/scenario and reason. Never fabricate test, build, CI, or device results.

There is no enforced Kotlin formatter. Preserve nearby indentation/import conventions; avoid unrelated whitespace or formatting changes.

## 7. Deprecated, experimental, and platform APIs

- Introduce deprecated APIs only for a supported-version fallback without a replacement, a required deprecated interface member, or a documented platform/vendor defect that blocks acceptance. Add a test or linked upstream issue for the defect.
- Isolate permitted deprecated calls in a compatibility function/adapter with a comment stating the reason and exact removal trigger. Keep suppressions at the narrowest expression/function scope; file/package/module-wide suppressions are forbidden.
- Guard APIs above `minSdk` at every entry point or use `@RequiresApi` only when all entry points are guarded. Lower versions must use a supported fallback, return explicit unsupported status, or hide/disable the feature; never crash or report false success.
- Add/expand experimental APIs only when no stable API meets acceptance criteria, the dependency is pinned, use is contained behind a stable project-owned interface, regression tests cover both supported paths, and a comment states the opt-in marker and reevaluation condition. Keep `@OptIn` local to the direct declaration or owning class.
- A preview/canary SDK or alpha dependency requires an explicit task requirement, a stable path for supported non-preview devices, runtime gating, and tests for both paths.
- A platform workaround comment must name the Android/API or vendor boundary, the prevented failure, and the exact condition for removal.

## 8. Required engineering report

For substantive work, report concisely:
- target repository, branch, and exact base/HEAD commit SHA;
- goal and findings;
- files changed and why;
- important design decisions, assumptions, and unresolved questions;
- commit SHA and link when a commit was created;
- validation actually run, including CI and device status;
- every required check not run and its blocker.

Never claim a change, test, build, push, or verification succeeded without a confirming tool result.
