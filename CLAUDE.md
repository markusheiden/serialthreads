# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Commands

```shell
./gradlew build                                          # build and test
./gradlew test                                          # run tests
./gradlew test --tests "org.serialthreads.SomeTest"     # run a single test class
./gradlew publishToMavenLocal                           # publish to ~/.m2
./gradlew wrapper                                       # update wrapper from libs.versions.toml
```

Note: `tasks.test` has `ignoreFailures = true`, so test failures do not fail the build.

The `performanceTest` source set (`src/test/performance/`) has no associated Gradle task and cannot be run via Gradle.

## Architecture

This library enables **cooperative multitasking** (many "serial threads" on one OS thread) by capturing and restoring Java call stacks via bytecode transformation at load time.

### User-facing API (`org.serialthreads`)

- `@Interruptible` — marks a method whose execution can be suspended (call stack captured)
- `@Interrupt` — marks a method whose call site is replaced with an actual interrupt point
- `@Executor` — marks executor methods (entry points that drive the serial threads)
- `IRunnable` — interface implemented by serial thread code (like `Runnable`)
- `SerialThreadManager` / `SimpleSerialThreadManager` — manage and run a set of serial threads cooperatively

### Transformation pipeline

Bytecode transformation is triggered at class load time by either:
- **`Agent`** (`org.serialthreads.agent`) — a JVM `-javaagent` that hooks into instrumentation; registered as `Premain-Class` and `Agent-Class` in the jar manifest
- `ITransformer` / `AbstractTransformer` — core ASM-based transformer; reads class bytes, detects interruptible methods via `IClassInfoCache`, rewrites bytecode

`IClassInfoCache` has two implementations:
- `ClassInfoCacheReflection` — used by the agent (live class hierarchy via reflection)
- `ClassInfoCacheASM` — used in tests (class hierarchy from raw bytecode)

### Strategies (`org.serialthreads.transformer.strategies`)

Six strategies trade off between code size and performance; `FREQUENT5` is the default (`Strategies.DEFAULT`), the system property `serialthreads.strategy` (e.g. `FREQUENT4`) overrides it. Strategies are looked up by their names via `Strategies.byName()`; `@Transform(strategy = "FREQUENT4")` selects the strategy of a test, without it the test uses `Strategies.DEFAULT`. Each strategy lives in its own subpackage and provides:
- `OriginalMethodTransformer` — rewrites the original method to save state on interrupt
- `CopyMethodTransformer` — generates a copy of the method used to restore state
- `RunMethodTransformer` — transforms the top-level `run()` method
- `MethodTransformer` — shared method-level transformation logic

The transformation makes code unreachable (the code following an interrupt in an original method, the code preceding the first restore point in a copy). `AbstractTransformer` removes it from all transformed methods via `DeadCodeEliminator`, otherwise the class writer would replace it by `NOP`s and an `ATHROW`.

`FREQUENT` to `FREQUENT4` restore the whole call stack on resume: each method calls the copy of the method it has been interrupted in. `FREQUENT3` and `FREQUENT4` pass return values via the thread (`Stack.returnXXX`), because their methods return, whether they have been interrupted.

`FREQUENT5` restores the call stack lazily: each captured frame holds a continuation (`StackFrame.continuation`, a `Continuation`), which calls the static copy of its method. The capture code loads it as a dynamic constant (`ldc`), whose bootstrap method `Continuation.bootstrap` generates one small hidden subclass of `Continuation` per copied method which is actually captured (class file API of the JDK, so JDK 24 or higher is needed at runtime). `Continuation` is an abstract class instead of an interface, because its `resume` is called with many different types: such a call via the vtable is measurably faster than via the itable (6 to 14% fewer instructions for synthetic call chains), so lambdas are no option. `run()` contains a loop (`ThreadCode.resume`), which continues just the innermost captured frame (`Stack.frame`) and continues the frame of the caller not until the callee exits. The loop is generated into each `run()` instead of being a shared method, because the JIT compilers profile the continuation types per call: 4 threads of different classes in one JVM need 28% fewer instructions with both changes together. Copies are private static methods `boolean (StackFrame)`, which restore `this` from `StackFrame.owner`. The owner is just captured and restored at restore points after which `this` is still used. Tail calls pass the previous frame, so the callee reuses the frame of its caller and the caller is skipped on resume. Trailing interrupts (an interrupt directly followed by the return of a local, a constant or nothing) store the return value right away and make the previous frame the frame to resume at, so the method is not continued just to return. Return values are passed via the frame of the caller (`StackFrame.returnXXX`) instead of the thread: the callee stores its return value into the frame it has been called with.

`FREQUENT6` is `FREQUENT5` with one copy and one continuation per restore point (`name$$desc$$<position>`) instead of one per method: the continuation of a frame tells where to continue its method, so the copies need neither a restore code dispatcher nor `StackFrame.method`. Each copy starts with a jump to its restore code, the code which is not reachable from there is removed as dead code. Original methods store the continuation of the captured restore point conditionally. A copy stores nothing when capturing its own restore point (its frame still holds its continuation) and stores the continuation of any other restore point unconditionally (`ThreadCode.setChangedContinuation`). `run()` is not continued via a continuation, so it keeps its dispatcher and `StackFrame.method`.

### Performance of the strategies

All numbers are measured with jem (`./gradlew c64Benchmark`: C64 idling at the BASIC prompt, ns per clock tick, lower is better). Single runs of the same code differ by up to 6 ns/tick and the first run of a series tends to be faster, so compare variants only by several alternating rounds (jars of both variants, order swapped each round) and judge by the mean difference and its standard error.

