# Speed review of the transformers

Date: 2026-12-06, state of the code: commit `a57fd71`.

Questions:

- Which features of the transformers have no or a negative effect on the runtime of the transformed code?
- What can be removed without a loss of performance, to reduce the complexity?
- Where can the transformed code still get faster, and what should be done next?

Fixed issues are not listed here anymore, see the history of this file for them.

## Result

- No feature of FREQUENT4 and FREQUENT5 has a negative effect, except the clearing of references, which is a cost by
  design. The measured gain of each feature is listed under [Features](#features).
- One removal of today costs performance: The unconditional store of the continuation in FREQUENT5.
- The transformed code of jem is close to its limit: None of the remaining ideas gains more than 0.1 % there.
  About 6 % of the instructions of a tick of jem are caused by the serial threads at all (estimate, see below).
- About 200 lines of small features can be removed without a measurable loss of performance.
  All strategies are kept, the old ones too.

## What to do next

Ranked by impact. "Measured" means measured with a prototype in a copy of this project, see [Method](#method).

| # | What | Effect | Effort |
|---|------|--------|--------|
| 1 | Store the continuation conditionally again (FREQUENT5) | Measured: Stable call chains 4 to 16 % faster, jem unchanged | Small, revert of a part of `940fcf5` / `a57fd71` |
| 2 | Small removals, see [Removable code](#removable-code) | About 200 lines, no measurable loss | Small each |
| 3 | `StackFrame.nextFrame()` instead of the inlined null check | Measured: Byte code 3 % smaller, simpler generator, speed unchanged to slightly better | Small |
| 4 | Speed of jem: Look outside of the transformers | Up to 8 % by the slow mode of the JIT compiler alone | Unknown |

## Open issues

### Runtime of the transformed code

#### 1. Conditional store of the continuation (FREQUENT5)

Since `940fcf5` / `a57fd71` the owner and the continuation are stored unconditionally when capturing.
The unconditional store of the owner is fine, the one of the continuation is not.

Prototype on top of `a57fd71`: `if (frame.continuation != continuation) frame.continuation = continuation`,
the owner stays unconditional. Cycles per tick with C2 and G1, compared to `a57fd71`:

| Scenario | Conditional continuation |
|----------|--------------------------|
| Self recursive chain, depth 8 | -15 % |
| Static chain, depth 8 | -16 % |
| Chain across objects, same owner per depth | -7 % |
| Chain of 8 distinct methods | -4 % (p = 0.06) |
| Chain across objects, alternating owners per depth | -2 % |
| CPU like interpreter | 0 % |
| jem, idle / BASIC | not significant, +0.06 % instructions with C1 |

- The condition helps, when the same method is captured again and again at the same depth of the stack.
  jem does not do that: Its frames are shared by many methods (opcodes), so the condition mostly fails.
- The byte code of jem grows by 7 % (5700 bytes, 13 bytes per site). No method crosses an inlining limit by that.
- The unconditional owner should stay: Its conditional form was 8 % slower for alternating owners,
  neutral otherwise, and it raised `CPU6510.branchIf` of jem to 356 bytes, so C2 did not inline it
  ("hot method too big", the limit is 325 bytes).
- Details of the measurements before the removal: [Conditional stores](#conditional-stores-of-the-owner-and-the-continuation-frequent5).

#### 2. `StackFrame.nextFrame()`

Each method with a frame starts with `frame = previousFrame.next; if (frame == null) frame = previousFrame.addFrame()`,
11 bytes of inlined byte code. A method `StackFrame.nextFrame()` containing this needs 4 bytes at the call site
and removes the branch from `ThreadCode.getNextFrame`.

Prototype: The byte code of jem shrinks by 3 % (2422 bytes, 269 methods). Instructions per tick of jem with C1:
±0.03 %. Cycles with C2: jem not significant, synthetic chains 0 to -5 %.
So this is a simplification without a loss, not a speed-up.

#### 3. Clearing of references

After restoring a reference from a frame, its slot is set to null. The same applies to reference return values.
This is a cost by design: -1 to -7 % for slots and -4 to -7 % for return values in scenarios which save references.
jem has no such sites in the transformed classes anymore.
Without the clearing, frames keep references until they are overwritten or reset.
So this is a decision about the retention of objects, not just about speed.

#### 4. Evaluated without a gain

- Interruptible methods which never interrupt: 10 methods of `CPU6510` (`load`, `nop`, `lax`, `anc`, `alr`, `arr`,
  `las`, `lxa`, `sax`, `xaa`, about 150 call sites) are annotated with `@Interruptible`, but contain no interrupt.
  Prototype without these annotations: The byte code shrinks by 1984 bytes, but the instructions per tick change
  by ±0.02 % only. So detecting such methods in the transformer is not worth it.
  The annotations may be removed in jem for clarity.
- Methods which always interrupt (e.g. `CPU6510.read`): Their callers could omit the check of the returned flag
  and the code after the call in original methods. Not prototyped. Estimate: One well predicted branch
  per call, at most 0.03 % of a tick of jem, and smaller original methods. It needs an analysis across methods.
- Return values via the frame, the stores of `frame.method`, the `checkcast` of the owner in copied methods and
  the megamorphic call of `continuation.resume` (FREQUENT5): Inherent to the protocol.

#### 5. Limit for jem

A tick of jem needs about 2600 instructions with C2. A `run()` with interrupts only needs about 13 instructions
per tick (VIC and both CIAs), the CPU like interpreter about 130 including its own work.
So at most about 170 instructions per tick (6 %) are caused by the serial threads, and the remaining ideas above
address a small part of it. More speed for jem has to come from jem itself or from the JIT compiler:

- jem runs in a fast (about 2600 instructions per tick) or a slow mode (about 8 % more), depending on the JVM.
  The cause is unknown. `-XX:TypeProfileWidth=4` and `-XX:-TieredCompilation` did not change that.
- Without on stack replacement (`-XX:-UseOnStackReplacement`) the benchmark of jem needs 40 % more instructions
  and 80 % more cycles per tick. So the loop of the clock depends on the quality of its OSR compilation.
  This has not been investigated further.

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

Size only. Not started, the counts are from the CPU classes of jem before the latest commits.

- `goto` to the next instruction: 125 sites in FREQUENT5, 36 in FREQUENT4.
  It is generated by the restore code dispatcher for a single restore point.
  A peephole in `DeadCodeEliminator` saves 3 bytes each.
- Default case "Invalid method pointer" of the restore code dispatcher:
  11 bytes at 145 sites (FREQUENT5) and 239 sites (FREQUENT4).
  For two restore points an `ifeq` could replace the `tableswitch`.
- Leftovers: `aload_1; astore_2` for unused frames, `getfield previous` twice in a row in copied methods
  of FREQUENT5, and `swap` before storing the return value of trailing interrupts.
- In original methods of FREQUENT5 each restore point stores the owner and the continuation.
  At runtime just one of them is executed per call, so this is size only.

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

Measured before the removal of both conditions. Cycles per tick with G1, compared to the conditional stores.
Positive values are slower. "Both removed" is the switch in the copy, "Commit `a57fd71`" is this project.

| Scenario | Both removed | Commit `a57fd71` |
|----------|--------------|------------------|
| Self recursive chain, depth 8 | +16 % | +13 % |
| Static chain, depth 8 | +18 % | +18 % |
| Chain of 8 distinct methods | +8 % | +8 % |
| Chain across objects, alternating owners per depth | -7 % | -7 % |
| Chain across objects, same owner per depth | +2 % (not significant) | 0 % |
| CPU like interpreter | +2 % (not significant) | +2 % (not significant) |
| jem, idle / BASIC | -0.7 % / -0.6 % (not significant) | -0.6 % / +0.6 % (not significant) |

- Other garbage collectors: The sign depends on the scenario more than on the collector.
  ParallelGC: Self recursive chain +21 %, alternating owners -8 %, same owner -8 %.
  ZGC: Self recursive chain +7 %, static chain +10 %, same owner -2 %.
- The effect is not additive: In the self recursive chain each store on its own is neutral, only both together
  cost 16 %. In the static chain, which has no owner, the store of the continuation alone costs 16 %.
  The cause is unknown.
- The owner alone: Its unconditional store is neutral for the self recursive chain and 8 % faster
  for alternating owners.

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

### Limits

- The features have been measured before the commits `6d984d2` to `a57fd71`. Just the conditional stores,
  the lazy frame and the prototypes have been measured with `a57fd71`.
- The removals under [Removable code](#removable-code) have been evaluated by switches, byte code comparisons and
  usages. None of them has been carried out, so the tests of this project have not been run without that code.
- The raw data, the switches and the synthetic scenarios are not part of this project.
