# RedTrace

[中文](README.md) | **English**

**Current version: v1.3.0**

> **Simulation target: Minecraft: Java Edition 26.3**

RedTrace is a **Minecraft: Java Edition 26.3 `.mcfunction` simulator written in Java**. It maintains pure-data components such as `storage` and `scoreboard`, and client-only outputs such as `say`, `tellraw` and `title`, in memory while interpreting a documented subset of commands; debug mode can also launch a real Minecraft server for entities, blocks and other real-world state (see “Architecture premise”). It is intended for validating data transformations, conditions, function calls and macro expansion in data packs.

It has three entry points:

- `ConsoleMain`: an **Emacs-style, multi-window terminal editor** with Dired, syntax highlighting, breakpoints, step-by-step debugging and interactive execution traces.
- An embeddable **debugger API** (`DebugSession`) for NeoForge mods or other JVM applications.
- The original **batch CLI** (`BatchMain`).

> RedTrace implements an explicit command subset. It is not a Minecraft server and cannot load real worlds. The full operation manual lives in the app's **internal wiki**; this README covers building, running, developer APIs, project layout and tests.

## Manual (internal wiki)

The complete operation manual is built into the application:

- Start RedTrace and choose `Internal wiki...`, or press `M-x wiki` in any unmodified editor buffer.
- `M-x tutorial` (or `C-c C-t` / `C-c t`) opens the interactive tutorial.
- `ConsoleMain` requires a real interactive terminal; the batch CLI and API entry points do not.

## Architecture premise

- **Simulated by RedTrace:** pure-data components such as `storage` and `scoreboard`, and client-only outputs such as `say`, `tellraw` and `title`.
- **Simulated by the real Minecraft server:** entities, blocks and other components that depend on real-world state.

RedTrace does not reconstruct entities, blocks or world saves locally; commands that need real-world state run on the real server. When a server is available (debug mode, or normal mode with an installed/injected server), RedTrace freezes the game, synchronizes gamerules, reads an entity snapshot and mirrors commands through the server console API. See “Server, client and game context” and “Debugging workflow” in the internal wiki for details.

## Quick start

Requirements: JDK 21. The repository includes the Gradle wrapper.

```powershell
# Open the Emacs-style full-screen editor in a real interactive terminal
.\gradlew.bat run --args="examples/hello.mcfunction"

# Build the runnable editor fat jar and the lightweight API jar
.\gradlew.bat shadowJar apiJar
# Editor JAR: includes JLine and the built-in editor/CLI; runnable with java -jar
java -jar build\libs\RedTrace-1.3.0-cli-all.jar examples\hello.mcfunction
# API JAR: embeddable debugger core without the editor or JLine
# build\libs\RedTrace-1.3.0-api.jar

# Batch runner (minimal example / complete traced example)
.\gradlew.bat runBatch --args="examples/hello.mcfunction"
java -cp build\libs\RedTrace-1.3.0-cli-all.jar io.github.bxwbb.cli.BatchMain --trace examples\pack\data\demo\function\main.mcfunction

# Tests
.\gradlew.bat test
```

On Linux/macOS use `./gradlew` and `/` path separators.

[examples/pack](examples/pack) demonstrates a real data-pack layout. When a file is passed directly, RedTrace infers the data-pack root from the nearest parent `data` directory, so calls such as `function demo:lib/announce` resolve automatically.

## Embedding the debugger API

`io.github.bxwbb.debug.DebugSession` is UI- and loader-independent:

```kotlin
dependencies {
    implementation(files("libs/RedTrace-1.3.0-api.jar"))
}
```

```java
DebugSession session = DebugSession.builder(Path.of("path/to/main.mcfunction"))
        .packRoot(Path.of("path/to/datapack"))            // optional; inferred when omitted
        .eventExecutor(Minecraft.getInstance()::execute) // deliver events on the client thread
        .listener(event -> {
            switch (event) {
                case DebugEvent.Stopped stopped -> {
                    StopInfo info = stopped.info();
                    List<String> ids = stopped.session().getStorageIds();
                }
                case DebugEvent.Terminated ended -> { /* finished */ }
                default -> { /* other events */ }
            }
        })
        .build();

session.addBreakpoint("demo:lib/add_counter", 2);
session.start();
session.stepOver();
```

The API provides asynchronous start/resume/step over/step into/step out/pause/terminate/close, line breakpoints by function ID or path (conditions, enable/disable, hit counts, verification), start/resume/stop/chat/data/error/breakpoint-update/termination events, pause context (reason, location, call stack, command, error), storage inspection/write/delete while paused, watch expressions and predicate evaluation, and an event executor for NeoForge's client thread.

