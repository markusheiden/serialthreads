# Plan: FREQUENT6 – one copy per restore point, the continuation is the dispatcher

## Idea

FREQUENT5 generates one static copy `m$$desc$$(StackFrame)` per interruptible method. The copy starts with the
restore code dispatcher (`AbstractMethodTransformer.restoreCodeDispatcher`): `GOTO` for one restore point,
`frame.method` + `IFEQ` for two, `frame.method` + `tableswitch` for more. Every capture at a restore point stores
`frame.method = position` (if the method has more than one restore point) and the continuation of the copy.

FREQUENT6 generates one copy `m$$desc$$<position>` per restore point instead. Each copy jumps directly to its
restore code, and its continuation (one `ldc` dynamic constant per copy, as before) identifies the restore point.
So the virtual call `continuation.resume(frame)` in the resume loop of `run()` *is* the dispatch:

| | FREQUENT5 | FREQUENT6 |
|---|---|---|
| Capture (original method) | `frame.method = p` (int, unconditional) + `if (frame.continuation != C) frame.continuation = C` | `if (frame.continuation != C_p) frame.continuation = C_p` |
| Capture (copy `q` at restore point `p`) | `frame.method = p` | nothing for `p == q`, `frame.continuation = C_p` (unconditional) for `p != q` |
| Resume | `resume` → copy → `getfield method` → switch → restore code | `resume` → copy `p` → restore code |
| Copies per method | 1 | number of restore points |
| Hidden continuation classes | 1 per captured method | 1 per captured restore point |

Additional effect: each copy contains just the code reachable from its restore point (the existing
`DeadCodeEliminator` removes the rest). Smaller copies get inlined by the JIT into the `resume` of their hidden class
more often (C2 `FreqInlineSize` 325 bytes of byte code).

`run()` is not affected: it is not continued via a continuation but continues itself after the resume loop, with
its own dispatcher on `frame.method` of the first frame. Splitting it would replace an in-method switch by a virtual
call. jem's VIC and CIA have only `run()`. So the dispatcher disappears from the copies only, `run()` keeps it
(maybe a later phase).

## Step 0: Go/no-go measurement before implementing

FREQUENT6 can just gain for methods with at least 2 restore points, and jem calls on average 0.25 continuations per
resume (see CLAUDE.md). So measure first, with a small throwaway tool (scratchpad, not committed) that transforms
the jem classes with FREQUENT5:

1. Distribution of restore points per copied method, and which of them are hot (resume counts per copy, e.g. via a
   counting `Continuation.bootstrap` variant).
2. Expected code growth: sum over the copies of (restore points × size of the code reachable from each restore
   point). A method with `k` restore points in a straight line gives about `k²/2` times the code, a method with
   one loop around all of them about `k` times. FREQUENT5's advantage "least code of all strategies" will be lost.

If the hot copies of jem have only one restore point, FREQUENT6 cannot be faster for jem; implement it anyway only
for deep stacks / synthetic chains, if the user wants that.

### Step 0 results (2026-12-08, jem idling at the BASIC prompt, FREQUENT5 of the uncommitted working tree)

Tool: `scratchpad/step0/src/step0/Step0.java` (throwaway). Statically it transforms all jem classes with FREQUENT5 and
simulates FREQUENT6 for every copy: `GOTO restore[p]` instead of the dispatcher, no `frame.method = p`, then
`DeadCodeEliminator`. `frame.method = q != p` stays in as a size proxy for the continuation store. At runtime it counts
the resumes per copy and restore point (`frame.method` at the copy's entry) during `C64Benchmark` (10 s, about
70 M ticks).

| Restore points | Copies | FREQUENT5 bytes | FREQUENT6 bytes | Factor |
|---|---|---|---|---|
| 1 | 133 | 3835 | 3835 | 1.00 |
| 2 | 129 | 10176 | 10814 | 1.06 |
| 3 | 3 | 444 | 525 | 1.18 |
| 4 | 4 | 832 | 1138 | 1.37 |
| Total | 269 | 15287 | 16312 | 1.07 |

- Code size: the copies grow by about 1 KB (+7%). Removing the 288 `frame.method` stores from the original and run
  methods saves about the same (~1.4 KB), so the total is about unchanged. The largest copy shrinks from 299 to 195
  bytes. All copies are already below `FreqInlineSize` (325 bytes) with FREQUENT5, so smaller copies inline nothing more.
- Dynamic: 71.9 M continuation calls, about 1 per tick (= 0.25 per thread resume). 44% of them go to copies with at
  least 2 restore points: `branchIf` (k = 4, 14%), `readWordPC`, `CPU6510$166.execute` (k = 2, 14% each), and others.
  Each of these saves a `getfield frame.method` plus an `IFEQ`/`tableswitch`, so about 0.44 × 2–3 instructions per
  tick. 103 copies are resumed at 163 restore points, so FREQUENT6 would create about 60 more hidden classes.
- Capture: per tick the `frame.method` int stores go away, but copies resumed at `p` that capture at `q ≠ p` (e.g.
  `readWordPC` 0 → 1) store a reference instead (with a GC card mark). Net about zero.

Verdict: the expected gain for jem is about one instruction per tick (rough estimate: well below 0.5% of a tick of
about 143 ns), far below the 3–5% noise of the wall time and probably even below what C1 instruction counts show.
FREQUENT6 would not be measurably faster for jem. It could only pay off for programs whose hot methods have many
restore points (switch dispatch) or long methods where the restore points split off a lot of code.

## Step 1: Fork the package

Prerequisite: the current uncommitted FREQUENT5 state (`Continuation` classes, resume loop per `run()`) is verified
by the jem test suite and committed, because FREQUENT6 forks from it.

