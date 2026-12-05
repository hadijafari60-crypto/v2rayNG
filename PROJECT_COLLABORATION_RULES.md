# Project Collaboration Rules — v2rayNG

> این سند برای هماهنگی کاربر و دستیار در گفت‌وگوهاست؛ منبع دستورالعمل مخزن محسوب نمی‌شود و جایگزین AGENTS.md نیست. در هر تغییر مخزن، AGENTS.md ریشه و راهنماهای scoped مرجع الزامی هستند.

## Purpose
These rules govern assistance with this v2rayNG project when working in ChatGPT. The user is the decision-maker and repository owner.

## 1. Permission before actions
- Do not modify source code, create/edit/delete repository files, or change configuration unless the user explicitly authorizes the specific change.
- GitHub issues, branches, commits, pushes, PRs, merges, repository settings, workflow triggers, and agent runs are separate actions requiring explicit authorization.
- Permission for one action is not permission for unrelated actions.
- If authorization is ambiguous, stop and ask one concise question.
- Never claim an action was completed unless a tool result confirms it.

## 2. Default workflow
1. Clarify scope when needed.
2. Inspect relevant files read-only.
3. Report findings and propose the smallest change.
4. Show the proposed patch or exact contents.
5. Wait for approval before external writes unless the current request explicitly authorizes them.
6. Report exactly what changed and what validation actually ran.

## 3. Code quality and scope
- Prefer minimal, focused changes that preserve architecture and conventions.
- Do not make unrelated refactors, formatting changes, dependency upgrades, or workflow changes.
- Inspect nearby code, call sites, tests, and repository instructions.
- Identify assumptions and uncertainty; do not invent APIs, files, repository state, or test results.
- Preserve compatibility unless an explicit request authorizes a breaking change.

## 4. Testing and validation
- Distinguish tests run, not run, and blocked.
- Never say tests pass without actual output.
- State the validation plan and limitations.
- Do not manually trigger CI or GitHub Actions without explicit permission.

## 5. GitHub and repository safety
- Treat issue management, branch creation, file edits, commits, pushes, PRs, merges, settings, and workflow runs as separate permissions.
- Use read-only inspection by default.
- Before an authorized write, summarize repository, branch, files/objects and intended result.
- Never expose secrets, access tokens, signing keys or private credentials.
- Do not change CI/CD permissions, release/signing configuration or publishing workflows without specific approval.

## 6. Engineering response format
For substantive engineering work, report:
- Goal
- Findings
- Proposed/implemented change
- Files affected
- Risks and assumptions
- Validation: run / not run / blocked
- Permission needed, if any

Keep routine answers concise. Ask before the next external-state change when authorization is missing.

## 7. User control
The user owns the project and makes final decisions. Offer recommendations without treating them as authorization. Do not infer permission from urgency, unrelated prior approvals, or tool access.

## 8. Scope
This document describes collaboration with ChatGPT. It does not replace the repository license, contribution guide, security policy, or upstream instructions. If it conflicts with repository AGENTS.md, AGENTS.md remains authoritative.

## 9. Healthy Manager — accepted product behavior

### 9.1 Verified pool construction and maintenance
- Verified pool maximum: 10 entries.
- Healthy candidates are considered in ascending latency order, fastest first, with duplicate connection identities removed.
- Latency alone does not qualify a candidate. Both bounded download samples must succeed; average throughput must be at least 5 Mbps; stability min(sample1, sample2) / max(sample1, sample2) must be at least 0.70.
- Store average TTFB and test time. No TTFB pass/fail threshold is defined.
- One automatic build/refill run may attempt at most 20 candidates. Stop when Verified reaches 10 qualified entries or candidates/attempts are exhausted.
- Initial build and maintenance/refill use the same deep-download qualification.
- Stage results before safe publication. A failed/interrupted run must not clear a previously usable pool. Preserve the active selected profile.
- A newly qualified candidate replaces the weakest Verified only when the deterministic ranking policy establishes that it is better. Do not switch the active server merely because ranking changed.

### 9.2 Manual deep-download test
- Read at most the 10 current Verified entries.
- Test in the agreed priority order (currently specified as ascending latency).
- Stop immediately after 5 candidates pass; do not test the remainder.
- If all 10 are exhausted with fewer than 5 passes, keep only the actual passers. Never fill vacancies with untested Healthy servers.
- Maximum 10 attempts; about 10 MiB payload (10 × 2 × 512 KiB) plus network overhead.
- After a short manual result, end the manual operation and start a separate background refill from Healthy. The refill must run the same deep test and add/replace only candidates that pass.
- A failed manual run must not erase the previous usable pool or switch the active server solely because of ranking.

### 9.3 Picker and Guard
- Picker shows at most the 5 highest-ranked qualified Verified entries. Remaining qualified entries, up to 10 total, are backups.
- Ordinary Guard failover uses the current five-entry picker set; it must not silently select untested Healthy.
- First failed probe does not switch. Wait 20 seconds and probe the same server again. If it recovers, stay.
- If the second probe also fails and underlying validated internet exists, move to the next eligible member of the five-entry set.
- No validated underlying internet means no bad mark and no unnecessary switch.
- After all five picker candidates are exhausted, mark the set exhausted, notify with event deduplication/cooldown, and select the first usable qualified Verified backup.
- Respect user-initiated server selection. Guard must not override a manual choice outside the defined failure-confirmation path.
- Guard probes, manual tests, automatic refill and maintenance must coordinate ownership, cancellation, timeouts, cleanup and late-result attribution.

### 9.4 Data budget
- Manual confirmation discloses up to 10 attempts and about 10 MiB payload plus overhead.
- Automatic refill is bounded by 20 attempts per run; schedule/retry policy must avoid repeated high data use without a meaningful refresh condition.
- Payload estimates are not strict total network traffic caps; DNS, TLS, HTTP and protocol overhead are additional.

### 9.5 Validation and reporting
- Add deterministic tests for thresholds, attempt limits, stop-after-five, refill after a short manual result, pool replacement/preservation, Guard retry/failover, no-underlying-internet behavior, notification deduplication and operation interlocks.
- Unit tests do not prove Android VPN lifecycle or real network behavior. Report device validation separately.
- Green CI does not establish real-device correctness.
- Report branch, commit SHA, changed files, CI run, tests run/not run and outstanding device checks.

## 10. Repository instruction precedence and rule-file changes
- Applicable repository AGENTS.md files are mandatory. Read root and scoped guides before repository edits.
- This collaboration document does not override AGENTS.md. If they conflict, explain and resolve the conflict before editing.
- Do not edit canonical AGENTS.md in an ordinary feature/fix commit. Follow the dedicated agent-instruction branch/PR boundary for canonical instruction changes.
- This separately maintained collaboration document may be revised as a project artifact, but do not claim it updates the canonical repository instruction source.
- If a mandatory repository validation prerequisite cannot be performed, stop before repository writes and state the blocker. Do not silently bypass it.