See [docs/DEBUG_API.md](docs/DEBUG_API.md) for the full API and NeoForge integration example, and [DebugSessionTest.java](src/test/java/io/github/bxwbb/debug/DebugSessionTest.java) for executable usage coverage.

## Minecraft server console command API

`MinecraftServerProcess` implements both `MinecraftServerLifecycle` and `MinecraftServerCommandConsole`, allowing commands to be sent to a started server in `RUNNING` state and reading the console text feedback:

```java
MinecraftServerProcess server = new MinecraftServerProcess(err -> System.err.println(err));
// server.start(...), then wait until server.status() is RUNNING
MinecraftServerCommandOutput output = server.execute("tick freeze");
System.out.println(output.text());   // The game is frozen
```

- `execute(String)` waits up to 5 seconds; `execute(String, long timeoutMillis)` customizes the timeout.
- Commands may start with `/` or not; commands are sent one at a time.
- `send(String)` writes a command and waits only until it is written, without waiting for or returning text feedback; if the server is still starting, it waits for `RUNNING` first. It shares the serial command queue with `execute`, preserving order.
- `MinecraftServerLifecycle.setReadyCommands(List<String>)` sets commands to run after the server is ready and before it enters `RUNNING`; all are sent and their feedback collected before `RUNNING`. Manual startup uses it for `tick freeze`; debug startup uses it for `tick freeze`, every gamerule from the current context, `execute as @a run data get entity @s UUID`, and `execute as @e run data get entity @s`.
- `MinecraftServerLifecycle.setReadyOutputListener(Consumer<MinecraftServerCommandOutput>)` receives the text output of the whole ready batch; debug startup uses it to parse entity NBT and fill the game context.
- Before starting, `execute` waits for feedback from earlier `send` commands to go quiet, so that output is not mistaken for its own.
- `MinecraftServerCommandOutput` contains the normalized `command`, immutable `lines`, `timedOut`, plus `text()` (joined lines) and `hasOutput()`.
- Only text following `System chat:` in the server log is collected; Minecraft’s internal command result integer is not included.
- A command with no text feedback waits until the timeout, then returns empty output with `timedOut=true`. Commands with feedback return after a short quiet period following the last feedback line; multi-line feedback is preserved in `lines`.

## Batch CLI (`BatchMain`)

The original non-interactive runner remains at [BatchMain.java](src/main/java/io/github/bxwbb/cli/BatchMain.java). Run it with `gradlew runBatch --args="..."` or `java -cp ... io.github.bxwbb.cli.BatchMain ...`; `java -jar` now opens the editor.

```text
io.github.bxwbb.cli.BatchMain [options] <function-file>

  -r, --root <dir>   Data-pack root (containing data/) or the data directory
  -t, --trace        Print the result of every executed command
  -s, --step         Wait for Enter before each function command
  -h, --help         Show help
  -V, --version      Show version
```

- Without `--root`, RedTrace searches upward for the nearest `data` directory and uses its parent; otherwise it falls back to the entry file's directory.
- `--trace` prints source location, command text, status and integer result.
- `--step` waits before each command, including commands in called functions; EOF continues execution.
- Exit codes: `0` completed with no command errors; `1` at least one command failed or a recursion/command limit was hit; `2` argument, read or entry syntax error. Ordinary command failures continue with later lines.

Chat text from `say`/`tellraw` is printed directly with no `[聊天]` prefix; `say` uses the `[Unknow] message` sender format. `[数据]` marks `data get`; errors go to stderr.

## Using the simulator directly

```java
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.simulate.*;
import io.github.bxwbb.storage.*;

import java.nio.file.Path;

MinecraftContext context = new MinecraftContext();
SimulationListener listener = new SimulationListener() {
    @Override
    public void onSay(String message, SourceLocation location) {
        System.out.println(message);
    }
};

FunctionSimulator simulator = new FunctionSimulator(
        context,
        Path.of("examples/pack/data/demo/function/main.mcfunction"),
        null, // pack root; null means infer
        listener,
        SimulationOptions.defaults());

CommandResult result = simulator.run();
NbtCompound data = context.storage().findRoot("demo:data");
NbtTag level = NbtPath.parse("user.level").getOne(data);
```