- Copy `strategies/frequent5` to `strategies/frequent6` (no common base class for FREQUENT5 and FREQUENT6, see the
  rule for strategy transformers). Rename to `FrequentInterruptsTransformer6`, `STRATEGY = "FREQUENT6"`.
- `Strategies`: add `FREQUENT6` and its case in `byName()`. The default stays FREQUENT5 unless FREQUENT6 is measured
  to be faster.
- `Continuation`, `StackFrame`, `Stack`, `ThreadCode.resume` and `ThreadCode.setContinuation` are reused unchanged:
  every copy is a distinct `Handle`, so a distinct dynamic constant, so its own hidden class.

## Step 2: Copies per restore point

`FrequentInterruptsTransformer6.doTransformMethod`:

- Analyze the method once to get its restore points (`MethodTransformer.analyze()` counts them already).
- For each position `p` in `0 … restorePoints-1`: `new CopyMethodTransformer(clazz, method, classInfoCache, p)`
  on a fresh `MethodNodeCopier.copy` of the *untransformed* method, then the original method transformer last
  (as now, copies have to be made before the original is transformed).
- Return all copies plus the original; `AbstractTransformer` already runs `eliminateDeadCode` on each returned
  method, it already handles empty try/catch ranges and local variable entries.

`MethodTransformer` (frequent6):

- `copyName(p)` = `name$$escapedDesc$$p`; the handle in `captureContinuation` uses the position of the restore
  point, so `captureContinuation(metaInfo, position)` gets the position.
- `captureFrame`: no `threadCode.setMethod(...)` anymore (the `restorePoints > 1` branch goes away).
- `insertCaptureCode(restore)` → `insertCaptureCode(restorePosition)`: generate restore code just for the restore
  point of the copy (−1 / none for the original). Restore code of other positions would be unreachable anyway.

`CopyMethodTransformer` (frequent6):

- Entry: `frame = param; GOTO restore[p]` instead of `restoreCodeDispatcher(...)`.
- `captureContinuation(metaInfo, position)`: nothing for `position == p` (the frame was resumed via `C_p`, so it
  holds `C_p` already), an unconditional `frame.continuation = C_position` otherwise (it holds `C_p`, so it is
  known to differ). The owner is not stored, as in FREQUENT5: it is still in the frame from the capture by the
  original method (the frame is not reused while it is captured), and `needsOwner` is monotonic.
- `restoreOwner` unchanged (including `this = null` to keep the type of local 0 consistent).

`OriginalMethodTransformer` (frequent6): unchanged except the continuation of the restore point (conditional store
as now, because frames are shared by all methods called at the same depth).

`RunMethodTransformer` (frequent6): unchanged (keeps `frame.method` and its dispatcher). Its calls of methods get
the continuations of the restore points through those methods' own capture code.

## Step 3: Guard against code explosion

Add a limit: if `restorePoints × instructions` of a method exceeds a threshold (to be chosen from the step 0 data,
e.g. 8 restore points or 8 KB of copies), fall back to the FREQUENT5 layout for that method (one copy with
dispatcher and `frame.method`). Both layouts can coexist, because the resume loop only sees `Continuation`s. This
keeps big methods (e.g. interpreters with many interruptible calls) far below the 64 KB method limit and keeps the
transformation time linear. Decide with the user whether the fallback is wanted or FREQUENT6 should be "pure".

## Step 4: Tests

- Port the four tests of `frequent5` (`ContinuationStoreTest`, `LazyFrameTest`, `RunResumeTest`,
  `FrequentInterruptsTransformer5_IntegrationTest`) to `frequent6`.
- Add FREQUENT6 to the strategy lists of the shared tests (e.g. `OwnerCaptureTest`; grep for `FREQUENT5`).
- New tests:
  - Number and names of the copies; no `tableswitch`/`frame.method` in copies; each copy starts with `GOTO` to its
    restore code.
  - A loop which captures alternately at two restore points (copy `p` capturing at `q != p` must store `C_q`) and
    repeatedly at the same one (no store).
  - A restore point inside a try/catch range and one whose prefix is cut off completely by the dead code elimination.
  - The fallback of step 3 at its threshold.
- jem: `./gradlew test` with `-Dserialthreads.strategy=FREQUENT6`, and the deterministic checksum (C64 RAM and CPU
  state after a fixed number of ticks) across all six strategies.

## Step 5: Measure

Per the benchmark method (wall time is too noisy):

- Per-fork instruction counts with C1, at least 8–10 interleaved forks with C2, FREQUENT5 vs FREQUENT6, jem idling
  at the BASIC prompt.
- Synthetic chains with methods having 2, 3 and 8 restore points, resumed alternately at different ones (that is
  where FREQUENT6 should gain most) and deep stacks.
- Class size (byte code of all transformed jem classes) and number of hidden continuation classes / metaspace.

Expected trade-off: saved per resume a `getfield` + switch (and better inlining of small copies); saved per capture
an int store; paid per capture in the original method a reference store (with GC barrier) more often, whenever a
method alternates its restore points; more code and more hidden classes.

## Step 6: Documentation

- serialthreads CLAUDE.md: "Six strategies", FREQUENT6 paragraph, measured results in the performance tables.
- `review/speed.md`: results, including a negative one (then FREQUENT6 is kept, per the rule to keep strategies,
  or reverted on the user's decision).
- jem CLAUDE.md: `-Dserialthreads.strategy=FREQUENT6` is selectable.

## Open decisions for the user

1. Fallback to the dispatcher layout for methods with many restore points (step 3), or pure FREQUENT6?
2. Split `run()` too (later phase), or keep its dispatcher?
3. Implement even if step 0 shows that jem's hot copies have a single restore point?
