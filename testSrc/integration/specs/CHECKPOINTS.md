# Human checkpoints

The agent-driven process stops at eight points and waits for a person. This page is for that person: what you are
looking at, what to check, what you can say. The agent reads it too, to know what to show and when to wait.

**You can always ask.** At any checkpoint, reply with a question instead of a decision ("why is this `ui` and not
`platform`?", "show me the code behind step 3", "what would the red run look like?"). The agent answers and shows the
same card again. Asking never advances the process; only `approve` does.

**Your three answers.** Every card ends with the same choice:

- `approve` — go on. The agent records who approved, when, and the exact version approved.
- `change: <what>` — the agent makes the change and shows the card again. Nothing advances until you approve.
- `stop` — the agent stops here, writes what it has to the evidence report, and reports. Use it when the whole
  idea is wrong, not when a detail is.

Silence is not approval. The agent waits.

**Where approvals are recorded.** In one place: the *Approvals* table at the top of the evidence report
(`<evidence dir>/report.md`), created at the first checkpoint and appended to at each later one. Each row names the
checkpoint, the approver, the date, the version approved (the file's commit or content hash), and any change you
asked for. The catalog (`README.md` in this directory) links each spec's row to its report, and a spec can only be
marked `certified` when the report has a CP8 row. A reviewer who wants to know whether the process was followed
reads the catalog row and that one table.

---

## CP1 — Seam gate

**When:** the agent has read your input (workflow, bug report, or diff) and run the four gate checks, before it
writes a spec. Skill: any `agent-testing-*-to-spec`.

**You see** (≤ 10 lines):
```
Goal:       <one sentence, from the user's point of view>
Seam:       <class.method, action ID, or plugin.xml entry> in <io.flutter | Dart plugin>
Level:      <unit | platform | ui>: <one-sentence reason the level below can't prove it>
Catalog:    <no overlap | extends <spec>.md | duplicate of <spec>.md>
Verdict:    accept | reject (<ownership | level | duplicate>): <reason>
Evidence:   <path the report will live at>
```

**Check:** Is that the code you'd expect to break? Is `ui` really needed, or would a `platform` test (seconds, not
minutes) prove the same thing? If `reject`, do you agree with the reason and the "nearest qualifying workflow"?

**Typical answers:** `approve` · `change: the seam is X, not Y` · `change: level platform; the producer is reachable
from BasePlatformTestCase` · `stop` (not worth a test).

---

## CP2 — Spec review

**When:** the spec is written and lint-clean, before any test code. Skill: any `agent-testing-*-to-spec`.

**You see:** the spec file itself (one page), plus the agent's list of **assumptions** (everything marked
"(assumed)" in Preconditions) and, for a bug, the **disclosure** of what it read (issue text only; never the fix).

**Check, in this order:**
1. *Goal / Steps*: is this what a user does, in the words of the UI? Would you recognise the workflow?
2. *Drives column*: where the test takes a shortcut (an action ID instead of a menu click), is the shortcut
   equivalent to the user's action for this bug? If the bug is *in* the menu or the dialog, it isn't.
3. *Oracle*: O1 is the state just before the trigger; O2 proves our plugin did it; O3 is the full outcome; O4
   names the bug's symptom as something that must *not* be there. Would a test that checks exactly this convince you?
4. *Fixture*: IDE build pinned if the report names one; overlays; and the sentence "what would make this bug not
   appear with this fixture" — does the fixture avoid that?

**Typical answers:** `approve` · `change: step 2 should click the menu, the bug is in the menu` · `change: O4 must
say no empty dropdown` · `change: pin ide.version to the reported build` · a question.

---

## CP3 — Red-build strategy

**When:** with CP2, or immediately after. Skill: any `agent-testing-*-to-spec` (bug and change paths), or
`agent-testing-run-integration-test` preflight if the spec left it open.

**You see** (≤ 8 lines):
```
Broken build:   revert <sha> | merge-base <sha> | fault patch: <one line> | hollow seam in <method>
Should trip:    <O2 | O3 | O4> because <what the user would see>
Would hide it:  <condition under which the fault doesn't reach the oracle; how the fixture rules it out>
N_red:          1 | 3 (<why>)
IDE for red:    <build>
```

