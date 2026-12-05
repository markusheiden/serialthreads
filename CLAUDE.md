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

Five strategies trade off between code size and performance; `FREQUENT5` is the default (`Strategies.DEFAULT`), the system property `serialthreads.strategy` (e.g. `FREQUENT4`) overrides it. Strategies are looked up by their names via `Strategies.byName()`; `@Transform(strategy = "FREQUENT4")` selects the strategy of a test, without it the test uses `Strategies.DEFAULT`. Each strategy lives in its own subpackage and provides:
- `OriginalMethodTransformer` — rewrites the original method to save state on interrupt
- `CopyMethodTransformer` — generates a copy of the method used to restore state
- `RunMethodTransformer` — transforms the top-level `run()` method
- `MethodTransformer` — shared method-level transformation logic

The transformation makes code unreachable (the code following an interrupt in an original method, the code preceding the first restore point in a copy). `AbstractTransformer` removes it from all transformed methods via `DeadCodeEliminator`, otherwise the class writer would replace it by `NOP`s and an `ATHROW`.

`FREQUENT` to `FREQUENT4` restore the whole call stack on resume: each method calls the copy of the method it has been interrupted in. `FREQUENT3` and `FREQUENT4` pass return values via the thread (`Stack.returnXXX`), because their methods return, whether they have been interrupted.

`FREQUENT5` restores the call stack lazily: each captured frame holds a continuation (`StackFrame.continuation`, an `IContinuation`), which calls the static copy of its method. The capture code creates it as a lambda via `invokedynamic` (`LambdaMetafactory`), so the JDK generates one small hidden class per capture site which is actually reached. `run()` calls `Stack.resume()`, which continues just the innermost captured frame (`Stack.frame`) and continues the frame of the caller not until the callee exits. Copies are private static methods `boolean (StackFrame)`, which restore `this` from `StackFrame.owner`. Tail calls pass the previous frame, so the callee reuses the frame of its caller and the caller is skipped on resume. Trailing interrupts (an interrupt directly followed by the return of a local, a constant or nothing) store the return value right away and make the previous frame the frame to resume at, so the method is not continued just to return. Return values are passed via the frame of the caller (`StackFrame.returnXXX`) instead of the thread: the callee stores its return value into the frame it has been called with. The call of a continuation is an interface call, which the JIT compiler just inlines, if it sees at most two different continuations at its call site in `Stack.resume()`; with jem it sees more than 100. So the lazy restore can only pay off for deep call stacks whose outer frames stay captured over many interrupts. Measured with jem (`./gradlew c64Benchmark`, C64 at the BASIC prompt) it is about 7% slower than `FREQUENT3` and `FREQUENT4` (156 vs. 146 ns/tick, mean of 8 runs each): on average just 0.66 frames are captured below `run()`.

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
