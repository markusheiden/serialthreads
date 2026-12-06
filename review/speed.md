# Speed review of FREQUENT4 and FREQUENT5

Date: 2026-12-06

Question: Can stores be eliminated or the byte code be shortened in the strategies FREQUENT4 and FREQUENT5,
to reduce the runtime costs?

Method: The code generators have been read, and the transformed byte code of jem has been dumped for both strategies
(`CPU6510`, all its opcode classes and the VIC `DisplayUnit`).
The counts below are from the CPU classes.

None of the gains are measured. Each is expected to be around a percent or less of the time per tick.
The pure shortenings cross no JIT inlining threshold (hot methods are 45 to 151 bytes, the limit is 325 bytes),
so they only reduce the size of the byte code.

## Store eliminations

Ranked by how often they execute in jem.

| # | Strategy | What | Where it runs | Saving |
|---|----------|------|---------------|--------|
| 1 | 5 | `Stack.resume()` and `frame.stack.frame = frame` in `run()` methods containing only interrupts | every tick, in the VIC and probably both CIAs | 1 reference store, 3 loads and a call per component and tick |
| 2 | 4, 5 | Saving `this` and final fields of `this` from the operand stack into `stackObjectN` | about 1 to 2 times per CPU tick (estimate) | 1 reference store per capture; load, `checkcast` and null store per restore |
| 3 | 5 | Eager `frame = previousFrame.next` in methods needing their frame only in capture code | every `read()`, so almost every CPU cycle | 1 load and null check |
| 4 | 4, 5 | Clearing of reference slots after restoring them | every restored reference | 1 reference store each |
| 5 | 4 | `previousFrame.owner = this` in frameless methods whose single tail call is a non-static self call | every call of e.g. `readBytePC` | 1 reference store |
| 6 | 4 | Unused frame fetch when nothing is captured | every `write()` | 1 load and null check |

### 1. `run()` with only interrupts (FREQUENT5)

If `run()` calls no interruptible method other than interrupts, `stack.frame` always equals `stack.first`.
So `Stack.resume()` never loops, and the store of the innermost frame at the interrupt rewrites the same value.
`RunMethodTransformer` could omit both for such run methods.

`DisplayUnit.run()` has exactly this shape. The `run()` of the CIA has not been checked,
its `waitForTick()` is in `AbstractCIA`.

Status: Implemented, see `RunMethodTransformer.callsMethods()`.
In jem the `run()` methods of `DisplayUnit` and `AbstractCIA` each lost their call of `Stack.resume()` and
their store of the innermost frame. `CPU6510.run()` calls methods, so it keeps resuming.

### 2. Values derived from `this` on the operand stack (FREQUENT4 and 5)

Of the 429 reference stack slots restored in the CPU classes:

| Value | Slots |
|-------|-------|
| `this$0` of the opcode classes | 359 |
| `this$0.state` | 62 |
| `this` | 4 |
| `state` | 3 |
| `OPCODES` | 1 |

Causes:

- `this`: `CompactingStackCode.saveStack` just pops a value, if it is held in a *needed* local.
  Local 0 often is not needed anymore after the call, so `this` is stored into the frame anyway.
  Example: `CPU6510.readZeropageIndirectXAddressPC`.
- `this$0`: javac loads it again for every nested call, so `or(read(addr()))` holds it twice on the stack.

Fix:

- Restore `this` with `aload_0` instead of saving it, regardless of whether local 0 is needed.
- Let the analyzer mark values loaded from final fields of `this` (like it marks constants),
  and reload them when restoring instead of saving them.

Status: Implemented for `this` and for values loaded from `this` via a chain of final fields (declared or inherited,
of any class), e.g. `this$0.state`. See `ExtendedValue.isFromThis()`, `ExtendedVerifier`, `CompactingStackCode`
and `IClassInfoCache.isFinalField`.
In the CPU classes of jem the stores of reference stack slots (captures and clearings) dropped from 1021 sites
to none for both strategies. In FREQUENT5 the stores of the owner rose from 151 to 426 sites in return.