`CommandResult.success()`, `result()` and `error()` describe a command. `error() == null && !success()` means an execute condition did not hold. `SimulationListener` has `beforeCommand`, `afterCommand`, chat/data/warning/error hooks; the overload with execute traces receives structured execution steps for debugging UIs. Re-running the same simulator restarts from the main file with reset counters but does not clear existing storage. Parsed functions are cached within the instance: non-macro functions by function ID + source text, macro functions by function ID + source text + macro arguments (up to 512 argument combinations); changed function content is parsed again. To execute data-pack entry tags, call `runFunctionTag("minecraft:load")` / `runFunctionTag("minecraft:tick")`: each target function runs as a top-level entry (depth 0), missing root tags are empty, and each call resets that call's counters while retaining storage, random sequences and function caches in the same instance; `MinecraftContext.advanceGameTicks(n)` advances `gameTicks` and the dynamic output clock immediately reflects the new `hour:minute:second#tick`. Invalid entry-tag target functions are reported through `SimulationListener.onError` and skipped. Defaults: maximum function depth 64 and 100,000 executed command lines; override via `SimulationOptions`. `SimulationOptions.skipUnparsableLines` is retained only for source/binary compatibility and no longer has any effect: functions are always parsed strictly as a whole, and a function containing an unparsable command is not recognized or executed. Limit violations abort with `SimulationLimitException`; entry syntax errors throw `FunctionParseException` with diagnostics.

- `MinecraftServerFiles.copyDataPackWithoutFunctions(packRoot, targetDirectory)` copies everything in a data pack except the `function` / `functions` directories (including `tags/function` / `tags/functions`) to the target directory; `MinecraftServerProcess.start` uses it to place data pack resources into the world's `datapacks` before starting the server automatically.

## Project layout

```text
src/main/antlr/                 ANTLR4 lexer/parser grammars (generated code goes to build/)
src/main/java/io/github/bxwbb/
  antlr/ErrorCollector.java     Syntax diagnostic collection
  parser/                       Function/SNBT parsing and parsed-line structures
  storage/                      Typed NBT tags, storage, paths, operations and matching
  simulate/                     MinecraftContext, FunctionSimulator, listeners, providers, traces
  debug/                        DebugSession, events, breakpoints, stack/stop context
  editor/                       Emacs-style windows, editing, rendering, Dired, trees and terminal loop
  cli/ConsoleMain.java          Interactive editor entry point
  cli/BatchMain.java            Original non-interactive runner
src/test/java/                  JUnit 5 tests
examples/                       Minimal and data-pack examples
src/main/resources/wiki/        Built-in internal wiki pages (English / Chinese)
src/main/resources/language/    Interface language JSON
docs/DEBUG_API.md               Debugger API and NeoForge integration
docs/TEST_COVERAGE_EN.md        Test coverage overview
CHANGELOG.md / CHANGELOG_EN.md  Changelog (Chinese / English)
```

## Tests

```powershell
.\gradlew.bat test
.\gradlew.bat ciTest
```

`test` and `ciTest` both run the complete suite. Coverage includes SNBT/NBT, commands and execute, functions and macros, the debugger API, the editor, terminal byte streams, server/client and console behavior; see [docs/TEST_COVERAGE_EN.md](docs/TEST_COVERAGE_EN.md) for details.

## Changelog

See [CHANGELOG_EN.md](CHANGELOG_EN.md); Chinese version: [CHANGELOG.md](CHANGELOG.md).

## Contributing

RedTrace is still evolving; many command edge cases and debugging interactions are refined through real-world usage. If you hit an exception, find behavior that differs from expectations, or have an idea for the editor experience, please open an Issue to discuss it. If you would like to improve something yourself, pull requests are very welcome.

To make reports easy to reproduce, include a minimal `.mcfunction`, any required initial storage values, the actual output and the expected output. For UI, key-binding or debugging-flow changes, describe the steps and the use case. Small behavior fixes and new command support are both valuable.

## Differences and limitations

RedTrace is an interpreter, not a complete Minecraft server, and implements an explicit command subset. The full supported scope, edge behavior and limitations are in the internal wiki's Commands and data reference and its detailed reference pages. For embedder-facing limits, see [docs/DEBUG_API.md](docs/DEBUG_API.md).

## AI-assisted development

AI-assisted tools were used during code implementation, troubleshooting, tests and documentation. Their output was reviewed, verified and curated by the maintainer before being included. Feature decisions, final code and releases remain the maintainer's responsibility.

## License

This project is licensed under the [MIT License](LICENSE), copyright (c) 2026 BXWBB. You may use, modify and distribute it, including commercially, provided the copyright and license notices are retained.