| Strategy | ns/tick (mean of 10 alternating rounds) |
|---|---|
| `FREQUENT3` | 144.5 |
| `FREQUENT4` | 147.2 |
| `FREQUENT5` | 150.7 |

`FREQUENT5` is about 4% slower than `FREQUENT3` (6.2 ± 1.0 ns/tick) and 2% slower than `FREQUENT4` (3.5 ± 0.9 ns/tick) for jem, though it generates the least code (about 12% fewer instructions than `FREQUENT4`). Its lazy restore can only pay off for deep call stacks whose outer frames stay captured over many interrupts. jem has none of them: just the CPU has frames below `run()` at all, and on average 0.25 continuations are called per resume. The call of a continuation is an interface call, which the JIT compiler just inlines, if its call site in `Stack.resume()` sees at most two receivers or one receiver with at least 90% of the calls; with jem it sees more than 100 (one per opcode class).

`FREQUENT6` is not measurably faster than `FREQUENT5` for jem (instructions per tick: -0.05% with C1, -0.2% with C2 at 2.5% noise between forks), because just 44% of the called continuations belong to methods with more than one restore point and each of them just saves a field load and a branch. It generates 416 instead of 269 copies (0.4% more instructions, 2.6% bigger classes) and about 60 more hidden classes. It may pay off for hot methods with many restore points, which has not been measured. See `review/speed.md`.

Optimizations and their measured effect:

| Optimization | Strategies | Effect for jem |
|---|---|---|
| Dead code elimination | all | about 20% fewer instructions, speed not measurably changed |
| Removing the load of the owner of an interrupt instead of popping it | all | a few instructions per interrupt |
| `var r = f(); return r;` as tail call | all | one hot call site, speed not measurably changed |
| Return values via the frame of the caller | `FREQUENT5` | not measurably changed (0.0 ± 0.7 ns/tick) |
| Lambda continuation instead of a method handle | `FREQUENT5` | not measurably changed (-0.4 ± 0.4 ns/tick); about 150 KB more class metadata (one hidden class per reached capture site) |
| Trailing interrupts | `FREQUENT5` | about 2% faster (-3.6 ± 1.4 ns/tick), continuation calls per resume reduced from 0.62 to 0.25 |
| Storing owner and continuation just if changed | `FREQUENT5` | not measurably changed (+0.6 ± 1.1 ns/tick) |
| Capturing and restoring the owner just if `this` is still used | `FREQUENT5` | not measurably changed (0.0 ± 0.5 ns/tick), though `this` is unused after 66% of the capture sites |

Rejected optimizations, do not retry them without new evidence:

- Return values via the frame of the caller for `FREQUENT3` and `FREQUENT4`: These strategies do not reuse the frame of the caller for tail calls in general, so each tail call returning a value has to copy the value one frame up. No gain for `FREQUENT3` (the thread is a local there), at most 1% for `FREQUENT4`. Implemented and reverted.
- Trailing interrupts for `FREQUENT` to `FREQUENT4`: They restore eagerly, each caller calls its callee again unconditionally. Skipping a callee which has nothing left to do needs a runtime flag and a second restore point per call site, to save a direct call which the JIT compiler inlines anyway.
- Storing the owner at capture instead of at method entry for `FREQUENT3` and `FREQUENT4`: Just saves the store for calls which are not interrupted. With jem nearly every interruptible call is interrupted.
- A dispatcher per class (a `switch` calling the copies directly instead of via `Continuation.resume`) for `FREQUENT5`, in addition to the loop per `run()`: With jem the innermost captured frame mostly belongs to one of 48 classes, the most frequent one has 75% of the calls. So no call site gets inlinable. Just worthwhile for programs whose innermost captured frames belong to one or two classes.

### Runtime (`org.serialthreads.context`)

- `Stack` / `StackFrame` — data structures that hold captured call stack state at runtime; `StackFrame` stores locals and operand stack values for one frame
- `SerialThread` — represents one serial thread's execution state (its `Stack`)
- `SerialThreadExecutor` — runs serial threads round-robin

### Bytecode utilities (`org.serialthreads.transformer`)

- `transformer/analyzer/` — extended ASM dataflow analyzer (`ExtendedAnalyzer`, `ExtendedFrame`) that tracks which locals are in use at each interrupt point
- `transformer/code/` — code generation helpers: `IValueCode` / concrete implementations per JVM type (int, long, float, double, reference), `CompactingStackCode` for stack save/restore sequences, `MethodCode` for method-level utilities
- `transformer/classcache/` — class metadata visitors and cache implementations

### Null Safety

Null safety is checked at compile time by NullAway (via Error Prone, JSpecify mode) for the production code and the tests; violations fail the build.

- Non-null is the default: every package (tests too) has exactly one `package-info.java` with `@NullMarked`, new packages need one too. A test package which exists in the production code too uses the `package-info.java` of the production code. NullAway additionally treats `org.serialthreads` as annotated (`NullAway:AnnotatedPackages`).
- Annotate only what may be null with `org.jspecify.annotations.Nullable`, as a type annotation right before the type: `private @Nullable Foo foo`, `Foo @Nullable []` (nullable array), `@Nullable Foo[]` (nullable elements). Never use `@NonNull`.
- No null checks for non-null values: no `requireThat(x, "x").isNotNull()` no `assert x != null` and no `@require x != null` in the Javadoc. NullAway does not understand them anyway. Narrow nullable values via a local `var` and a null check, or `Objects.requireNonNull` if null is impossible by invariant.
- Fields initialized after construction (e.g. by `connect()`, `start()` or a framework) are annotated with `@SuppressWarnings("NullAway.Init")`. Avoid `@SuppressWarnings("NullAway")`.

### Known limitations

- Lambdas cannot be interrupted
- Exceptions are not handled for interruptible methods