Effect per strategy:

- FREQUENT4: Pure win, because copied methods are instance methods, so `this` is always available.
- FREQUENT5: The copied method then needs the owner, so `needsOwner` has to become true for these restore points.
  The frame of the opcodes is shared by all opcodes, so the owner will mostly be stored.
  The net saving is about N-1 reference stores per capture, plus the null stores and the `checkcast`s when restoring.

### 3. Lazy frame fetch (FREQUENT5)

`CPU6510.read()` needs its own frame only in the rarely executed `!ready` loop.
Its hot path just writes to the previous frame, but fetches the frame at the start of the method anyway.
The frame could be fetched in the capture code, if it is used nowhere else.

Status: Implemented for original methods, see `OriginalMethodTransformer.isFrameLazy()`:
If all interruptible method calls of a method are interrupts or tail calls, its frame is used by the capture code
of its interrupts only, so it is fetched there instead of at the start of the method.
In the CPU classes of jem this changes `CPU6510.read()` only. Copied methods get their frame as parameter.

The same applies to FREQUENT3 and FREQUENT4, see `OriginalMethodTransformer.isFrameLazy()` of both strategies.
There tail calls get the frame of the method, so just methods whose interruptible method calls are all interrupts
fetch their frame lazily. In FREQUENT4 the returns of original methods access the thread via the previous frame,
because a lazy frame is not available there.
In the CPU classes of jem (FREQUENT4) `CPU6510` is the only class which changed.

### 4. Clearing of reference slots (FREQUENT4 and 5)

After restoring a reference from the frame, its slot is set to null: 429 sites in the CPU classes.
Fix 2 removes nearly all of them there.
Not clearing the remaining ones means that frames keep stale references until they are overwritten or reset.

### 5. Owner store in frameless methods (FREQUENT4)

A method without an own frame passes its previous frame to its tail call.
If the tail call is a non-static self call, the called method stores the same owner into the same frame,
so the store of the calling method is dead.

Status: Implemented for FREQUENT3 and FREQUENT4, see `MethodTransformer.requiresOwner()` of both strategies.
In the CPU classes of jem the stores of the owner dropped from 305 to 291 sites (FREQUENT4).
The other strategies are not affected: FREQUENT and FREQUENT2 store the owner when capturing only,
FREQUENT5 stores it into the frame of the method itself when capturing, if it is still needed.

### 6. Unused frame (FREQUENT4)

`CPU6510.write()` has a single trailing interrupt and captures nothing, but `needsFrame()` is true anyway.
So the frame is fetched, but never used. FREQUENT5 already avoids this.

Status: Implemented for FREQUENT3 and FREQUENT4, see `MethodTransformer.needsFrame()` of both strategies and
`ThreadCode.capturesFrame`: A method with a single interrupt, which captures nothing, needs no frame.
It still stores its owner, because there is no called method which could do that.
In the CPU classes of jem the frame fetches dropped from 582 to 578 sites (FREQUENT4): `write()` and one more method,
each in the original and the copied method. The leftover `aload_3; astore 4` is listed under byte code shortening.

## Byte code shortening

Size only, no effect on the JIT compiler expected.

- Conditional stores of `owner` and `continuation` (FREQUENT5):
  The unconditional form saves 13 bytes at each of the 446 continuation sites, and 8 bytes per owner site.
  Frames are shared per depth by different methods, so below depth 1 the comparison mostly fails anyway.
  The benchmark showed no gain for the conditional form (-0.5 ± 1.0 ns/tick).
  Recommendation: Revert to unconditional stores. This answers the TODO in `MethodTransformer.captureContinuation`.
- `goto` to the next instruction: 125 sites in FREQUENT5, 36 in FREQUENT4.
  It is generated by the restore code dispatcher for a single restore point.
  A peephole in `DeadCodeEliminator` saves 3 bytes each.
- Default case "Invalid method pointer" of the restore code dispatcher:
  11 bytes at 145 sites (FREQUENT5) and 239 sites (FREQUENT4).
  For two restore points an `ifeq` could replace the `tableswitch`.