**Check:** Is that "broken" the way the bug was actually broken? Would a human seeing that build see the bug? If the
strategy is a fault patch, is the fault representative, not a `throw`? Is "would hide it" honest? (This is the
checkpoint that would have caught the #9013 fixture: a warm SDK can't reproduce a slow-tool freeze.)

**Typical answers:** `approve` · `change: the real trigger is X; the fixture must create it` · `change: N_red 3,
this is timing-dependent` · `stop: this can't be made deterministic; park it`.

---

## CP4 — Test review

**When:** the test compiles, locators are in (after at most one probe run), **before any certification run**.
Skill: `agent-testing-author-integration-test`.

**You see:** a two-column mapping, spec on the left, code on the right:
- each **Steps** row ↔ its `step("...")` block (title must match the spec's wording; the trigger marked);
- each **Oracle** part ↔ its `assertOracle("On", ...)` block and the predicate inside, in one line each;
- every **Drives** shortcut, with one sentence on why it's equivalent to the user's action;
- the **Fixture** as implemented (base class, overlay, pinned IDE, env);
- anything the agent could not map, and anything it added that the spec doesn't say.

**Check:** Does the code mean the spec? Is any oracle predicate weaker than the spec's words ("contains 'Reloaded'"
when the spec says "Reloaded N of M and not Restarted")? Is there a check outside an `assertOracle` block that should
be inside one? Is there a `Thread.sleep`, an `assumeTrue`, or a try/catch that swallows a failure?

**Typical answers:** `approve` · `change: O3's predicate must also reject 'Restarted'` · `change: step 2 drives the
action ID but the spec says click the button` · a question ("show me `openProjectFromWelcomeScreen`").

---

## CP5 — Witness the broken build

**When:** after the first **valid red**, before the green runs. Skill: `agent-testing-run-integration-test`.
Default on; you can say `skip witness` at CP4 or here.

**You see:** the **test itself** running on the broken build, on screen: the agent re-runs the red run visibly
(on Linux, `record_walkthrough.sh --mode visible`, which opens a window on your desktop with the IDE inside; on
macOS and Windows the test already runs on your desktop) and tells you, before it starts, which spec Step each
thing you are about to see corresponds to and where the failure should land. Don't click in the window. The run is
also recorded as a screenshot walkthrough, so you can review it afterwards, and so can a CP8 reviewer who wasn't
there.

This is the automated test being witnessed, not you repeating the steps by hand. The question is not only "is the
bug real" but "does this test do what the spec says, and fail where the spec says".

**Check:** Did what happened on screen match the spec's Steps, in order, with nothing extra? Did it fail at the
oracle part CP3 named, with the symptom from the report, and not earlier (a locator miss or a timeout is a test
defect, not a red)? Is the plugin the broken one (the agent shows the `-broken-` version from the run log)?

**Optional, by hand:** say `also by hand` and the agent launches the same broken build on your desktop with
`tool/agent-testing/launch-ide.sh --label broken ...` (verified from the IDE's own log) so you can do the steps
yourself. Useful once per bug when you want to confirm the bug is real independently of the test; not the default.

**Typical answers:** `approve: I saw it fail at O4` · `change: it never opened the wizard the way the spec says` ·
`change: that's a different symptom than the report` · `also by hand` · `skip witness`.

---

## CP6 — Repair approval

**When:** during certification, only if a repair touches anything other than a locator or a condition-based wait
(a changed step, a changed fixture, a new helper that drives the UI differently). Skill:
`agent-testing-run-integration-test`. Locator and wait repairs don't stop; they are listed at CP8.

**You see** (≤ 10 lines): the step or fixture before and after, why, and which run showed the problem.

**Check:** Is the test still the spec's test? A repair that makes a red pass is not a repair (the agent should have
stopped on its own; if it didn't, `stop`).

**Typical answers:** `approve` · `change: ...` · `stop`.

---

## CP7 — Witness the fixed build

**When:** after green ×N. Same mechanics as CP5 with the real plugin: the agent runs the test visibly on the real
build (this can be the last green run itself, recorded as the walkthrough). Default on; skippable.

**Check:** Watch the test do the steps; the outcome on screen should be what the spec's Expected outcome says, and
the test should pass on exactly that. If what you see and what the test reported disagree (the test passed but the
screen didn't show the expected outcome, or the test checked something other than what you watched), that's a
finding, not a detail: say so and the agent records it. `also by hand` is available here too.

**Typical answers:** `approve: I saw it work` · `change: the version label never filled in; the test should have
checked that` · `also by hand` · `skip witness`.

---

## CP8 — Certification sign-off

**When:** the evidence report is written. Skill: `agent-testing-run-integration-test`.

**You see:** the report's summary table (red: what failed and where; green N/N; repairs; plugin-off control; build
identity; witness), the Approvals table so far, and the list of findings that are not about this test.

**Check:** Red failed at the oracle part CP3 said it would; the plugin versions prove which build ran; repairs are
the mechanical kind or were approved at CP6; nothing in `src/` changed; findings are recorded in `FINDINGS.md`.

**Typical answers:** `approve: certified` (your name goes in the catalog) · `change: ...` · `stop` (not certified;
status stays `authored`).

---

## Summary for the agent

| CP | Skill | Before | Show | Record |
|---|---|---|---|---|
| 1 | `*-to-spec` | writing the spec | gate card | report created; row CP1 |
| 2 | `*-to-spec` | authoring | spec + assumptions | row CP2 with spec hash |
| 3 | `*-to-spec` (bug/change) or runner preflight | first red | strategy card | row CP3 |
| 4 | `author-integration-test` | any certify run | spec↔code mapping | row CP4 with test hash |
| 5 | `run-integration-test` | green runs | the test running visibly on the broken build | row CP5 |
| 6 | `run-integration-test` | continuing after a non-mechanical repair | before/after | row CP6 |
| 7 | `run-integration-test` | sign-off | the test running visibly on the real build | row CP7 |
| 8 | `run-integration-test` | marking `certified` | summary table | row CP8; catalog updated |

Rules: present the card, then **wait**; answer questions and re-present; record every approval with the version
approved; if the approved file changes later, the row is stale and the checkpoint is redone; never mark a spec
`certified` without CP8.
