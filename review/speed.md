# Speed review of the transformers

Date: 2026-12-06, state of the code: commit `a57fd71` plus the conditional store of the continuation
as dynamic constant. The measurements of [Features](#features) and later sections have been taken before the
changes of the [resume path](#resume-path-of-frequent5) (2026-12-08).

Questions:

- Which features of the transformers have no or a negative effect on the runtime of the transformed code?
- What can be removed without a loss of performance, to reduce the complexity?
- Where can the transformed code still get faster, and what should be done next?

Fixed issues are not listed here anymore, see the history of this file for them.

## Result

- No feature of FREQUENT4 and FREQUENT5 has a negative effect, except the clearing of references, which is a cost by
  design. The measured gain of each feature is listed under [Features](#features).
- The continuation is stored conditionally in FREQUENT5, the owner unconditionally:
  Both have been measured, see [Conditional stores](#conditional-stores-of-the-owner-and-the-continuation-frequent5).
- The transformed code of jem is close to its limit: None of the remaining ideas gains more than 0.1 % there.
  About 6 % of the instructions of a tick of jem are caused by the serial threads at all (estimate, see below).
- About 200 lines of small features can be removed without a measurable loss of performance.
  All strategies are kept, the old ones too.
- FREQUENT3 to FREQUENT6 are equally fast for jem within the noise (2026-12-10): Their medians differ by up to 0.8 %
  (instructions) and 1.6 % (cycles), forks of the same strategy by up to 17 %.
  Outside of jem the shape of the call stack decides, no strategy wins everywhere,
  see [FREQUENT3 to FREQUENT6 compared](#frequent3-to-frequent6-compared).
- The transformed code is about a fifth of a tick of jem: The VIC needs 64 to 67 % of the time, the CPU with its bus
  19 to 22 %, the loop of the clock 7 %, the CIAs 5 %. The fast and slow modes of the JIT compiler are inside the VIC.
- New ideas and their prototypes are listed in `review/ideas.md`.

## What to do next

Ranked by impact. "Measured" means measured with a prototype in a copy of this project, see [Method](#method).

| # | What | Effect | Effort |
|---|------|--------|--------|
| 1 | Small removals, see [Removable code](#removable-code) | About 200 lines, no measurable loss | Small each |
| 2 | jem: One call site per component in the loop of the clock, see `review/ideas.md` | Measured: 9 % less instructions, 3.5 to 11 % less cycles | Small, in jem |
| 3 | jem: Slow mode of the JIT compiler, it is inside the VIC (`VIC.completeSpriteData`) | Up to 8 % instructions, 17 % cycles between forks | Unknown, in jem |
| 4 | Chained resume as a new strategy on top of FREQUENT5, see `review/ideas.md` | Measured: 15 to 58 % in 5 of 18 synthetic scenarios, nothing for jem | Small |

## Open issues

### Runtime of the transformed code

#### 1. Clearing of references

After restoring a reference from a frame, its slot is set to null. The same applies to reference return values.
This is a cost by design: -1 to -7 % for slots and -4 to -7 % for return values in scenarios which save references.
jem has no such sites in the transformed classes anymore.
Without the clearing, frames keep references until they are overwritten or reset.
So this is a decision about the retention of objects, not just about speed.

#### 2. Evaluated without a gain

- Interruptible methods which never interrupt: 10 methods of `CPU6510` (`load`, `nop`, `lax`, `anc`, `alr`, `arr`,
  `las`, `lxa`, `sax`, `xaa`, about 150 call sites) are annotated with `@Interruptible`, but contain no interrupt.
  Prototype without these annotations: The byte code shrinks by 1984 bytes, but the instructions per tick change
  by ±0.02 % only. So detecting such methods in the transformer is not worth it.
  A warning of `InterruptibleProcessor` for such methods has been tried and dropped: About 90 lines and
  a dependency on the tree API of javac for no measurable gain.
  The annotations of the 6 final ones (`load`, `las`, `lax`, `lxa`, `sax`, `xaa`) have been removed in jem.
  `nop`, `alr`, `anc` and `arr` may be overridden, so they keep theirs.
- Methods which always interrupt (e.g. `CPU6510.read`): Their callers could omit the check of the returned flag
  and the code after the call in original methods. Not prototyped. Estimate: One well predicted branch
  per call, at most 0.03 % of a tick of jem, and smaller original methods. It needs an analysis across methods.
- Return values via the frame, the stores of `frame.method`, the `checkcast` of the owner in copied methods and
  the megamorphic call of `Continuation.resume` (FREQUENT5): Inherent to the protocol.

#### 3. Limit for jem

A tick of jem needs about 2600 instructions with C2. A `run()` with interrupts only needs about 13 instructions
per tick (VIC and both CIAs), the CPU like interpreter about 130 including its own work.
So at most about 170 instructions per tick (6 %) are caused by the serial threads, and the remaining ideas above
address a small part of it. More speed for jem has to come from jem itself or from the JIT compiler:

- jem runs in a fast (about 2600 instructions per tick) or a slow mode (about 8 % more), depending on the JVM.
  `-XX:TypeProfileWidth=4` and `-XX:-TieredCompilation` did not change that.
  The modes are inside the VIC, not in the transformed code (2026-12-10): `VIC.completeSpriteData` needs 73 to 84
  cycles per tick in normal forks and 137 to 143 in the slow ones, the CPU thread needs the same in all modes.
  The cause inside the VIC is unknown. A third, rare mode needs about 3 % less instructions (about 2520).
- Without on stack replacement (`-XX:-UseOnStackReplacement`) the benchmark of jem needs 40 % more instructions
  and 80 % more cycles per tick. So the loop of the clock depends on the quality of its OSR compilation.
  This has not been investigated further.

### Resume path of FREQUENT5

Where the time goes: The CPU like interpreter needs about 30 instructions and 9 cycles per tick without serial threads,
and 115 instructions and 31 cycles with FREQUENT5 (129 and 34 before the two changes below).
So about 85 instructions per tick are overhead for such code.
The self recursive chain of depth 8 needs 146 instructions without and 471 with serial threads (527 before), about 20 per frame
which is captured and continued.

What the overhead consists of, per tick of the CPU like interpreter:

- One megamorphic call of `Continuation.resume` via the vtable, plus the call of the copied method.
- About 12 instructions and 5 cycles for the write barriers of G1 (measured with Epsilon GC, which has none):
  `stack.frame` is stored at each interrupt, the owner and the continuation when a method is captured the first time.
- The dispatch by `frame.method`, restoring the owner with a `checkcast`, and storing and loading the state.

Two changes of the resume path have been implemented because of this. Measured against the code before them,
6 forks each, FREQUENT5, depth 8, instructions and cycles per tick with C2 (the machine was loaded while measuring,
so the cycles are less reliable than the instructions):

| Scenario | Instructions | Cycles |
|----------|------|------|
| CPU like interpreter | 129 -> 115 (-11 %) | -9 % |
| Self recursive chain | 527 -> 471 (-11 %) | -1 % |
| Static chain | 539 -> 478 (-11 %) | -2 % |
| Chain across objects, same / alternating owners | -8.5 / -8.6 % | +1.6 / -1.1 % |
| 4 threads of different classes in one JVM | 908 -> 649 (-28.5 %) | -10 % |
| jem with C1 | -0.7 % | -1 % |
| jem with C2 | 0.0 % | -3 %, not significant |

1. `Continuation` is an abstract class instead of an interface, so `resume` is called via the vtable instead of the
   itable. The bootstrap method of the dynamic constant defines a hidden subclass per copied method
   (`Lookup.defineHiddenClass` with `NESTMATE`, generated by the class file API of the JDK), whose `resume`
   calls the copied method. Lambdas cannot extend classes, so they cannot be used for this.
   The prototype of this change alone needed 6 to 14 % less instructions and up to 11 % less cycles in all scenarios
   which resume, and was never slower. It needs JDK 24 at runtime for the class file API.
2. The loop continuing the frames is generated into each `run()` (`ThreadCode.resume`) instead of being a method of
   `Stack`: The JIT compilers profile the types of the continuations per call. A call shared by all threads gets
   megamorphic as soon as threads of different classes run in one JVM, even if each of them just continues one or
   two methods. With the loop in each `run()`, each class of threads has a profile of its own, and C2 inlines the
   continued methods. For a single class of threads it changes the cycles by ±5 % only, because its profile is
   clean anyway. A static method per class containing the loop gives the same results with C2,
   but C1 does not inline it (jem: -0.05 % instead of -0.5 % instructions).

Tried without a gain:

- Storing `stack.frame` just when it has changed: -5 % to +9 % cycles depending on the scenario, no clear sign.
- A continuation per restore point instead of the dispatch by `frame.method`: Not prototyped. Each capture in a copied
  method would store a reference with a write barrier instead of an int, which costs about what the dispatch saves.

Notes:

- The C1 compiler does not inline methods whose locals and operand stack exceed 10 slots (`C1InlineStackLimit`).
  The two additional locals of transformed methods push some of them over this limit. This affects the warm-up and
  the instructions measured with C1 only, not the code of C2.
- Each `StackFrame` allocates 10 arrays of 64 elements for the slow slots when it is created, about 3 KB,
  which are never used by jem. Allocating them on demand would save memory, not time.

### Removable code

Nothing of this costs measurable performance. Lines are those of the main code.

| What | Size | Evidence |
|------|------|----------|
| Lazy frame in FREQUENT3 and FREQUENT4 | 57 lines each | jem: 0.00 % instructions with C1. Synthetic: Not significant. In FREQUENT5 it gains 0.06 % in jem and 2 to 5 % of the instructions in synthetic scenarios, so it stays there |
| Frameless interrupt in FREQUENT3 and FREQUENT4 (`isFramelessInterrupt`, `ThreadCode.capturesFrame`) | about 45 lines | 0.01 to 0.03 % instructions with C1 in jem, not measurable with C2. The smallest gain per line |
| Checks of `TAG_TAIL_CALL` in `CompactingStackCode` | 3 checks | Identical byte code without them for FREQUENT and FREQUENT2 (jem and 4 synthetic scenarios). The other strategies never capture at tail calls. The liveness of the locals covers it |
| Removal of the load of the owner of interrupts (`removeOwnerLoad`) | about 35 lines | No effect with C2, which removes the dead load itself. 0.2 % instructions with C1, 50 bytes in all of jem |
| `ThreadCode`, `AbstractStackCode` and `CompactingStackCode` as three types | | There is one implementation only. Merging them changes no byte code |

- All strategies are kept. Neither FREQUENT4 nor FREQUENT5 is faster everywhere,
  see [FREQUENT5 compared to FREQUENT4](#frequent5-compared-to-frequent4).
- Keep: All features listed with a gain under [Features](#features), even the small ones.

### Byte code shortening

Size only. Done: Gotos to the next instruction are removed, two restore points are dispatched by a conditional jump
instead of a `tableswitch`, trailing interrupts push the previous frame once and need no `swap`, and methods
without restore points do not copy the previous frame anymore (FREQUENT5).
The transformed classes of jem shrank by 4 to 5 % for each strategy (FREQUENT5: 3720 of 77000 bytes).

Left:

- Default case "Invalid method pointer" of the restore code dispatcher for more than two restore points: 11 bytes each.
  It is kept as a check of the transformation. The dispatcher for two restore points has no such check anymore:
  Each method index but the first one continues at the second restore point.
- In original methods of FREQUENT5 each restore point stores the owner and the continuation.
  At runtime just one of them is executed per call, so this is size only.
  The conditional store of the continuation needs about 7 bytes more per site than the unconditional one.

### Verification

- The full test suite of jem has not been run with `a57fd71`. The benchmarks compare a checksum of the RAM and
  the state of the CPU after 48 million ticks only, for FREQUENT4 and FREQUENT5.
- The long-running tests of jem (`CiaTest`, `AsapTest`, `BclarkTest`, `ShxyTest`, `KDormannTest`) end with timeouts
  under heavy load of the machine, and pass when run on their own. `cia15` and one of the TOD tests of `CiaTest`
  end with timeouts even then. `CiaNewTest` has not been rerun.

## Measurements

### Method

All features have been made switchable in a copy of this project, nothing has been changed in the project itself.
The features have been measured with a copy of commit `b447a36` plus the first version of the lazy frame
(original methods of FREQUENT5), the prototypes with a copy of `a57fd71`. Machine: M2 Max, JDK 27, G1.

1. Byte code: The transformed classes of each variant have been compared with those of the baseline.
   Identical byte code means, that the feature has no effect for this code.
2. Correctness: jem has been run for 48 million ticks with a BASIC floating point loop,
   the RAM and the state of the CPU have been compared by a checksum. The synthetic scenarios compare a sum.
   All of about 600 combinations of feature, strategy and scenario matched.
3. Instructions per tick with the C1 compiler only (`-XX:TieredStopAtLevel=1`), read via `proc_pid_rusage`:
   They repeat within ±0.01 %, so single stores per tick are visible. Their sign is no proof for C2.
4. Cycles and time per tick with C2: 6 to 10 JVMs per variant, medians.
   The time varies by ±3 to 5 % between JVMs, so effects below about 3 % are not provable this way.
5. Synthetic scenarios for code which differs from jem: Call chains of depth 2, 8 and 32 (self recursive, static,
   8 distinct methods, across objects with the same or alternating owners per depth), interrupts at every level,
   tail calls, references on the stack, reference return values, many locals, a `run()` with interrupts only
   and a small CPU like interpreter. The stores have been measured with ParallelGC and ZGC too.

A feature should only be removed, if it is without effect everywhere, or negative beyond the noise in all of these.

### Features

Gain: The loss when the feature is switched off. jem: Instructions per tick with C1, a tick has about 5500 instructions.
Synthetic: Cycles per tick with C2.

| Feature | Strategies | jem | Synthetic | Verdict |
|---------|------------|-----|-----------|---------|
| Tail calls reuse the frame | 5 | +2.3 to 2.5 % | +38 % to factor 4.5 | Keep |
| Trailing interrupts | 5 | +2.0 % | +5 to 47 % | Keep |
| `run()` without resume | 5 | +2.9 % | +7 % | Keep |
| Tail calls | 3, 4 | +0.9 to 1.1 % | +8 to 13 % | Keep |
| Frameless methods with a tail call | 3, 4 | +0.4 to 0.6 % | +8 % | Keep |
| Fast slots | all | +0.3 to 0.5 % | +5 to 40 % for shallow stacks | Keep |
| Loading `this` and its final fields again | all | 4: +0.37 %, 5: +0.12 to 0.16 % | 4: +9 to 13 %, 5: +2 to 6 % | Keep |
| Saving needed locals only | all | +0.03 to 0.11 % | up to factor 2 | Keep |
| Duplicated locals, stack values held in a local | all | no sites | +7 to 23 % | Keep |
| Constants on the stack | all | no sites | 4: +6 %, 5: none | Keep |
| Owner only if needed after the restore point | 5 | +0.03 to 0.06 % | +2 to 12 % | Keep |
| Lazy frame | 5 | +0.06 to 0.10 % | +2 to 5 % instructions | Keep |
| Lazy frame | 3, 4 | 0.00 % | not significant | Removable |
| Owner store in frameless methods | 3, 4 | +0.19 % | noise | Keep |
| Frameless interrupt | 3, 4 | +0.01 to 0.03 % | noise | Removable, tiny |
| Dead code elimination | all | +0.14 to 0.29 % | noise | Keep |
| Method index only for more than one restore point | all | +0.07 % | about 0 | Keep |
| Removing the load of the owner of interrupts | all | +0.2 % (C1 only) | 0 | Removable, size of the byte code only with C2 |
| Tag of tail calls in `CompactingStackCode` | all | identical byte code | identical byte code (1, 2) | Removable |
| Clearing of reference slots | all | no sites | -1 to -7 % | Cost by design |
| Clearing of reference return values | all | no sites | -4 to -7 % | Cost by design |

- Fast slots at depth 32: A slight loss in FREQUENT4 (-4 % cycles for the self recursive chain),
  a gain in FREQUENT5 (+6 %).
- The gains are not additive: Without tail calls FREQUENT3 and FREQUENT4 have no frameless methods either,
  and loading `this` again includes its final fields.
- FREQUENT and FREQUENT2 got byte code comparisons, checksums and baselines only. Their features are all in shared code.
- With C2 the features below 0.5 % in jem are within the noise. Their gain is derived from the C1 instructions only.
- Without frameless methods 4 to 6 of 8 JVMs of jem ended in the slow mode of the JIT compiler (FREQUENT4),
  compared to 0 to 1 of 8 for the baseline.

### Conditional stores of the owner and the continuation (FREQUENT5)

State of the code: The continuation is stored only if it differs from the one in the frame,
the owner is stored unconditionally. Cycles per tick with C2 and G1, negative values are faster.

| Scenario | Current code compared to both unconditional (`a57fd71`) | Both conditional compared to both unconditional |
|----------|------|------|
| Self recursive chain, depth 8 | -9 to -15 % | -14 % |
| Static chain, depth 8 | -16 % | -15 % |
| Chain of 8 distinct methods | -4 to -5 % | -7 % |
| Chain across objects, same owner per depth | -7 to +1 % (not significant in the last run) | -2 % (not significant) |
| Chain across objects, alternating owners per depth | -2 % | +7 % |
| CPU like interpreter | 0 to -2 % | -2 % (not significant) |
| jem, idle / BASIC | not significant, +0.07 % instructions with C1 | not significant |

- The condition of the continuation helps, when the same method is captured again and again at the same depth
  of the stack. jem does not do that: Its frames are shared by many methods (opcodes), so the condition mostly fails.
- The owner stays unconditional: Its conditional form was 8 % slower for alternating owners and neutral otherwise.
  In jem it raised `CPU6510.branchIf` to 356 bytes, so C2 did not inline it
  ("hot method too big", the limit is 325 bytes).
- The effect is not additive: In the self recursive chain each unconditional store on its own was neutral,
  only both together cost 16 %. In the static chain, which has no owner, the unconditional store of the continuation
  alone cost 16 %. The cause is unknown.
- The continuation is a dynamic constant (`ldc`, class file version 55 or higher) instead of a call site of
  `invokedynamic`: Both loads of the constant result in the same object, so it is loaded once for the comparison and
  once for the store, without `dup`, `pop`, `goto` and `swap`. Compared to the conditional store via `invokedynamic`
  this is 7 bytes shorter per site, and the self recursive and the static chain got 17 to 20 % faster again
  (11 % less instructions with C2). The chain of 8 distinct methods, the CPU like interpreter and jem did not change
  (jem +0.02 % instructions with C1). The table above has been measured with the `invokedynamic` form.
- Other garbage collectors, both unconditional compared to both conditional: The sign depends on the scenario
  more than on the collector. ParallelGC: Self recursive chain +21 %, alternating owners -8 %, same owner -8 %.
  ZGC: Self recursive chain +7 %, static chain +10 %, same owner -2 %.
  The current code has been measured with G1 only.

### FREQUENT5 compared to FREQUENT4

In jem both are equal within the noise with C2. With C1 FREQUENT5 needs 0.7 % less instructions (5520 instead of 5561,
FREQUENT3 5572, FREQUENT2 7355, FREQUENT 7545). With C2 FREQUENT2 needs about 7 % and FREQUENT about 16 % more cycles.

Outside of jem the shape of the call stack decides. Cycles per tick with C2:

| Scenario | FREQUENT5 | FREQUENT4 |
|----------|-----------|-----------|
| Self recursive chain, depth 2 | 35 | 26 |
| Self recursive chain, depth 8 | 114 | 118 |
| Self recursive chain, depth 32 | 501 | 596 |
| Depth 32, the leaf interrupts 8 times | 81 | 213 |
| Interrupts at every level, depth 2 | 19 | 11 |
| Interrupts at every level, depth 32 | 35 | 79 |
| Chain of tail calls, depth 32 | 75 | 340 |

FREQUENT5 is 30 to 65 % slower for shallow stacks which are unwound completely at each tick.
It is clearly faster for deep stacks and for stacks which are interrupted repeatedly.
These numbers stem from a run with several JVMs in parallel, so just the big differences count.

### FREQUENT6: One copy per restore point

Idea: FREQUENT5 has one copy per method, which dispatches to its restore code by `frame.method`.
FREQUENT6 has one copy and one continuation per restore point, so the call of the continuation is the dispatch.
The run method keeps its dispatcher, because it is not continued via a continuation.

Estimate before the implementation (2026-12-08, jem idling at the BASIC prompt, about 70 million ticks):
All jem classes have been transformed with FREQUENT5, each copy has been split per restore point
(`GOTO` to the restore code instead of the dispatcher, dead code elimination), and the resumes have been counted
per copy and restore point.

| Restore points | Copies | Bytes of code FREQUENT5 | Bytes of code split | Factor |
|----------------|--------|-------------------------|---------------------|--------|
| 1 | 133 | 3835 | 3835 | 1.00 |
| 2 | 129 | 10176 | 10814 | 1.06 |
| 3 | 3 | 444 | 525 | 1.18 |
| 4 | 4 | 832 | 1138 | 1.37 |
| Total | 269 | 15287 | 16312 | 1.07 |

- About one continuation is called per tick (0.25 per resume of a thread). 44 % of these calls continue a copy with
  at least 2 restore points, all in the CPU: `branchIf` (4 restore points, 14 %), `readWordPC` and the opcode
  `CPU6510$166` (2 restore points, 14 % each).
  Each of them saves the load of `frame.method` and a branch or switch: about 1 instruction per tick.
- 103 copies are continued at 163 restore points, so about 60 more hidden classes for continuations.
- All copies of FREQUENT5 are smaller than the limit for inlining hot methods (325 bytes) already.
- Capturing: The store of `frame.method` is saved, but a copy capturing another restore point than its own
  stores a continuation instead. About equal.

Expectation: No measurable gain for jem. FREQUENT6 can just pay off for hot methods with many restore points.

Implemented (2026-12-10), jem transformed with both strategies (263 classes):

| | FREQUENT5 | FREQUENT6 |
|---|-----------|-----------|
| Copies | 269 | 416 |
| Instructions | 29208 | 29324 (+0.4 %) |
| Bytes of the classes | 616273 | 632243 (+2.6 %) |

Measured with jem idling at the BASIC prompt, instructions of the whole JVM for a fixed number of ticks
(`/usr/bin/time -l`), FREQUENT5 and FREQUENT6 forked in pairs. The machine was under load of other processes,
so cycles and wall time do not count.

| | FREQUENT5 | FREQUENT6 | Difference |
|---|-----------|-----------|------------|
| C1, 100 million ticks, instructions per tick (2 forks each) | 5533.5, 5528.5 | 5529.9, 5527.9 | -0.04 % |
| C1, 200 million ticks, instructions per tick (2 forks each) | 5509.0, 5504.7 | 5507.4, 5499.8 | -0.06 % |
| C2, 300 million ticks, instructions per tick (5 forks each) | 2664, 2690, 2703, 2640, 2683 (mean 2676) | 2663, 2668, 2675, 2642, 2708 (mean 2671) | -0.2 %, forks differ by 2.5 % |

FREQUENT6 needs 2 to 3 instructions per tick less with C1, about as estimated. That is 0.05 %, and with C2 it is
within the noise of the forks. So FREQUENT6 is not measurably faster for jem, for about 3 % more byte code and
about 60 more hidden classes. Its advantage is the simpler copied code (no `frame.method`, no dispatcher).
Synthetic scenarios with hot methods with many restore points have been measured later,
see [FREQUENT3 to FREQUENT6 compared](#frequent3-to-frequent6-compared): FREQUENT6 is slower there.

Tests: All tests of this project pass with FREQUENT6. The default test groups of jem have been run with FREQUENT6:
432 of 448 pass, 16 time out. The timeouts depend on the load of the machine, not on the strategy:
Reruns of the affected classes time out for FREQUENT5 as well, with varying tests
(`cpu_decimal` and `shx-test` time out for both).

### FREQUENT3 to FREQUENT6 compared

Measured 2026-12-10 with commit `c2888a7`, JDK 27, G1, M2 Max. Checksums of the RAM and the state of the CPU after
48 million ticks are identical for all four strategies (idle and BASIC floating point loop),
the sums of all 18 synthetic scenarios too.

#### jem

C2, per tick, 8 forks per strategy and load, 3 measurements of 3 s after 8 s of warm-up per fork:

| | FREQUENT3 | FREQUENT4 | FREQUENT5 | FREQUENT6 |
|---|-----------|-----------|-----------|-----------|
| Instructions, idle, median | 2615 | 2605 | 2597 | 2609 |
| Instructions, BASIC, median | 2624 | 2618 | 2603 | 2613 |
| Instructions, idle, range | 2519 to 2814 | 2602 to 2652 | 2526 to 2809 | 2520 to 2815 |
| Cycles, idle, median (range) | 493 (449 to 525) | 499 (487 to 506) | 495 (466 to 524) | 501 (443 to 531) |
| Cycles, BASIC, median (range) | 507 (503 to 545) | 507 (496 to 546) | 506 (463 to 538) | 513 (460 to 549) |
| Instructions with C1 only, idle (upper cluster) | 5575 | 5560 | 5485 | 5482 |
| Instructions with C1 only, BASIC (upper cluster) | 5573 to 5579 | 5568 to 5570 | 5497 to 5500 | 5496 to 5497 |

- The medians differ by up to 0.8 % (instructions) and 1.6 % (cycles). Forks of the same strategy differ by up to 11 %
  (instructions) and 17 % (cycles), because of the modes of the JIT compiler. So no strategy is measurably faster.
- With C1 FREQUENT5 and FREQUENT6 need 1.4 % less instructions than FREQUENT3 and FREQUENT4.
- All strategies hit the slow mode (about 2810 instructions) in 0 to 2 of 8 forks. FREQUENT4 had none of them for
  idle in this run, but in later runs.

Where the time goes (JFR, `jdk.ExecutionSample` every 1 ms, innermost frame, FREQUENT5, about 30000 samples per load):

| Part | Idle | BASIC |
|------|------|-------|
| VIC | 67 % | 64 % |
| CPU with its bus | 19 % | 22 % |
| Loop of the clock and events | 8 % | 7 % |
| CIAs | 5 % | 5 % |

`VIC.completeSpriteData` alone needs 23 % and `DisplayUnit.updateMainBorder` 14 % of the time (idle).

Cycles per tick of the CPU thread only (`CPU6510.run`, its copies and original methods, the bus), from the share of
the samples times the cycles per tick. 6 forks per strategy and batch, means of three batches:

| | FREQUENT4 | FREQUENT5 | FREQUENT6 |
|---|-----------|-----------|-----------|
| CPU thread | 115, 108, 106 | 109, 103, 111 | 118 (one batch) |
| `run()` | 0 | 41 to 57, mean 47 | 45 to 58, mean 53 |
| Copies | 65 to 77 | 19 to 22 | 21 to 24 |
| Original methods | 1 to 2 | 7 to 11 | 8 to 9 |
| Bus and state | 30 to 47 | 22 to 37 | 31 to 36 |
| For comparison: loop of the clock (`SerialClock.doRun`) | 28 to 44 | 31 to 43 | 41 to 45 |

- FREQUENT4 spends its time in the copies: It enters the call stack again from `run()`, with a dispatch per level
  and an interface call for the opcode.
- FREQUENT5 and FREQUENT6 spend it in `run()`: The call of `Continuation.resume` sees more than 100 classes
  (163 for FREQUENT6). The hidden classes of the continuations have no frames of their own in the samples,
  even with `-XX:+ShowHiddenFrames`, so their share is not separable from `run()`.
- The sums are equal within about ±5 %, which is the difference between the batches. In the only batch with all three
  strategies `run()` needs 18 % more for FREQUENT6 (53.5 instead of 45.3 cycles).
- The loop of the clock needs about as much as the resume of the CPU thread, see `review/ideas.md`.

`VicTest.spriteGap` (spritegap2 and spritegap3), which timed out with FREQUENT6 under load,
passes with FREQUENT6 when run alone (2:14 min for both).

#### Synthetic scenarios

Cycles per tick with C2, medians of 4 forks. The machine was under load of other forks, so differences below
about 10 % do not count. The values of FREQUENT4 and FREQUENT5 match the older ones of
[FREQUENT5 compared to FREQUENT4](#frequent5-compared-to-frequent4).

| Scenario | FREQUENT3 | FREQUENT4 | FREQUENT5 | FREQUENT6 |
|----------|-----------|-----------|-----------|-----------|
| Self recursive chain, depth 2 | 29 | 27 | 29 | 30 |
| Self recursive chain, depth 8 | 125 | 121 | 93 | 97 |
| Self recursive chain, depth 32 | 589 | 570 | 468 | 481 |
| Depth 32, the leaf interrupts 8 times | 204 | 215 | 68 | 68 |
| Interrupts at every level, depth 2 | 10 | 11 | 16 | 25 |
| Interrupts at every level, depth 32 | 70 | 77 | 33 | 40 |
| Chain of tail calls, depth 32 | 342 | 333 | 75 | 76 |
| Chain of 8 distinct methods | 21 | 31 | 117 | 117 |
| Static chain, depth 8 | 116 | 110 | 94 | 97 |
| Chain across objects, alternating owners | 131 | 129 | 131 | 133 |
| Chain across objects, same owner per depth | 138 | 129 | 125 | 135 |
| CPU like interpreter | 37 | 40 | 32 | 33 |
| CPU like interpreter, helper methods inlined by hand | 32 | 31 | 30 | 25 |
| `run()` with interrupts only | 4 | 4 | 4 | 4 |
| Method with 2 restore points, resumed at each in turn | 5 | 5 | 17 | 27 |
| Method with 4 restore points, resumed at each in turn | 7 | 7 | 20 | 26 |
| Method with 8 restore points below a chain of depth 8 | 50 | 49 | 51 | 51 |
| 4 threads of different classes in one JVM | 101 | 113 | 128 | 128 |
| CPU like interpreter next to a VIC like thread, both together | 228 | 229 | 218 | 222 |

The last scenario runs the CPU like interpreter in turn with a thread which executes about 2000 instructions with
regular branches per tick, like the VIC of jem. That thread alone needs 364 cycles per tick, the values are per tick
of each thread, so the CPU like interpreter costs 2 * value - 364: 92, 94, 72 and 80 cycles instead of 32 to 40 alone.
Its row and the rows of the CPU like interpreter and of the method with 2 restore points have been confirmed with
6 forks on the idle machine (FREQUENT4, 5, 6: 39, 32, 32; 229, 218, 222; 5, 17, 26).

- FREQUENT3 and FREQUENT4 are 3 to 5 times faster, when a few distinct methods unwind completely at each tick
  (chain of 8 distinct methods, methods with 2 or 4 restore points): All calls of the copies are direct,
  so C2 inlines them into one block. The self recursive chain of depth 2 is a tie.
- FREQUENT5 and FREQUENT6 are up to 4.5 times faster for deep stacks, repeated interrupts and tail calls,
  because the outer frames stay captured.
- FREQUENT3 is faster than FREQUENT4 for chains returning values (21 instead of 31 cycles, 166 instead of 191
  instructions): The thread is a local there, FREQUENT4 loads `frame.stack` for each return value.
- FREQUENT6 is not faster than FREQUENT5, except for the hand inlined interpreter (25 instead of 30).
  It is slower for methods with several restore points on shallow stacks (27 instead of 17, 25 instead of 16),
  because the call in `run()` sees one class per restore point instead of one per method.
  Next to the VIC like thread it is slower too (222 instead of 218, ranges 218 to 224 and 217 to 218).

### Limits

- The features have been measured before the commits `6d984d2` to `a57fd71`. Just the conditional stores and
  the lazy frame have been measured with `a57fd71` or later.
- The removals under [Removable code](#removable-code) have been evaluated by switches, byte code comparisons and
  usages. None of them has been carried out, so the tests of this project have not been run without that code.
- The raw data, the switches and the synthetic scenarios are not part of this project.
- The comparison of FREQUENT3 to FREQUENT6 has been measured partly under load of other forks and of a test run.
  Instructions do not depend on that, cycles do.
