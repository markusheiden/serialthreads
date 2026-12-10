# Ideas for faster strategies

Date: 2026-12-10, state of the code: commit `c2888a7`. The measurements of the existing strategies are in
`review/speed.md`, see "FREQUENT3 to FREQUENT6 compared" there. This file lists ideas beyond them.

Each idea has been evaluated with a prototype in a copy of this project, nothing of it is part of the project.
All prototypes result in the same checksums as the existing strategies: RAM and state of the CPU of jem after
48 million ticks (idle and BASIC floating point loop), and the sums of the synthetic scenarios.
They have not been run with the tests of this project or of jem.

## Result

| # | Idea | Effect | Verdict |
|---|------|--------|---------|
| 1 | [Chained resume](#1-chained-resume) on top of FREQUENT5 | 15 to 58 % faster in 5 of 18 synthetic scenarios, 20 % slower in one, nothing for jem | Candidate for a new strategy |
| 2 | [Chained resume](#1-chained-resume) on top of FREQUENT6 | 7 to 58 % faster than FREQUENT5 in 11 of 18 synthetic scenarios, slower next to other threads | Just for deep or recursive stacks |
| 3 | [Inlining of interruptible callees](#2-inlining-of-interruptible-callees) | Upper bound 6 to 22 % for a CPU like interpreter alone, nothing next to other threads | Not for jem |
| 4 | [Precomputed continuation](#3-precomputed-continuation) | 16 % slower for a CPU like interpreter alone, nothing for jem | Rejected |
| 5 | [Trailing interrupts for FREQUENT4](#4-trailing-interrupts-for-frequent4) | 0.05 to 0.1 % of the instructions of jem | Rejected |
| 6 | Outside of the strategies: [One call site per component](#5-loop-of-the-clock-of-jem) in the loop of the clock of jem | 9 % less instructions, 3.5 to 11 % less cycles for jem | Do it, in jem |

- No idea for a strategy makes jem measurably faster: The transformed code is about a fifth of a tick of jem,
  and its main cost is the one call of `Continuation.resume` per tick in `run()`, which none of the ideas removes.
- The biggest gain for jem is in its clock, not in the transformers.

## Where the time of the lazy strategies goes

Background for the ideas, from the profiles of jem in `review/speed.md`:

- The CPU thread needs 103 to 111 of about 500 cycles per tick with FREQUENT5. 41 to 57 of them are spent in `run()`:
  the loop continuing the frames, and the call of `Continuation.resume` with more than 100 classes.
- A CPU like interpreter alone needs 32 cycles per tick with FREQUENT5. Next to a thread which executes about
  2000 instructions with regular branches per tick, it needs 72. So most of the cost in jem is not the instructions of
  the resume, but that its call is not predictable after the code of the other components.
  This has been concluded from these numbers, branch mispredictions have not been counted.
- So the call of `Continuation.resume` in `run()` is the cost to address. Ideas 1 to 3 do not touch it,
  idea 4 tried to and failed.

## 1. Chained resume

Idea: A copy which exits normally calls the continuation of its caller on its own, instead of returning to the loop
in `run()`, which calls it:

```
// Copy, at each return (after storing the return value into the previous frame):
return frame.previous.continuation.resume(frame.previous);

// run():
resumed = frame.stack.frame;
if (resumed != frame && resumed.continuation.resume(resumed)) return;
```

- The first frame gets a continuation which returns false, so the chain ends at `run()`.
- A tail call of a copy continues the chain too, if the called method was not interrupted.
- Each copy has a call site of its own. So the JIT compiler sees the callers of this method only, instead of
  all continuations of the thread at the one call site in `run()`, and inlines the chain, if there are one or two.
- The depth of the Java stack is at most twice the depth of the captured stack.

Prototype: About 40 lines. `Continuation.DONE`, set by `Stack` for the first frame. `ThreadCode.resume` without a loop.
`CopyMethodTransformer.methodReturn` of FREQUENT5 and FREQUENT6 for the returns of `false`.

Cycles per tick with C2, medians of 4 forks, measured under load of other forks.
FREQUENT3 to FREQUENT6 are the values of `review/speed.md`:

| Scenario | FREQUENT3 | FREQUENT4 | FREQUENT5 | FREQUENT6 | FREQUENT5 chained | FREQUENT6 chained |
|----------|-----------|-----------|-----------|-----------|-------------------|-------------------|
| Self recursive chain, depth 2 | 29 | 27 | 29 | 30 | 35 | 27 |
| Self recursive chain, depth 8 | 125 | 121 | 93 | 97 | 92 | 81 |
| Self recursive chain, depth 32 | 589 | 570 | 468 | 481 | 471 | 437 |
| Depth 32, the leaf interrupts 8 times | 204 | 215 | 68 | 68 | 66 | 60 |
| Interrupts at every level, depth 2 | 10 | 11 | 16 | 25 | 16 | 16 |
| Interrupts at every level, depth 32 | 70 | 77 | 33 | 40 | 32 | 32 |
| Chain of tail calls, depth 32 | 342 | 333 | 75 | 76 | 77 | 78 |
| Chain of 8 distinct methods | 21 | 31 | 117 | 117 | 49 | 50 |
| Static chain, depth 8 | 116 | 110 | 94 | 97 | 92 | 83 |
| Chain across objects, alternating owners | 131 | 129 | 131 | 133 | 123 | 120 |
| Chain across objects, same owner per depth | 138 | 129 | 125 | 135 | 131 | 116 |
| CPU like interpreter | 37 | 40 | 32 | 33 | 30 | 30 |
| CPU like interpreter, helper methods inlined by hand | 32 | 31 | 30 | 25 | 30 | 25 |
| Method with 2 restore points, resumed at each in turn | 5 | 5 | 17 | 27 | 13 | 14 |
| Method with 4 restore points, resumed at each in turn | 7 | 7 | 20 | 26 | 17 | 19 |
| Method with 8 restore points below a chain of depth 8 | 50 | 49 | 51 | 51 | 33 | 33 |
| 4 threads of different classes in one JVM | 101 | 113 | 128 | 128 | 111 | 107 |
| CPU like interpreter next to a VIC like thread, both together | 228 | 229 | 218 | 222 | 219 | 222 |

Confirmed with 6 forks on the idle machine (FREQUENT5, FREQUENT5 chained, FREQUENT6 chained): CPU like interpreter
32, 29, 29. Next to a VIC like thread 218, 219, 222. Self recursive chain of depth 2: 27, 35, 25.
Method with 2 restore points: 17, 13, 14.

jem, idle:

| | FREQUENT5 | FREQUENT5 chained | FREQUENT6 | FREQUENT6 chained |
|---|-----------|-------------------|-----------|-------------------|
| Instructions per tick with C1 | 5485 | 5486 to 5489 | 5482 | 5491 |
| Instructions per tick with C2, median of 8 forks | 2597 | 2598 | 2609 | 2605 |
| Cycles per tick with C2, median of 8 forks (range) | 495 (466 to 524) | 506 (446 to 533) | 501 (443 to 531) | 501 (486 to 534) |

- On top of FREQUENT5: 15 to 58 % faster for the chain of 8 distinct methods, the methods with 2, 4 and 8 restore
  points and 4 threads of different classes. 20 % slower for the self recursive chain of depth 2
  (35 instead of 29 cycles, 222 instead of 181 instructions): The copy calls itself via its continuation,
  which C2 inlines for one level of the recursion only. Neutral otherwise.
- On top of FREQUENT6: 7 to 58 % faster than FREQUENT5 in 11 of 18 scenarios. It fits to the copies per restore point:
  The copy continuing after a call is small (20 instead of 68 instructions of byte code for the self recursive chain)
  and the chain of these copies gets inlined. It repairs the weakness of FREQUENT6 for shallow stacks
  (16 instead of 25, 14 instead of 27). But next to a VIC like thread it stays slower than FREQUENT5, like FREQUENT6
  without it (222 instead of 218, ranges 219 to 224 and 217 to 218).
- jem: Nothing. On average 1.03 continuations are called per tick, so there is nearly nothing to chain.
- FREQUENT3 and FREQUENT4 stay 2 to 3 times faster for stacks which unwind completely at each tick
  (21 and 31 instead of 49 cycles, 5 instead of 13).

Verdict: A new strategy on top of FREQUENT5 is the safe variant, it never loses next to other threads.
On top of FREQUENT6 it is the fastest lazy strategy for deep and recursive stacks in isolation.

## 2. Inlining of interruptible callees

Idea: Inline statically bound interruptible methods (private, final, static) into their callers before the
transformation. Fewer frames are captured, and a method is not continued just to return to its caller.
The copies get more restore points, which fits to FREQUENT6.

Prototype: None for the byte code. The upper bound has been measured with a CPU like interpreter whose helper methods
(`read`, `write`, `readPC`, `operand`) have been inlined by hand into the opcodes and into `run()`.

| Cycles per tick | FREQUENT3 | FREQUENT4 | FREQUENT5 | FREQUENT6 | FREQUENT6 chained |
|-----------------|-----------|-----------|-----------|-----------|-------------------|
| CPU like interpreter | 37 | 39 | 32 | 32 | 29 |
| Helper methods inlined by hand | 32 | 31 | 29 | 26 | 26 |
| CPU like interpreter next to a VIC like thread, both together | 228 | 229 | 218 | 222 | 222 |
| Helper methods inlined by hand, next to a VIC like thread | 222 | 221 | 221 | 223 | 225 |

- Alone: FREQUENT4 gains 20 %, FREQUENT6 19 %, FREQUENT5 9 % at most.
- Next to a VIC like thread the gain is gone for FREQUENT5 and FREQUENT6. Just FREQUENT4 gains (229 to 221).
- jem: The helper methods of `CPU6510` end with trailing interrupts or tail calls already, so with FREQUENT5 a helper
  is continued for about 3 % of the ticks only.
- An implementation needs an inliner for the byte code, which handles calls of methods of other classes too
  (the opcodes of jem call methods of their outer class).

Verdict: Not for jem. Maybe for programs with FREQUENT4 and many small interruptible helper methods.

## 3. Precomputed continuation

Idea: The target of the call of `Continuation.resume` in `run()` depends on 6 loads in a row
(`this.$$frame$$.stack.frame.continuation`, its class, its vtable). If the call is mispredicted, these loads delay
the correction. So `run()` stores the continuation of the frame to resume at into a field of the runnable,
whenever it returns after an interrupt, and calls it from there: 3 loads in a row.

Prototype: About 80 lines. A field `$$next$$` of the runnable, `RunMethodTransformer` of FREQUENT5 and FREQUENT6.

| | FREQUENT5 | With precomputed continuation |
|---|-----------|-------------------------------|
| jem, cycles per tick of `run()`, mean of 6 forks (range) | 48.7 (40.9 to 56.5) | 41.3 (37.4 to 52.0) |
| jem, cycles per tick of the CPU thread, mean of 6 forks | 103.4 | 100.8 |
| CPU like interpreter, cycles / instructions per tick | 32 / 113 | 37 / 132 |
| CPU like interpreter next to a VIC like thread, both together | 220 | 219 |
| Self recursive chain, depth 8 | 95 | 93 |
| 4 threads of different classes in one JVM | 126 | 130 |

- jem: `run()` needs 15 % less, but the CPU thread just 2.5 % less, which is within the noise of ±3 %.
- Alone the CPU like interpreter gets 16 % slower: The call is predicted there, and the additional store costs.
- The same for FREQUENT6 (CPU like interpreter 37 instead of 33) and combined with the chained resume (36 instead of 29).

Verdict: Rejected. The cost of the call in `run()` is not caused by the loads before it.

## 4. Trailing interrupts for FREQUENT4

Idea: An interrupt directly followed by the return of a local, a constant or nothing stores the return value into the
thread already when interrupting, and captures no frame. Its restore code just returns.
Other than the trailing interrupts of FREQUENT5 the method is still called again when restoring,
so this fits to the eager restore. `review/speed.md` and `CLAUDE.md` list the variant which skips the call as rejected.

Prototype: About 60 lines in `MethodTransformer` of FREQUENT4.

| | FREQUENT4 | With trailing interrupts |
|---|-----------|--------------------------|
| jem, idle, instructions per tick with C1 | 5558 to 5563 | 5552 to 5558 |
| jem, BASIC, instructions per tick with C1 | 5563 to 5570 | 5562 to 5567 |
| jem, idle, cycles per tick with C2, median of 8 forks | 499 | 502 |
| CPU like interpreter, cycles / instructions per tick | 40 / 147 | 38 / 144 |
| Chain of 8 distinct methods | 31 / 191 | 31 / 191 |

Verdict: Rejected. 0.05 to 0.1 % of the instructions of jem, like the frameless interrupts.

## 5. Loop of the clock of jem

Not a strategy, but the biggest gain which has been found. The loop of `SerialClock` of jem calls all components at
one call site:

```java
for (var runnable : components) {
    runnable.run();
}
```

This call site sees 3 classes (CPU, VIC, CIA), so the JIT compiler calls `run()` via the interface, 4 times per tick.
`SerialClock.doRun` needs 28 to 44 of about 500 cycles per tick, about as much as the resume of the CPU thread.
With one call site per component each call site sees one class:

```java
startTick();
c0.run();
c1.run();
c2.run();
c3.run();
```

Prototype: A clock in the benchmark, for 4 components, with the same check for a stop request as `SerialClock`.
C2 inlines `CPU6510.run` and `AbstractCIA.run` (twice) into the loop then (`-XX:+PrintInlining`).

jem, cycles / instructions per tick with C2, medians of 6 forks:

| | Loop | One call site per component | Cycles | Instructions |
|---|------|-----------------------------|--------|--------------|
| FREQUENT4, idle | 491 / 2602 | 435 / 2363 | -11 % | -9 % |
| FREQUENT5, idle | 491 / 2596 | 457 / 2371 | -7 % | -9 % |
| FREQUENT6, idle | 496 / 2605 | 452 / 2365 | -9 % | -9 % |
| FREQUENT4, BASIC | 511 / 2642 | 461 / 2377 | -10 % | -10 % |
| FREQUENT5, BASIC | 490 / 2607 | 473 / 2385 | -3.5 % | -9 % |
| FREQUENT6, BASIC | 512 / 2613 | 483 / 2390 | -6 % | -9 % |

- With this loop FREQUENT4 is ahead of FREQUENT5 and FREQUENT6 by about 4 % (435 instead of 457 and 452 cycles for
  idle, 461 instead of 473 and 483 for BASIC). This stems from 6 forks, whose ranges overlap for idle, so it is tentative.
  It has to be measured again, before the default strategy of jem is chosen for such a clock.
- Measured with `clock.run(ticks)` only. The endless `doRun()` is compiled by on stack replacement,
  which has not been measured.
- The number of components is not fixed, so the clock needs a loop per number of components or a fallback.
- For this library: Executors which call `run()` of runnables of different classes at one call site pay for it.
  The transformers cannot change that, because executors are not transformed.

## Not evaluated

- The slow mode of the JIT compiler of jem is inside the VIC (`VIC.completeSpriteData`), see `review/speed.md`.
  It costs more than all differences between the strategies, but it is not a matter of this library.
- A mix of eager and lazy restore (calling the copies of statically bound callees directly, continuations for the
  rest): The measurements show no winner between both, the shape of the call stack decides. For jem it would add
  a dispatch per tick and save a continuation for about 3 % of the ticks.
- A limit for the copies of FREQUENT6: A method with `k` restore points in a row gets about `k²/2` times its code,
  one with a loop around them about `k` times. Above a limit (restore points times size of the method) such a method
  could fall back to the layout of FREQUENT5, one copy with a dispatcher by `frame.method`. Both layouts can coexist,
  because `run()` just calls continuations. Not needed for jem: Its methods have at most 4 restore points, and the
  code of all copies grows by 7 % only.
- Copies per restore point for `run()` too: `run()` of FREQUENT6 still continues itself by a dispatcher by
  `frame.method`, because it is not continued via a continuation. Splitting it replaces a `switch` inside of the
  method by a call via the vtable, for each tick of each thread. The VIC and the CIAs of jem consist of `run()` only,
  so a loss is more likely than a gain.