- Leftovers: `aload_1; astore_2` for unused frames, `getfield previous` twice in a row in copied methods
  of FREQUENT5, and `swap` before storing the return value of trailing interrupts.

## In jem

`OPCODES[readBytePC()].execute()` in `CPU6510.execute` saves the `OPCODES` array for every fetch of an opcode:
One reference store when capturing, and a load, a `checkcast` and a null store when restoring.
The variant `var b = readBytePC(); OPCODES[b].execute();` should leave nothing on the stack at this restore point.
This has not been verified by a dump.

## Not worth pursuing

- Return values via the frame, the stores of `frame.method` and the `checkcast` of the owner:
  Inherent to the protocol or already tested without gain.
- The megamorphic call of `continuation.resume` in FREQUENT5:
  Probably the bigger fixed cost per tick, but a question of the design, not of stores.

## Open issues

As of 2026-12-06.

### Store eliminations

| # | Strategy | Status |
|---|----------|--------|
| 1 | 5 | Implemented |
| 2 | 4, 5 | Implemented, leftovers see below |
| 3 | 3, 4, 5 | Implemented |
| 4 | 4, 5 | Open. No sites are left in the CPU classes after fix 2, other classes have not been counted |
| 5 | 3, 4 | Implemented |
| 6 | 3, 4 | Implemented |

- 4: Without the clearing, frames keep stale references until they are overwritten or reset.

Leftovers of fix 2:

- Constructors are not marked by `ExtendedAnalyzer.init()`. This is no issue:
  Constructors are never transformed and may not call interruptible methods (see `AbstractTransformer.transform`),
  so they never capture anything.
- The owner is stored at more sites in FREQUENT5 now (426 instead of 151).
  Resolved: The owner is stored unconditionally now, see `MethodTransformer.captureContinuation`.
  This has not been benchmarked again, it relies on the benchmark of the conditional form mentioned
  under byte code shortening.

### Byte code shortening

The owner and the continuation are stored unconditionally in FREQUENT5 now, see `MethodTransformer.captureContinuation`
and `ThreadCode.setContinuation`. This has not been benchmarked again.
Not started: `goto` to the next instruction,
the default case of the restore code dispatcher and the leftovers.

### Verification

- No benchmark has been run after fix 2, so its effect on the runtime is unknown:
  `./gradlew c64Benchmark` in jem, with `-Dserialthreads.strategy=FREQUENT4` too.
- The default tests of jem have been run with the first version of fix 2 only.
  With the final version (chains of final fields) just `CpuTest` and `KDormannTest` have been run, for both strategies.
  Fixes 5 and 6 have been tested with the same two tests (FREQUENT4).
- The long-running tests of jem (`CiaTest`, `AsapTest`, `BclarkTest`, `ShxyTest` and others) end with timeouts.
  These occur without fix 2 too (7 timeouts without, 5 with fix 2), their cause is unknown.
- Fix 1 has been tested with the groups cpu, vic, clock and none of jem (FREQUENT5):
  5 of 254 tests ended with timeouts, `KDormannTest` and `BclarkTest` of these pass when run on their own.
- Fix 3 has been tested with the groups cpu, cia and none of jem (FREQUENT5), under heavy load of the machine:
  17 of 373 tests ended with timeouts. The 4 CPU tests of these (`KDormannTest`, `BclarkTest`, `ShxyTest`, `AsapTest`)
  pass when run on their own. `CiaTest` on its own passes 91 of 93 tests with fixes 1 and 3, and without both:
  `cia15` and one of the TOD tests (`hzsync2` with, `fix-min` without the fixes) end with timeouts.
  `CiaNewTest` has not been rerun.
- Fix 3 for FREQUENT3 and FREQUENT4 has been tested with `CpuTest` and `KDormannTest` of jem, which pass for both.
  `KDormannTest` ended with a timeout in a first run with FREQUENT4 under heavy load of the machine.
- The hint for `OPCODES[readBytePC()].execute()` in jem has not been verified by a dump.
