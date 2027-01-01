# RedTrace

[中文](README.md) | **English**

**Current version: v1.3.0**

> **Simulation target: Minecraft: Java Edition 26.3**

RedTrace is a **Minecraft: Java Edition 26.3 `.mcfunction` simulator written in Java**. It maintains pure-data components such as `storage` and `scoreboard`, and client-only outputs such as `say`, `tellraw` and `title`, in memory while interpreting a documented subset of commands; debug mode can also launch a real Minecraft server for entities, blocks and other real-world state (see “Architecture premise”). It is intended for validating data transformations, conditions, function calls and macro expansion in data packs.

It has three entry points:

- `ConsoleMain`: an **Emacs-style, multi-window terminal editor** with Dired, syntax highlighting, relative line numbers, soft wrap, breakpoints, step-by-step debugging and interactive execution traces.
- An embeddable **debugger API** (`DebugSession`) for NeoForge mods or other JVM applications.
- The original **batch CLI** (`BatchMain`).

> RedTrace implements an explicit command subset. It is not a Minecraft server and cannot load real worlds. See [Supported commands](#supported-commands) and [Differences and limitations](#differences-and-limitations).

## Architecture premise

RedTrace and the real Minecraft server use the following hard division of responsibilities:

- **Simulated by RedTrace:** all pure-data components such as `storage` and `scoreboard`, and all client-only output components such as `say`, `tellraw` and `title`.
- **Simulated by the real Minecraft server:** entities, blocks and other components that depend on real-world state.

RedTrace does not reconstruct entities, blocks or world saves locally; commands that need real-world state should run on the real server. On the server-backed path (debug mode, or normal mode when a server lifecycle is injected or an installed server is detected), RedTrace connects to the real server through the Minecraft server console command API: once ready it freezes the game, mirrors every gamerule from the current game context to the server, reads back the NBT of every currently loaded entity into the game context, and executes commands through the command mirror and server-first adapters (ordinary commands are sent in execution order after local success; `tellraw` is sent before its formatted local output; `tag remove`/scoreboard target removal is sent before local synchronization; non-dummy scores refresh on demand before being read). `execute`, `function`, and `return` are only local scheduling containers and are not re-sent; however, each leaf command actually executed by `execute ... run` is mirrored together with its final execution context as `execute as <executor-UUID> [at <position-entity-UUID>] [positioned <x> <y> <z>] run <leaf-command>`, once per entity branch that reaches `run` (`tp`/`teleport` additionally reconstruct `rotated`; see that section); macro functions send the commands after argument substitution. The local interpreter still decides execution order, conditions, and function expansion, so commands that need real-world state must first be supported locally; the local scope remains as listed under “Supported commands”.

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

## Emacs-style console editor

[ConsoleMain.java](src/main/java/io/github/bxwbb/cli/ConsoleMain.java) opens a multi-window editor in a single terminal. The mode line is at the bottom of each window and the globally shared echo area/minibuffer is the last terminal row.

Mode badges are Vim-inspired: blue `-- NORMAL --`, green `-- DEBUG --`, and light purple `-- DIRED --`. These badge texts come from the language files; Chinese displays `-- 普通模式 --`, `-- 调试模式 --`, and `-- 目录模式 --` with the same colors. At the far right of the mode line, `▣` indicates Minecraft server status: gray = stopped, yellow = starting, green = running. The indicator follows the debug-owned server lifecycle: yellow while the process starts, green once the server log reports `Done ...! For help`, and gray after it stops; the indicator is kept at the far right even in narrow windows. The selected window's mode line is reverse-video; unselected windows use a dark gray mode line while keeping their colored badge. Text buffers and `*scratch*` are editable; Dired and result buffers are read-only.

```powershell
java -jar build\libs\RedTrace-1.3.0-cli-all.jar examples\hello.mcfunction
java -jar build\libs\RedTrace-1.3.0-cli-all.jar --help
```

Starting without a file shows the read-only `*RedTrace Menu*` start menu: on a tall enough terminal the top shows the RedTrace logo made from characters in [title.txt](src/main/resources/title.txt), otherwise it falls back to a concise `RedTrace` text title. The version, divider and character buttons are centered in a column with `[ Open file... ]`, `[ New empty *scratch* buffer ]`, `[ Settings... ]` and `[ Quit RedTrace ]`. Up/Down or `C-p`/`C-n` move the selection cyclically; the selected button is reverse-video with a `>` marker; `Enter` confirms, and long lists scroll to keep the selection visible. “Settings...” contains “Language: …”; the language page offers `简体中文`, `English` and `< Back`, and confirming immediately rebuilds the menu and writes `language=` into `RedTrace.ini` while preserving other config lines. `C-x C-f` still opens a file directly and `C-x C-c` quits. The menu logic is encapsulated in reusable `ChoiceMenu`; the character welcome page `WelcomeScreen` remains in the code but is no longer the startup page.

### Key bindings

| Key | Action |
| --- | --- |
| `C-x C-f` | Find file/directory: prefilled with the current file path (current directory for scratch); `Tab` completes, `C-p`/`C-n` browse session path history and skip consecutive duplicates |
| `C-x C-s` / `C-x s` | Save the current file (plain `C-s` is not save). In normal mode `C-c s` also saves |
| `C-x C-w` | Write to another file |
| `C-x C-c` | Quit; asks `yes` / `no` if there are unsaved changes |
| `C-x space` | Toggle a breakpoint on the current `.mcfunction` line |
| `C-x 2` / `C-x 3` | Split the selected window below / to the right |
| `C-x o` | Select the next window |
| `C-x 0` / `C-x 1` | Delete the selected window / keep only the selected window |
| `C-x ^` / `C-x -` | Grow / shrink the selected window vertically |
| `C-x }` / `C-x {` | Widen / narrow the selected window |
| `C-x +` | Balance all windows |
| `C-SPC` | Set the mark at point; moving the cursor forms an Emacs region highlighted with a dark slate background on the actual text (multi-line, soft-wrapped continuation rows and read-only output included, syntax foreground colors preserved), plus `[MARK]` in the mode line |
| `M-g g` / `M-g M-g` | `goto-line`: enter a 1-based line number in the minibuffer and press Enter; point moves to that line start and scrolls it into view. Empty input uses the current line; invalid/non-positive input reports an error, out-of-range lines clamp to the last buffer line, and `C-g`/`Esc` cancels |
| `C-x h` | Put mark at buffer start and point at buffer end, marking the whole buffer |
| `M-w` | Copy the region to the internal kill ring and the system clipboard (AWT with a retained owner, retries and read-back confirmation; if AWT fails, falls back to Windows PowerShell `Set-Clipboard`, or `pbcopy`/`wl-copy`/`xclip`/`xsel`); copies logical plain buffer text without ANSI colors or terminal wrapping, and works in read-only output buffers |
| `C-w` | Kill the region (editable buffers only); read-only buffers report `Buffer is read-only` and stay unchanged |
| `C-y` | Yank the most recently copied/killed text at point, including multi-line text (falls back to system clipboard when the kill ring is empty) |
| `C-g` | Cancel the mark, the current prefix or a minibuffer prompt |
| `M-x` | Open the bottom `M-x ` command minibuffer: enter an Emacs command name and press `Enter`; `Tab` completes command names (unique match, common prefix, paginated candidates), `C-p`/`C-n` browse this session's command history, and empty input repeats the last command |
| `C-c C-r` | Run the saved `.mcfunction` and show output on the right; normal mode uses the Minecraft server path asynchronously when a server is available (falling back to a local synchronous run), while debug mode runs with breakpoints and starts the Minecraft server |
| `C-c C-t` / `C-c t` | Open the interactive tutorial menu; also available as `M-x tutorial`. Returning from a tutorial file is refused when there are unsaved changes or an active debug session |
| `C-c s` | Save the current file in normal mode (useful in cmd/Windows Terminal where `Ctrl+S` is swallowed); in debug mode, step over while paused |
| `C-c i` | Step into while paused |
| `C-c C-n` / `C-c n` | Continue to the next breakpoint or completion |
| `C-c C-f` | While paused, release or lock the source-file cursor: arrows, `C-n`/`C-p` and other movement keys can move the cursor and scroll the viewport; press again to return to the paused line and its inline tree |
| `C-c !` | Show the diagnostic card at the current `.mcfunction` line, with source text, error column, reason, suggestion and hint; stopping the cursor on an error line opens it automatically. `Esc` closes it and suppresses automatic reopening until the cursor leaves that line |
| `C-c C-d` | Enter debug mode (`-- DEBUG --`) |
| `C-c C-q` | Leave debug mode, cancel the active debug session, clear highlights and restore the blue `-- NORMAL --` |
| `C-f` / `C-b` | Move forward / backward one character |
| `C-n` / `C-p` | Move down / up a line |
| `C-a` / `C-e` | Beginning / end of line |
| `M-f` / `M-b` | Move forward / backward one word |
| `M-<` / `M->` | Beginning / end of buffer |
| `C-v` / `M-v` | Page down / up |
| `C-l` | Recenter the current line |
| Arrow keys, `Home` / `End`, `PageUp` / `PageDown` | Equivalent cursor and page movement |
| `Enter` | Newline in text buffers; open a file/directory in Dired; toggle tree nodes while debugging |
| `Backspace` / `Delete` / `C-d` | Delete adjacent text or join lines |

`M-` means `Esc` followed by the key. `C-c` is a command prefix and is not an exit or SIGINT key in the editor. The echo area lists available second keys after `C-x` or `C-c`.

`M-x` is backed by an extensible command registry and currently includes `find-file`, `save-buffer`, `write-file`, `save-buffers-kill-terminal`, `goto-line`, `set-mark-command`, `kill-region`, `kill-ring-save`, `copy-region-as-kill`, `yank`, `mark-whole-buffer`, `recenter-top-bottom`, `beginning-of-buffer`, `end-of-buffer`, character/line/word/page movement, `split-window-below`, `split-window-right`, `other-window`, `delete-window`, `delete-other-windows`, `balance-windows`, window height/width adjustments, `load-game-context`, `save-game-context`, and `redtrace-debug-mode`, `redtrace-exit-debug-mode`, `toggle-debug-mode`, `redtrace-run-current-function`, `tutorial`, `redtrace-step-over`, `redtrace-step-into`, `redtrace-continue`, `redtrace-toggle-breakpoint`, `mts`, `minecraft_test_server`. Unknown commands report `Undefined command: ...` in the echo area.

### Game context

The editor uses a `GameContext` record for the game state while functions run:

```java
public record GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks,
                          Map<String, GameRuleValue> gameRules, List<NbtCompound> entities,
                          List<DimensionDefinition> dimensions, List<ReferencedBlock> blocks,
                          Teams teams)
```

- Every editor launch starts with a fresh blank context (empty storage/scoreboard, no teams, empty entity list and referenced-block list, tick 0, and the three vanilla dimensions).
- Normal and debug simulations share the editor's current game context, so storage/scoreboard changes persist in that context.
- `C-c C-l`: load a game context file through the minibuffer with `Tab` path completion.
- `C-c C-w`: save the current context. If debugging is paused, this saves storage, scoreboard and simulation time at that pause point.
- While paused in debug mode, the inline tree control starts with `Game context`, with children `Storage`, `Scoreboard`, `Game Rules` (all 58 rules with current values), `Entities` (each entity's NBT field hierarchy), `Teams` (shown only when teams exist; each team expands to its display name, color, friendly fire, see-friendly-invisibles, nametag and death-message visibility, collision rule, prefix, suffix and member list), `Dimensions` (each dimension ID and its definition fields) and `Referenced Blocks` (each referenced block's coordinates, dimension, known type, predicate-check cache, block-entity state and NBT field hierarchy). Future game-context sections will join this root; expansion, selection and scrolling still use the original storage-tree widget. When the current execution source has an executor, that entity row shows an `Executor` marker on the right without changing the UUID label or node path.
- Loading/saving is refused while debug code is running; failures are reported in the echo area.
- Context files are JSON with `format`/`version` (currently `version` 4, while version 1/2/3 files remain readable); each storage root is stored as an SNBT string to preserve NBT types, scoreboard objectives, holders and trigger-enabled state are saved, `gameTicks` records simulation time, `entities` stores the entity data list, `dimensions` stores dimension IDs and definitions, `blocks` stores the referenced-block list, and `teams` stores the team list (names, display names, settings and members). Suggested default filename: `game_context.json`.
- API access: `MinecraftContext.snapshot()` / `load(GameContext)`, `DebugSession.getGameContext()` / `loadGameContext(GameContext)`, and `GameContextFiles.save/load`.
- The entity list is pure data `List<NbtCompound>`: each element is an unnamed NBT compound following Minecraft Java Edition entity data format (`id` namespaced ID, `Pos` as 3 doubles, `Motion` as 3 doubles, `Rotation` as 2 floats yaw/pitch, `UUID` as a 4-int array; optional fields include `OnGround`, `Tags`, `Passengers`, `data`, etc.). NBT types are preserved and nested tags/lists such as `Passengers` keep their original structure.
- In context JSON, `entities` is an array of SNBT strings (one entity compound each). Read with `GameContext.entities()` or replace via `GameContext.withEntities(List<NbtCompound>)` / `MinecraftContext.entities(List<NbtCompound>)`. Entities are read/matched as pure data by target selectors and related commands; movement, collision, AI, physics and other behavior are still not simulated.
- At debug startup RedTrace runs `execute as @e run data get entity @s` after the server is ready and fills/replaces the game-context `entities` with the returned NBT. Debug-tree entity nodes prefer the canonical UUID, then the `id` type name, then the list index. Because `world` is removed before launch, a freshly started server usually has no entities; the snapshot only contains entities loaded by the server when the query runs. If the returned data lacks `id`, the startup snapshot also runs `execute as @a run data get entity @s UUID` and adds `id:"minecraft:player"` only to matching player UUIDs; other entities without `id` are kept as returned, and no `say` probe or display-name type guess is sent. The remaining NBT is stored as returned.
- The dimension list is `List<DimensionDefinition>`; each entry stores a resource-location ID, the original dimension-definition NBT (`type`, `generator`, etc. are stored as parsed from the data-pack JSON; dimension generation is not simulated), and the `coordinate_scale` resolved from `type` (`coordinateScale()`; it is not written to the context JSON and is re-resolved when data packs are loaded). The defaults are `minecraft:overworld`, `minecraft:the_nether`, and `minecraft:the_end`. At the start of each simulation or debug run RedTrace recursively loads `data/<namespace>/dimension/**.json` and `data/<namespace>/dimension_type/**.json` from the current data pack: dimensions are merged by ID with the context's existing dimensions (the pack may override vanilla or existing same-ID definitions and add custom dimensions), and each dimension type's `coordinate_scale` (default 1.0; non-numeric or non-positive values are errors) is used to resolve the scale of every dimension of that type, including existing ones; invalid dimension or dimension-type files are reported as read errors. The context JSON `dimensions` field saves/restores this list, and the debug tree shows each dimension ID with its definition field hierarchy.
- The referenced-block list is `List<ReferencedBlock>` and stores only blocks actually referenced by commands, never the whole world. Each entry is located by `dimension`, `x`, `y`, `z` and carries an optional exact `type`, `states` (a block-state property-name-to-value-string table; omitting the field means the states are unknown, while an empty object `{}` confirms that the block has no states), `typeChecks` (cached true/false results of block-predicate probes such as `#minecraft:beds` and `minecraft:chest`), the three-state `hasBlockEntity` (`UNKNOWN`/`ABSENT`/`PRESENT`) and the block-entity `nbt`. A missing `type` means unknown rather than non-matching; a predicate missing from `typeChecks` also remains unknown; `nbt` only stores block-entity data and is not authoritative for the block type. The `Game context → Referenced Blocks` debug branch lists each block by coordinates and expands `dimension`, `x`, `y`, `z`, `type`, `states` (property → value), `typeChecks`, `hasBlockEntity` and `nbt`. Use `GameContext.withBlocks(...)` / `block(...)` and `MinecraftContext.blocks(...)` / `putBlock(...)` / `block(...)` to read or update entries, deduplicated by dimension and coordinates.
- The team collection is `Teams`, storing `Team` entries in creation order. Each team holds a name (only `-`, `+`, `.`, `_`, `A-Z`, `a-z`, `0-9`; case-sensitive), display name, color, `friendlyFire`, `seeFriendlyInvisibles`, `nametagVisibility`, `deathMessageVisibility`, `collisionRule`, `prefix`, `suffix` and an ordered member-holder list. Member keys match scoreboard entity holders: the UUID string when an entity has a `UUID`, otherwise `@e[entity-list-index]`; player names/offline player names and `#` fake holders are also accepted. A holder belongs to at most one team; joining a new team removes it from the old one, and deleting a team drops all its memberships. Team relations are stored independently of entity NBT (vanilla entity NBT does not contain team relations either). Use `GameContext.teams()` / `withTeams(...)` and `MinecraftContext.teams()`; the context JSON `teams` array saves and restores every setting and member, and version 1/2/3 files load with no teams.
- Built-in `GameRules` default table: 58 Java Edition 26.3 game rules with name, category, Bool/Int type and default value. New contexts contain all defaults; context files save/restore the `gameRules` map. Use `gameRule(name)` and `withGameRule(name, GameRuleValue)` to read or derive a modified context. **Only `max_command_sequence_length` (function execution-chain limit, default 65536; command-block chains are not implemented) and `max_command_forks` (context budget for multi-target function tags and `execute as/at` branches) have behavior wired up.** The other 56 rules remain unimplemented; source comments state each entry's status.
- `max_command_sequence_length` limits the total executed commands of the main function plus all nested calls in one run. The effective limit also respects `SimulationOptions.maxCommands` (the smaller value wins). Exceeding it throws `SimulationLimitException`; the message explicitly says only function chains are implemented and command-block chains are not.
- `max_command_forks` consumes one command-context budget for each `function #tag` target function and each `execute as/at/positioned as` branch; exceeding it throws `SimulationLimitException`. Other forks that depend on real entity/world contexts are not implemented.

### UI language and configuration

On startup the editor reads or creates `RedTrace.ini` **next to the jar** and loads JSON language files from the sibling `language/` directory:

```text
RedTrace-1.3.0-cli-all.jar
RedTrace.ini
language/
  zh_cn.json
  en_us.json
```

Initial `RedTrace.ini` created on a Chinese-language system:

```ini
# RedTrace editor configuration
language=zh_cn
```

The `language` value is a language filename under `language/` without `.json`. The jar bundles Chinese (`zh_cn`) and English (`en_us`). If the `language/` directory is missing on startup, it is created and both bundled files are written there; existing language files are never overwritten. On first launch when the config has no `language=`, RedTrace reads the JVM system locale: `zh*` → `zh_cn`, `en*` → `en_us`, other languages fall back to Chinese, and the result is written to `RedTrace.ini`. Afterwards the startup menu’s “Settings...” → “Language” can switch it; once a `language=` config exists, later launches always honour that saved choice instead of the system language. Editing the ini and restarting also works; missing/invalid selected language files fall back to Chinese/bundled resources.

To contribute a new language, copy `zh_cn.json` or `en_us.json` to e.g. `ja_jp.json`, translate its JSON key/value pairs, and set `language=ja_jp` in the ini — no jar rebuild is required. Keys are UI message identifiers/English source text; values are the displayed text for that language.

### Function recognition and parse errors

The startup menu’s `Settings...` page now contains only the language and Minecraft server settings; skipping unparsable lines is no longer offered. Function recognition is always strict:

- If a function file (the main function, a called function or a macro-expanded function) contains any command line that cannot be parsed, including a command RedTrace does not support yet, the whole function is not recognized and none of its lines execute.
- Errors are written to `*RedTrace Output*`. A bad called function fails only the line that calls it and the caller continues. An invalid entry-tag target function is reported and skipped while the other functions in the same tag continue.
- Commands that parse but fail at execution remain ordinary command errors and do not roll back data changes already made.
- The legacy `skip_unparsable_lines` value in `RedTrace.ini` is ignored.

### Minecraft server settings

The startup menu’s `Settings... → Minecraft server...` configures the Minecraft server automatically started for debugging and stores the settings in `RedTrace.ini`:

- server IP/host (default `127.0.0.1`) and port (default `25565`);
- Java 25 executable path; when empty, auto-detection checks `JAVA_HOME` / `JDK_HOME` / `JRE_HOME` / `PATH`, then Windows registry entries for JavaSoft/Adoptium/Microsoft/Azul/BellSoft and others, Mojang launcher `runtime`, common JDK vendor directories and user-level locations such as `.jdks`, `.gradle/jdks`, SDKMAN and Scoop. It filters for Java 25+ using each JDK’s `release` file (falling back to `java -version`) and does not cache an empty result. Minecraft 26.3’s official server requires Java 25 even though RedTrace itself uses Java 21;
- download proxy: empty means direct; `http://host:port` is an unauthenticated HTTP proxy (using CONNECT for HTTPS downloads); `socks5://host:port` is an unauthenticated SOCKS5 proxy (`socks://` is also accepted). Proxy authentication and an `https://` proxy scheme are not supported;
- client directory: defaults to the `minecraft-client/` temporary folder beside the JAR and stores the downloaded official 26.3 version JSON/jar, libraries, assets, game directory, natives and runtime logs. It accepts a path relative to the JAR directory or an absolute path; leave it empty to restore the default. The configuration key is `mc_client_dir`. The directory is reused on later launches and may be deleted at any time to free space (it will be downloaded again); a full first download is about 600 MB, so ensure the target drive has enough space;
- EULA: not accepted by default; selecting it requires an explicit `yes` or `no`. Only acceptance writes `minecraft-server/26.3/eula.txt` with `eula=true`; declining writes `eula=false`. Official agreement: <https://aka.ms/MinecraftEULA>;
- “Download and verify Minecraft 26.3 server”: requires EULA acceptance; resolves 26.3 from Mojang’s official version manifest, downloads the official `server.jar` (~62.3 MB), verifies its size and Mojang SHA-1, then atomically writes `minecraft-server/26.3/server.jar` plus `server.jar.sha1`. Failures delete the partial file. The download runs on a background thread; the echo area shows metadata/download progress/result and refreshes the menu to “installed and verified” when done.

Configuration keys are `mc_server_ip`, `mc_server_port`, `mc_server_java`, `mc_server_proxy`, `mc_server_eula`, and `mc_client_dir`. Pressing `C-c C-r` in debug mode launches the Minecraft 26.3 server with working directory `minecraft-server/26.3` as `java -jar server.jar nogui`: the verified `server.jar` must be installed, the EULA must be accepted, and Java 25 must be available. Before launching, RedTrace removes any leftover runtime files, writes `mc_server_ip` / `mc_server_port` into `server-ip` / `server-port` in `server.properties`, and always forces `online-mode=false` (online authentication disabled), `white-list=false`, and `enforce-whitelist=false` (the whitelist is disabled so the server can be joined directly; existing values are overwritten). Once the server log reports `Done ...! For help`, RedTrace automatically sends `tick freeze` (equivalent to `/tick freeze`), then sends one `gamerule <rule> <value>` command per rule from the current game context (58 rules in 26.3), then runs `execute as @a run data get entity @s UUID` followed by `execute as @e run data get entity @s`. The UUID result restores `id:"minecraft:player"` for matching players, and the returned NBT fills the game-context entity list, and the debug session starts only after this snapshot is written; the mode-line `▣` turns green after the startup batch completes.

When debugging finishes, is cancelled, is restarted, or leaves debug mode/program, RedTrace sends `stop` to the server console and waits for exit, then falls back from normal destruction to forced termination if needed. Only after the process exits does it recursively remove runtime files such as `world`, `logs`, `libraries`, `versions` and caches, preserving `server.jar`, `eula.txt`, `server.properties` and the `server.jar.sha1` verification marker. Other properties besides `server-ip`, `server-port`, `online-mode`, `white-list` and `enforce-whitelist`, along with comments and their order in `server.properties`, are retained; do not place files that must survive across debug runs in `minecraft-server/26.3` other than these preserved files. Before starting a real server, if it is not installed or the EULA has not been accepted, RedTrace now asks directly whether to accept the EULA. After acceptance it downloads and verifies a missing `server.jar` automatically and resumes the requested debug start; an installed server only needs `eula.txt` written and then continues, without opening settings. If Java is unavailable, the download fails or the server process cannot be created, the debug run does not start and the reason is shown in `*RedTrace Output*` and the echo area. The official server jar is not redistributed with RedTrace and is downloaded from Mojang only after the user accepts the EULA.

When starting a server automatically (debug and normal server-backed simulation), after cleaning old runtime files and before launching the server RedTrace copies everything in the current data pack except the function directories (`function` / `functions`) and function-tag directories (`tags/function` / `tags/functions`) to the server's `world/datapacks/redtrace-<pack-name>`. Enchantments, dimensions/dimension types, predicates, item modifiers, recipes and ordinary tags therefore take effect on the server; functions and function tags are still scheduled only by the local simulator.

### Minecraft server console command API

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

### Function and predicate hyperlinks

- Jumpable function names in `.mcfunction` files (direct `function`, `execute ... run function`, `return run function`, `if/unless function`, and `#tags`) are bright cyan and underlined; function names on paused debug lines are underlined too.
- Put the cursor on a function name and press `C-c g` (`Ctrl-C`, then lowercase `g` for go to definition): RedTrace infers the data-pack root from the current file's `data/...` location and opens `data/<ns>/function/<path>.mcfunction` (legacy `functions` directories are also supported) with the cursor at the first line.
- A `#namespace:path` function tag opens `data/<namespace>/tags/function/<path>.json`.
- Entity type tag references in selectors (`type=#namespace:path` / `type=!#namespace:path`) are also `C-c g` hyperlinks opening `data/<namespace>/tags/entity_type/<path>.json`; hover preview works for them too and per-file cursor restoration applies.
- Block tags in `execute if/unless block <pos> #namespace:path` are underlined hyperlinks too: `C-c g` opens `data/<namespace>/tags/block/<path>.json` (legacy `blocks` directories are also supported), with hover preview and per-file cursor restoration. A macro tag such as `#$(name)` cannot be resolved statically before expansion, so it keeps the macro colors and is not linked.
- An external predicate ID in `execute if/unless predicate <namespace:path>` is an underlined hyperlink too: `C-c g` opens `data/<namespace>/predicate/<path>.json` (legacy `predicates` directories are also supported), with hover preview and per-file cursor restoration.
- Successful jumps add both source and target paths to Find file history (target newest), so `C-p`/`C-n` in `C-x C-f` can switch back and forth between the files.
- A missing target or a cursor outside a jumpable link reports in the echo area; function/tag/predicate jumps are refused while a debug session is active, except for a selected execute-as caller UUID in the debug tree, which jumps to its `Game context → Entities` row.
- `C-c g` does not depend on the `Esc` prefix or terminal Ctrl+Enter modifier-key support and does not conflict with plain Enter, `C-g` cancel or `C-c C-g`.
- Hover preview: when the cursor rests on a resolvable function name/tag/predicate for about `650ms`, a character-bordered popup is drawn below the current line. Its title shows the link ID and its body shows target file lines. There is no fixed row/column cap: width grows naturally from the title and content, height shows as many content lines as fit below the current line, restricted only by the whole terminal boundary. Preview lines are syntax-highlighted by target type (`.mcfunction` commands/keywords/strings/numbers/macros/function links and tag/predicate JSON keys/strings/numbers/booleans/null), with syntax ANSI resets preserving the popup background. Parts of source lines outside the popup keep their original token colors; the overlay never changes buffer text, wrapping, the real cursor or window layout. For an already-called macro function (while paused in debug mode or after the most recent normal simulation/debug call recorded its arguments), resting on the leading `$` of a macro line for the same delay expands that line in place: the leading `$` is removed and each `$(key)` is replaced by its actual value; moving the cursor away or pressing a key restores the original line without modifying the buffer.
- The preview hides or is suppressed when the cursor leaves the link, a key is pressed, or the mode switches to minibuffer/prefix/debug; unresolvable targets, read failures or insufficient space below also show nothing. The terminal loop checks input every 16ms and drives the hover/diagnostic dwell timer at ~`100ms`; a handled key redraws immediately.
- Each file keeps its own last cursor and scroll state (`lineIndex`, `charOffset`, `topLine`, `leftColumn`, `goalColumn`): leaving via `C-c g`, `C-x C-f`, Dired or window-buffer replacement and returning restores that position; a file opened for the first time still starts at its default position.

### Windows

An Emacs **window** here is a viewport inside the terminal, not an operating-system window.

- `C-x 2` splits below and `C-x 3` splits to the right; the new window is selected and initially shows the same buffer with its own cursor and scroll state.
- `C-x o` cycles windows in layout order. `C-x 0` deletes the selected window; `C-x 1` keeps only it.
- `C-x ^`, `C-x -`, `C-x }`, `C-x {` resize by one row/column; `C-x +` restores equal 50/50 splits.
- Adjacent windows are separated by one-row/one-column box-drawing lines with dark gray styling.
- Minimum sizes prevent unusable splits. An overly small terminal collapses to the selected window with a message.
- Window deletion/replacement refuses to discard the only view of a modified buffer.
- `C-x C-f` and Dired affect only the selected window. Shared buffers share modification state but have independent cursors and scrolling.

### Editing, saving and display

- UTF-8 saving preserves the original BOM and LF/CRLF/CR line endings when possible; save errors leave the modified state intact.
- `C-x C-w` prompts before overwriting an existing different file and migrates breakpoints to the new path.
- Characters, wide characters, tabs and control characters are rendered with display-width awareness. Control/escape characters cannot inject terminal sequences.
- **Relative line numbers** follow Emacs style: the cursor's logical line shows its absolute line number, highlighted with an **orange background and bold white text**; other lines show their distance from the cursor line. A line with a diagnostic error (parse, argument-validation or runtime error) uses a **red background and bold white text** even when it is not the current line, and an erroneous current line uses red instead of orange.
- **Soft wrapping** wraps long source lines at the current window width. Wrapped rows preserve syntax highlighting and the current-line highlight; continuation rows keep blank line-number/marker gutters. Cursor visibility scrolling accounts for wrapped rows, inline summaries and trees.
- `.mcfunction` syntax highlighting is Catppuccin Mocha-inspired: command names blue (including `team`, `effect`, `kill` and `summon`), the rule name after `gamerule` (including inside `execute ... run gamerule`) and the tag name after `tag ... add|remove` bold bright cyan `#89DCEB` without checking whether the target exists, subcommands/keywords purple, strings green (the whole `say` message and string values in `tellraw` text components), numbers peach, comments gray-purple, the macro-line prefix `$` and `$(key)` placeholders inverse-colored (yellow background, black text), selector variables (`@e`, `@a`, `@p`, `@r`, `@s`) teal `#94E2D5`, parameter keys inside `[key=value,...]` purple `#CBA6F7` and parameter values soft green `#A6E3A1` (brackets, commas and equals signs remain plain). Inside selector `scores={...}`, objective names are bold bright cyan `#89DCEB` and scores/ranges are peach, while braces, commas and equals signs remain plain. Entity type tag references inside selectors (`type=#...` / `type=!#...`, e.g. `#namespace:path`) are bright cyan and underlined like function links. `execute as/at/in/positioned/entity/block` keywords are purple (as are `if`/`unless`); the dimension ID after `in` (with optional `minecraft:`) is pink `#F5C2E7`. In `execute if/unless block`, coordinates (`~` with offsets and numeric coordinates) use the number color `#FAB387`, block IDs are teal `#94E2D5`, `#block` tags are bright cyan underlined links, block-state property names are bold bright cyan `#89DCEB` with SNBT-colored values (strings green, numbers peach, booleans purple), and block-entity NBT uses the same SNBT token coloring. `summon` (including the `execute ... summon` subcommand) is command blue, entity IDs (which may omit `minecraft:`) are pink `#F5C2E7`, optional coordinates after `summon` and the three coordinates after `execute positioned` are peach, and summon NBT uses the same SNBT token coloring. `effect` command names (including `execute ... run effect`) are command blue; `give`/`clear`, `infinite` and `true`/`false` are keyword purple; target selectors/entity names use entity-target colors; effect IDs (with optional `minecraft:` prefix) are pink; and `seconds`/`amplifier` are peach numbers. `positioned` and `as` in `execute positioned as <targets>` use the keyword color, followed by the regular target-selector coloring. In `execute store result|success score <targets> <objective>`, `store`/`result`/`success`/`score` are keyword purple, selector targets use the selector colors above, other targets (player names/UUIDs/`#` fake players/`*`) and the objective are bold bright cyan `#89DCEB`, and `$(macro)` placeholders in either argument are yellow. For `execute if/unless score`, `score`, the comparison operator and `matches` are keyword purple, target/source selectors use the three-part selector colors, player names/UUIDs/`*` and both objectives are bold bright cyan `#89DCEB`, and the integer range after `matches` is peach. External predicate IDs in `execute if/unless predicate <namespace:path>` use bold bright cyan with an underline like function hyperlinks; `C-c g` opens the predicate JSON and hover preview works. The whole ID—including numeric path segments such as `random2.5`—is tokenized as one link, so the trailing `.5` is no longer colored as a number; inline predicate SNBT keeps its SNBT/number/string coloring. **`data` commands use dedicated argument highlighting**: storage resource locations in `data get block/entity/storage`, `data remove`, `data merge` and `data modify ... set/merge/append/prepend/insert/compute` (including `from storage`, `string storage` and `compute default`) and NBT path keys are bold bright cyan `#89DCEB`; path indices, `insert` indices and `get` `scale` are peach; quoted keys are green; `$(macro)` is yellow; and SNBT after `value`, `merge` or `compute default` uses SNBT token coloring (strings green, numbers peach, `true/false` purple and keys bold bright cyan). The three coordinates of `data get block <pos>` are peach, while bare player names, UUIDs and custom names in `data get entity <target>` are teal (quoted names stay green and selectors keep their existing colors and `type=#...` links); `data merge block <pos> <nbt>` coordinates use the coordinate color, `data merge entity <target> <nbt>` selectors, bare names and quoted names follow the `data get entity` rules, and NBT arguments of `data merge ...` use SNBT token coloring; `data modify block/entity` coordinates, targets and NBT paths follow the same rules, so for example the `DeathLootTable` path key in `data modify entity @s ... DeathLootTable ...` is bold bright cyan. In `data modify ... from/string (block|entity|storage)`, the target keyword, coordinates, entity target, storage ID and path use the same colors, and slice start/end indices are peach; in `compute default|block|entity (integer|float)`, the target and type are keyword purple, block coordinates are peach, entity targets use entity-target colors, and the following numeric-provider SNBT uses SNBT token colors. `execute if/unless data storage ...` storage IDs, paths and SNBT conditions use the same rules without affecting the following `run` execute structure. JSON tag files under `data/<namespace>/tags/...` (function tags, entity type tags, etc.) get read-only JSON highlighting: object keys bold blue, string values soft green, numbers peach, `true/false/null` purple and comments gray-purple, without changing text, width, cursor or scrolling.
- Every `.mcfunction` line that actually contains a function invocation has a green **`ƒ`** marker in the left gutter. This covers direct `function`, `execute ... run function`, `execute if/unless function`, and `return run function`. The marker is separate from breakpoint dots and the yellow pause arrow, and does not disappear when the command is horizontally scrolled or cropped.
- Directories use a simplified Dired: `../` appears first, directories sort before files, `Enter` opens a file/enters a directory, and `^` goes to the parent. Marking, renaming, deleting and searching are not implemented.

The main editor currently has no undo/redo, incremental search or configurable window-layout persistence; region selection, clipboard operations, soft wrapping and persistent breakpoints are implemented.

### Interactive tutorial (start menu / `M-x tutorial`)

- The start menu has an `Interactive tutorial...` button that opens the lesson list. The menu shows which of the ten lessons are complete and the overall progress; each lesson opens an interactive one-action-at-a-time flow. The example files contain runnable commands, while the instructions are shown as the current step in the panel and the echo area:
  1. Lesson 1: editor basics (12 steps) - the interface tour (file window, tutorial panel, mode line, echo area), four separate cursor-movement drills for up/down/left/right, typing a comment and saving with `C-c s`, running with `C-c C-r`, and switching to the output window with `C-x o` and back;
  2. Lesson 2: cursor quest (13 steps) - a 64-line challenge map with 13 checkpoints: `[1DOWN]`, `[2UP]`, `[3RIGHT]`, `[4LEFT]` for the four directions; `C-e`/`C-a` for line end/start on the long line; `M-f`/`M-b` to reach the `§` after `TENGOAL` and the start of `TENGOAL`; `M-<`/`M->` for buffer start/end; and finally `C-v`/`M-v` to jump to the lower/upper page and fine-tune onto `[11PAGEDOWN]` and `[12PAGEUP]`. A level advances only when the cursor is on the checkpoint (for bracketed labels that means the LEFTMOST `[` character, not the digits or the middle; `C-e` is the line end and `C-a` is the line start) and the matching movement command was used (for example, `M-f` must increase the word-forward count); pressing Enter or random arrows does not pass. Every step states its exact target.
  3. Lesson 3: windows, prefix keys and M-x (5 steps) - `C-x 2` split, `C-x o` switch, the focused-window mode-line explanation, `C-x 1` close, and opening an example with `C-x C-f` plus Tab;
  4. Lesson 4: run your first commands (3 steps) - `C-c C-r`, `C-x o` to view `*RedTrace Output*`, and return;
  5. Lesson 5: `execute` conditions and storing results (3 steps) - run an example with `if`/`unless data` and `execute store result` and inspect the output;
  6. Lesson 6: functions and macros (5 steps) - run the entry function, view the output, return, then put the cursor on `rt_tutorial:greet_macro` and wait about 300 ms; the hover preview appears and advances the step automatically; finally press `C-c g` to open the function;
  7. Lesson 7: breakpoints and debugging (13 steps) - press `C-x space` on the first `say` line (the line directly above `execute ... run function`) to set a breakpoint (a red dot appears in the gutter), `C-c C-d` to enter debug mode, and `C-c C-r` to start and pause at the breakpoint; at the pause press Enter to expand Game context, use `C-n`/`C-p` to select `Storage` and `rt_demo:demo` level by level and expand `count`; press `C-c s` to show the execute preview tree for the next `execute ... run function` line and the `i Into / s Over` prompt (the prompt stays in the echo area), then press `i` to step into `debug_step.mcfunction`; inside the function press `C-c s` to step over one line, `C-c n` to continue to the end, and `C-c C-q` to leave debug mode;
  8. Lesson 8: server, client and game context (6 steps) - how to start a manual server with `M-x` and `mts -s`/`mts -rs` (including `-Xms`/`-Xmx`, EULA/download and `Settings -> Minecraft server`); **once the server reaches `RUNNING` step 1 advances automatically**, and pressing Enter still skips it if you do not want to start a server now; then actually press `M-x`, type `mts` and press Enter to view the usage (help only, no server is started); also explains `mts -j "PlayerName"` to join a client, `mts -c`/`-u`/`-ue`/`-us` server commands, `C-c C-l`/`C-c C-w` to load/save game context, and the gray/yellow/green server status at the right end of the mode line;
  9. Lesson 9: editor tools and diagnostics (12 steps) - practice `C-SPC` to set a mark, move the cursor to select a region, `M-w` copy, `C-g` cancel, `C-x h` select all, `C-w` cut, `C-y` yank the text back and `C-c s` save; then explains Dired with `C-x C-f` (Enter opens, `^` goes up, directory lists are read-only), the `C-c !` diagnostic card and Esc, `C-c g`/hover links for functions/tags/predicates/blocks/entities/items, `M-x` completion/history, `M-g g`, `C-l`, and `C-x +`/`C-x ^`/`C-x -`/`C-x }`/`C-x {` for navigation and window sizing;
  10. Lesson 10: commands and data reference (7 steps) - four reference steps cover `data`/NBT, scoreboard and world commands, `say`/`tellraw`/`title` output, and `execute`/`function`/`return` with macros; then actually press `C-c C-r` to run a practice file containing `data merge`/`data get`, `scoreboard` and `execute store`, view the results with `C-x o`, and return.
- The Cursor Quest map opens as a read-only buffer: the mode line shows `[RO]`, editing attempts only report that the buffer is read-only and never damage the checkpoints, and manual opens through `C-x C-f`/`M-x find-file` keep it read-only too. The lesson draws no whole-window spotlight, so the map, cursor and checkpoints keep their normal highlighting instead of being covered by the tutorial highlight.
- The first time a lesson is opened, RedTrace copies its built-in example from the JAR to `tutorial/<language>/` in the application directory (multi-file lessons keep the `data/.../function/` layout). Reopening a lesson never overwrites your edits. Completion progress is stored in `tutorial/progress` and is kept when the interface language changes.
- Built-in examples are written only on first open or reset. Files generated by older versions are not upgraded automatically; to get the updated debug example (`execute ... run function`) and commands practice file, use `Reset tutorial examples` in the lesson list (this clears progress) or delete `tutorial/<language>/` and reopen the lessons. The new cursor-quest file is copied automatically unless a file with that name already exists.
- Selecting a lesson opens a read-only `*Tutorial*` step panel on the right. Its top shows the lesson/step numbers and the current step; below it is a fixed interface legend: left is the file window, right is this tutorial panel, the bottom row of the file window is the mode line (`-- NORMAL --` editable, `-:**-` unsaved changes), and the very bottom row is the echo area. The panel stays visible independently of bottom messages, is excluded from the `C-x o` window cycle, and is restored after window splits/deletions. The echo area also shows the short `[Tutorial N/10 | Step M/K] instruction` summary; when the debug `i Into / s Over` prompt is active, that prompt stays in the echo area.
- Spotlight highlighting is kept only for the actual interface tour: Lesson 1's first four steps highlight the file window, tutorial panel, mode line and echo area one at a time. Later action steps no longer cover the content with a whole-window yellow spotlight, so code syntax highlighting, regions, the cursor, the paused debug line, the Game context tree and execute trees keep their original styles. Steps that specifically explain the mode line or echo area still highlight that single strip and draw the connector.
- The focused window's mode line is reverse-highlighted; switching windows with `C-x o` moves the lit mode line with the focus. The windows lesson pauses briefly after splitting windows to explain and highlight this.
- For single-line strips such as the mode line and echo area, no arrows are used: a thick solid-block connector is drawn from the tutorial panel on the right. It travels left across the current step row, then straight down the target column, and ends with a red dot on the target row. The connector is deliberately very prominent and temporarily covers whatever lies along its path; it only affects rendering and never modifies files or the cursor.
- Lesson 1 drills cursor movement with four separate steps: down (`C-n`/Down), up (`C-p`/Up), right (`C-f`/Right) and left (`C-b`/Left). Enter inserts a new line and does not complete the down step. Lesson 2's cursor quest turns line start/end, word movement, buffer start/end and paging into checkpoints that must actually be reached; it no longer gives only a paragraph of commands to try. Lesson 9's `M-w`, `C-w` and `C-y` steps are verified against the real buffer and echo-area feedback, and the last step saves the restored file.
- Cursor Quest checkpoints are evaluated immediately after each handled key instead of waiting for a periodic refresh; the terminal loop checks input every 16ms and redraws immediately after a key, while the hover/diagnostic and server ticks still run at about 100ms.
- Only the current step is shown, not the future ones. Completing the requested action (reaching a checkpoint, saving, splitting a window, running, viewing the output window, setting a breakpoint, expanding a debug tree, waiting for a hover preview, stepping in the debugger, and so on) immediately advances to the next step and refreshes both the panel and the bottom summary. Unrelated actions do not advance; action feedback may appear briefly and the current step returns after the next movement or key. The debug `i Into / s Over` prompt takes priority in the echo area while the current step remains visible in the panel. A lesson is recorded as complete only after all its steps finish, then `[done]` and “%d of %d lessons completed” update.
- When a tutorial lesson finishes, the read-only `*RedTrace Output*` window opened by that tutorial run is closed automatically, returning to the file window and tutorial panel. The mode-line badge shown in the interface tour and step instructions follows the current language: Chinese shows `-- 普通模式 --` and English shows `-- NORMAL --`.
- `Reset tutorial examples` opens a confirmation page; confirming overwrites the current language's lesson files and clears progress.
- In a tutorial file, press `C-c C-t`, `C-c t` or run `M-x tutorial` to return to the lesson list; unsaved changes or an active debug session block the shortcut with a message so content is not lost. The examples use `data storage`, so they can be rerun without relying on pre-existing scoreboard objectives.

### Diagnostic cards (`C-c !`)

- In a `.mcfunction` buffer, put the cursor on an error line and press `C-c !` (or `M-x show-diagnostic`) to show a floating card. Leaving the cursor on the same line for 300ms also opens it automatically, while diagnostic rows take priority over function-link previews. The card overlays only part of the screen and never changes buffer text, the cursor or saved content.
- The title shows the line number, the column for parse errors, and the kind: **Parse error**, **Invalid argument**, **Not supported** or **Runtime error**. The body shows the original command with syntax highlighting, a `^` caret under the error column, the reason, and optional repair suggestions and hints. The bottom border shows `Esc close`.
- Parse errors are collected from the current buffer text, including unsaved edits:
  - An unknown or misspelled command shows `Unknown command "exectue"`; when it is close enough to an implemented command, the card adds `Did you mean "execute"?`.
  - A known vanilla command such as `give` or `teleport`, or a command/syntax not implemented yet, is labelled **Not supported** and lists the top-level commands supported by this version.
  - Other syntax errors are translated to explanations such as “Command is incomplete.” or “Unexpected … here.” while keeping the line and column.
- Invalid arguments: in the editor, `gamerule` is checked against the same 58-rule table, value types and ranges used at runtime, with case-sensitive names. For example, `gamerule keepInventory true` immediately shows `Unknown game rule: keepInventory` and `Did you mean "keep_inventory"?`; a non-boolean value for a boolean rule or a non-32-bit integer for an integer rule is marked at the value's column. The check covers `execute ... run gamerule`, `return run gamerule` and nested `execute`; macro-expanded lines remain a runtime concern. A line with a static diagnostic is not replaced by a generic runtime error.
- Runtime errors: failures in normal simulations and debug runs also produce cards while the corresponding buffer content is unchanged. The reason is the same command-error text used in `*RedTrace Output*`. A column and caret are shown only when the offending token can be located in an “unsupported …” message; otherwise the card shows just the line number and original command instead of inventing a column.
- `Esc`, cursor movement or any other key closes the card. After `Esc`, automatic hover stays suppressed until the cursor leaves the error line and returns. With no diagnostic on the line, `C-c !` explains that in the echo area; non-`.mcfunction` buffers report that only those files are supported.
- Cards wrap to the window width (up to 100 columns), including long commands and hints. If the terminal is too short, the title and leading content are preserved and the last visible row ends with `...`.

### Terminal and exit codes

- `ConsoleMain` requires a real interactive terminal (TTY). Redirected output, CI and other non-interactive environments report the problem and return exit code `2`. Gradle `run` or IDE run windows without a real terminal should instead run `java -cp ...` or `java -jar ...` directly in Windows Terminal / PowerShell.
- Exit codes: `0` normal exit or help/version; `1` terminal read/write error; `2` argument error or not an interactive terminal.

## Debugging

### Breakpoints

- Move to a line in a `.mcfunction` buffer and press `C-x space` to toggle a breakpoint. Breakpoint rows show a pink/red `●`; the echo area reports `Breakpoint set at file:line` or `Breakpoint cleared at ...`.
- Breakpoints are stored by normalized absolute file path and 1-based line number. They survive editing operations that shift lines, Save As migration, and editor restarts.
- Default persistent file:
  - Windows: `%APPDATA%\RedTrace\breakpoints.properties`
  - Other systems: `~/.redtrace/RedTrace/breakpoints.properties`
- Override with `-Dredtrace.breakpoints.file=...`.
- `C-c C-r` in debug mode snapshots the current breakpoints into the debug session. Breakpoints can also be changed while a session is paused or running.
- Breakpoint toggles are persisted immediately. Inserting/deleting lines adjusts saved line numbers; malformed config entries are ignored.

### Running and stepping

- Debug mode uses the same server-backed command path whether or not execution is stepped: running directly without breakpoints, continuing with `C-c C-n`, and stepping with `C-c s` / `C-c i` all use the same `ServerCommandMirror`; stepping only changes where execution pauses. For the server-backed normal-mode path, see “Debug output window”.
- `C-c C-d` enters debug mode; `C-c C-r` starts the saved `.mcfunction` asynchronously with breakpoints and leaves focus in the source window. Output goes to the read-only `*RedTrace Output*` window on the right. `DebugSession` is started only after the Minecraft 26.3 server is ready and its startup sequence has completed; see “Minecraft server settings” for server startup, freeze, gamerule synchronization, entity snapshot and cleanup behavior. During the debug simulation, every locally successful final command (including commands inside functions, `execute ... run`, `return run` and commands after macro expansion) is sent to the server one by one in execution order; `execute`, `function`, and `return` are only local scheduling containers and are not re-sent. Each leaf command under `execute ... run` is instead sent with its final context as `execute as <executor-UUID> [at <position-entity-UUID>] [positioned <final-coordinates>] run <leaf-command>`, once per entity branch reaching `run`; every matched `as`/`at`/`positioned as` entity appears in its corresponding command (with `positioned as` represented by its resolved absolute coordinates), and when `positioned` overrides the position after `at`, both the `at` entity and the final absolute coordinates are kept. Leaf commands inside functions and `if/unless function` conditions inherit the owning execute context. Conditions, `store` and function scheduling are still decided only by the local interpreter. Before launch, the real server is prepared on demand: when it is missing or the EULA has not been accepted, RedTrace asks for EULA acceptance directly (skipping the prompt if already accepted); after acceptance it automatically downloads missing files and resumes this debug start. If Java is unavailable, the download fails or the server process cannot be created, the debug run does not start.
- `C-c C-n` continues to the next breakpoint/completion. The yellow pause arrow, blue highlight and inline summary disappear while running.
- `C-c C-f` releases or re-locks the source-file cursor while paused. After release, up/down arrows, `C-n`/`C-p`, `C-b`/`C-f`, page keys and similar movement keys no longer operate the inline game-context and execute tree; they move the file cursor normally and scroll the viewport so code below the paused line can be inspected. Pressing `C-c C-f` again returns the cursor to the paused line and redisplays its inline summary and debug tree. Stepping, continuing, hitting another breakpoint or leaving debug mode automatically restores the lock. It is available only while paused in the paused source window, and only movement/scrolling is enabled—editing remains blocked during debugging.
- Ordinary breakpoint/step pauses happen **after** the command executes, so the inline summary describes the command just executed.
- A breakpoint on a function-invoking line pauses **before** the call, so you can decide whether to enter it.
- `C-c i` steps into a called function and opens its `.mcfunction`; `execute ... run function` and `return run function` are supported too. The caller buffer and cursor are restored when debugging ends.
- `C-c s` is step over. When the next executable command does not call a function, step over and step into behave the same.
- When the next executable command **will call a function** and is not handled by the branch-by-branch stepping below, `C-c s` asks before executing it:

```text
Next line calls a function: i Into  s Over  (C-g Cancel)
```

  - `i` / `C-c i`: step into
  - `s` / `C-c s`: step over; execute the whole function without pausing inside it
  - `C-g` / `Esc`: cancel and restore the previous paused state
  - While the prompt is open, arrows, `PageUp`/`PageDown`, `C-n`/`C-p`/`C-f`/`C-b`/`C-a`/`C-e`/`C-v` remain available for cursor/tree navigation, and `Enter` still toggles tree nodes. The prompt stays visible.
- `C-c s` prediction is read-only and respects the current storage, scoreboard, game-context entities, current execution source (executor index and position), data-pack and bundled vanilla 26.3 entity-type, block and item tags, and execute conditions:
  - `execute ... run function` with a false `if`/`unless` condition does not prompt because the function will not run.
  - `as`, `at`, `in`, `positioned` and `positioned as` are evaluated branch by branch; `type=#namespace:path` resolves entity-type tags from the data pack and bundled vanilla 26.3 data. A zero-match `as`/`at`/`positioned as` interrupts the branch and does not prompt or display "conditions passed".
  - An `as` preview node lists the matched callers by entity UUID, rendered as an underlined hyperlink, with the rest of that caller's conditions, stores, nested subcommands and `run` steps nested underneath.
  - Deterministic conditions (`data storage`, `predicate`, `score`, `items`, multiple conditions, `store`, nested execute) are evaluated against a snapshot without side effects. `if/unless items` resolves item tags from data-pack and bundled vanilla 26.3 data; arbitrary SNBT slot sources remain unsupported.
  - When the preview determines that the next command will call a function in the ordinary single-branch case, pressing `C-c s` first shows a read-only **execute condition preview tree** on that line, then displays the step prompt. Cancel restores the previous line and trace.
  - Conditions using `if/unless function` or random providers are not pre-evaluated; a conservative confirmation is shown instead.
- `execute ... run function` with multiple predicted function-call branches steps branch by branch: when the preview determines that a command has more than one target branch that will actually reach a function call, `C-c s` / `C-c i` enter branch-stepping mode instead of asking once for the whole `execute`. In target-selector order, the debugger pauses before each branch invokes its function and the echo area shows the branch number, total and the first eight characters of the `@s` UUID, for example `Function call branch 1/2 (00000001…): i Into  s Over  (C-g Skip remaining)`; the `execute` line stays highlighted and the current `execute` execution-tree snapshot is shown below it: the root names the branch being asked, completed branches show their real `run` node and result, and the current branch shows its pending command and waiting choice. `i` enters only the current branch's function; after you finish and return, the next branch is asked. `s` runs only the current branch's function completely and then asks for the next branch. After the last branch the debugger pauses on the `execute` line so you can step or continue. `C-c C-n` / `C-c n`, or `C-g` at a branch prompt, cancels the remaining branch prompts and continues the remaining branches. Branch order follows the target selector; use `sort=nearest`/`sort=furthest` and `limit` for a stable order. Single-branch commands and cases where the preview is not deterministic keep the original whole-line prompt.

### Inline execution summaries and trees

Only the current paused line is highlighted, with its inline execution summary and trees shown below it. The paused source line keeps mcfunction syntax highlighting for commands, keywords, strings, numbers, selectors, tags, entity IDs and the underlined function-name link, using a palette darkened for the pale-blue background. Previous summaries are cleared on the next stop; text/files are never modified by summaries.

- A pale blue block contains a blank line, summary lines, a blank line, and interactive trees. The yellow `▸` pause arrow is at the left gutter, alongside the pink breakpoint dot if present.
- Summaries include chat (`say`/`tellraw`), `data get`, storage changes (including before/after differences for `data modify`, `data remove` and `data merge storage`), scoreboard and game-rule changes, command errors, function call/completion and failures.
- Storage, scoreboard and game-rule mutation rows show **old value → new value**, including `(不存在) → new value` for newly created values, and red highlighting for changed rows. Storage rows use the storage tree; score changes mark the holder node, removed scores mark their still-existing objective parent with before/after score maps, added/removed objectives mark the objective node or the Scoreboard root, and changed gamerules mark the rule node. Currently only storage, scoreboard and game rules produce these node-level diffs; entities, entity NBT, teams and blocks do not yet produce old→new rows.
- **execute execution tree**: every executed `execute` command adds a tree under the paused line showing the overall result, each `if`/`unless` subcommand and its result, detailed checks, stores, and the `run` command/result. For example:

```text
▾ {} execute 执行结果：成功，result=1
  ├ ▾ {} unless 子命令：通过
  │   ├ "" NBT 存储：minecraft:__memory__
  │   ├ "" 匹配模式：{break_0:1}
  │   └ "" 匹配结果：result=0
  └ ▾ {} run 子命令
      ├ ▾ {} 数值提供器计算树：整数 → 5
      │   └ ▾ {} add：整数求和
      ...
      ├ "" 运行命令：data modify storage minecraft:__memory__ ...
      └ "" 执行结果：成功，result=1
```

- **execute as callers**: an `as 子命令` node contains one child per caller entity selected from the game context, labelled with that entity's UUID. The UUID is an underlined hyperlink and the branch's subsequent conditions, stores, nested subcommands and `run` result are nested under the caller. With the caller row selected, `C-c g` expands and selects the matching row under `Game context → Entities`; a missing entity reports `Entity not found in debug tree: <UUID>`.
- When a top-level entity node in the `Game context → Entities` tree is selected (its label shows the entity's canonical UUID), pressing `C-c g` sends a clickable teleport `tellraw` through the debug server: the green underlined text `[点击传送至 <UUID>]` runs `tp <x> <y> <z>` (the entity's `Pos`) when clicked, and hovering shows the name (resolved with that UUID as its selector), the entity type (localized from `id`) and the canonical UUID; the hover uses `show_text` because 26.3 only displays `show_entity` hover when F3+H advanced tooltips are enabled. Merely selecting a node, moving with arrow keys/`C-n`/`C-p` or left/right, or jumping to the entity node from an `execute as` caller UUID link with `C-c g` does not send anything; the entity node must be selected and then `C-c g` pressed. Entity field children do not trigger it. The command is sent with the server `send` path without waiting for console feedback; when the debug server is not running the echo area reports it and nothing is sent, and a node lacking `UUID`, `id` or `Pos` also sends nothing.
- **Predicate trace tree**: recursive details for `all_of`, `any_of`, `inverted`, `int_value_check`, `float_value_check`, `storage`, `random_chance`, `entity_scores`, and `weather_check` predicates. Value providers in predicates show their type, inputs, intermediate values and result.
- **Numeric provider computation tree**: `compute default ...` and `data modify ... set compute (default|block|entity) ...` show a recursive tree of the provider expression, including constants, storage values, arithmetic nodes, inputs, results and nested providers. This tree also appears inside an `execute ... run data modify ...` trace.
- `run` command text is sliced from the original input character stream, so user spacing and formatting are preserved.
- Storage/scoreboard/execute/numeric-provider trees use the same interactive tree widget: `C-n`/`C-p` or up/down select nodes; `Enter` expands/collapses branches; `C-b`/`C-f` or left/right move among expandable nodes; trees scroll with selection.
- The tree and summary block participates in viewport scrolling; moving the cursor keeps it visible on screen, including wrapped source rows.

### Debug output window

- `*RedTrace Output*` is a read-only virtual buffer with no file, modification state or persistence. The selected/source window remains focused.
- `C-c C-r` in normal mode runs once without breakpoints or pausing and uses the current game context. When a Minecraft lifecycle is injected or a verified `server.jar` is installed in the configuration directory, it starts the Minecraft server asynchronously, performs the same `tick freeze`, gamerule synchronization and entity snapshot loading as a debug run, and executes the simulation in the background with the server command mirror: on-demand non-dummy score synchronization, server-first `tellraw` followed by formatted local logging, and server-first `tag`/scoreboard target removal all follow the same path. On success it shows a normal `RedTrace simulation run` report, then stops and cleans up the server. If server startup fails, the server exits before starting, or the background simulation throws, RedTrace stops the server, falls back to a local synchronous simulation and appends the reason to the echo area. Debug mode always uses the same server-backed command path whether or not the session is stepped; breakpoints and stepping only control pausing.
- Repeated runs reuse and refresh the right-hand output window. If it was closed/replaced or there is insufficient space, RedTrace recreates it or reports an error.
- While the server is starting or the normal server-backed simulation is running, another run, entering debug mode and text editing are rejected; they become available again after completion.
- Reports start with `RedTrace simulation run` / `RedTrace debug simulation`, `File:`, `Status:` and `Commands: N  Failed: M`, followed by chat output (directly shown, with ANSI styles and no `[聊天]` prefix), `[数据]`, `[警告]` and `[错误]` records. Debug reports do not contain pause-log spam.
- Normal mode rejects unsaved buffers or non-`.mcfunction` files.
- Editing, opening another file, Save As, deleting windows or replacing buffers while a debug session is active is rejected to prevent source/breakpoint mismatch.

### Manual server commands

- Type the whole command directly at `M-x`; no second prompt opens. `mts` or `minecraft_test_server` alone only shows usage and sends nothing; `mts -c "..."` runs a server command, `mts -u` (update_all) refreshes all server state (currently entities and all objectives), `mts -ue` (update_entity) re-queries and refreshes the game-context entity list, and `mts -us` (update_scoreboard) refreshes entities and synchronizes every objective's scores, including dummy objectives and vanilla statistic criteria, `mts -j "<player>"` (join_client) starts a new Minecraft 26.3 client with that offline player name and automatically joins the current server, `mts -s [-Xms<size> -Xmx<size>]` (start_server) starts the server manually, and `mts -rs [-Xms<size> -Xmx<size>]` (reset_start_server) starts it manually after clearing generated runtime data. Both names are equivalent; an empty `M-x` Enter repeats the last full extended command, including `mts` arguments.
- `-c` requires the command in double quotes (with or without a leading `/`). Write a double quote inside the command as `\"` and a backslash as `\\`; other backslash sequences are preserved. For example, `mts -c "say \"hello\""` sends `say "hello"`. Missing quotes, an unclosed quote, an empty command or trailing arguments after the closing quote only show usage and send nothing. The `-j` player name must also be double-quoted and may contain only 3–16 letters, digits or underscores; an invalid value only shows usage.
- `-c`, `-u`, `-ue`, `-us` and `-j` are available while an active debug run exists (whether the server was started automatically or a manual server is reused) and the Minecraft server is `RUNNING`; outside debug mode they are also available whenever a manual server is running. If no server has been started, the server is still starting, or it is not ready, the echo area explains why. `-s`/`-rs` themselves do not require debug mode.
- Manual server lifecycle: `mts -s` keeps generated runtime data such as worlds and logs; `mts -rs` performs the same cleanup as automatic debug startup before launching, keeping `server.jar`, `eula.txt`, `server.properties` and `server.jar.sha1`. `-Xms`/`-Xmx` may follow `-s`/`-rs` in either order using Java size syntax (for example `512M`, `2G`); omitted values leave the JVM defaults. Only one Minecraft server may run at a time: another `-s`/`-rs` reports the existing manual server (including while it is starting), and a manual server cannot be started while a debug or normal simulation is active.
- Before starting a real server (manual `mts -s/-rs`, debug startup and similar paths), if the server is not installed or the EULA has not been accepted, RedTrace asks directly whether to accept the EULA. After acceptance it automatically downloads and verifies a missing `server.jar`, then resumes the original operation; an installed server only has `eula.txt` written and continues, with no need to open settings first. If EULA was already accepted but the server is missing, downloading starts immediately; declining the EULA, a failed download or unavailable Java cancels that start and reports the reason.
- When a debug run or normal `C-c C-r` starts while a manual server is already running or starting, RedTrace reuses it without launching a second server, and ending the debug run does not stop it. Without a manual server, a temporary server is still started automatically and is stopped and cleaned when the simulation ends, fails, is cancelled, or debug mode is left. A manual server executes `/tick freeze` as soon as it becomes ready; while reused, RedTrace keeps it frozen while synchronizing game rules and entities, and ending or cancelling the simulation does not unfreeze it (there is no `tick unfreeze` restoration step); the server process and generated runtime data remain. Exiting RedTrace stops a manual server that is still alive but does not clean its world or other generated data.
- `-c` is sent through a background serial thread to the server console. Returned text is appended to `*RedTrace Output*`; the echo area shows a one-line response or a short `Line one | Line two` summary, while longer/multi-line responses show a “returned N lines” summary.
- `-ue` reruns `execute as @e run data get entity @s` and replaces the game-context entity list with every returned entity; `@e` is not filtered by type, so players are kept. If returned entities lack `id`, it also runs `execute as @a run data get entity @s UUID` and adds `id:"minecraft:player"` only to matching player UUIDs so `@a`, `@p` and `@r` can recognize them; other entities without `id` are kept as returned and no `say` probe or display-name type guess is sent. On success the echo area shows the refreshed count and, while debug is paused, the `Entities` tree node is rebuilt immediately. A failed query keeps the previous entity list and reports the error; when there are no entities the query produces no text feedback and the refreshed list is empty.
- `-us` refreshes entities and restores player types on a background thread, then runs one `scoreboard players list <UUID>` per context entity with a UUID (all commands sent as one batch), parses all objective scores for that entity (including dummy and non-dummy criteria), and only after the batch succeeds writes entities and scores to the UI thread in one step. Online-player score headers use the player name and are mapped back to the entity UUID by batch query order; requested objectives missing from a holder's list clear that UUID's old record. On success the echo area shows entity, objective and score counts and the debug tree is rebuilt while paused; a failure keeps the old data and reports an error. Local scores of virtual/offline holders (such as `Virtual` or `#fakeplayer`) stay unchanged. When the local scoreboard has no objectives, no request is sent and it only reports that there are no objectives to update. On-demand automatic synchronization still refreshes only non-dummy objectives before scoreboard-reading commands.
- `-u` runs every update category in order (currently entities plus all objectives, including dummy ones), then reports “Refreshed all Minecraft server state: entities, objectives, scores” in the echo area; a failure keeps the old data. New update categories are added to the same full-update pipeline. A player join detected from a server log line that starts with the player name and ends with `joined the game` (for example `Steve joined the game` or the 26.3 `System chat: Steve joined the game` form) also triggers one automatic full update. While a debug session is paused it is fetched on the background thread and applied together; while a debug or normal server-backed simulation thread is running, it is completed on that simulation thread before its next command, so the UI thread never mutates the context concurrently. Player chat lines with the same wording and `[Server]` text are not mistaken for join events.
- `mts -j "<player>"`: while the Minecraft server is running and either an active debug session exists or the server was started manually, RedTrace starts a **new independent client process** using the official Java Edition 26.3 files in RedTrace's temporary client directory, with `<player>` as an offline username, and joins the current server through `--quickPlayMultiplayer`. The player name must be 3–16 letters, digits or underscores and must be double-quoted. On first launch (or when the game directory's `options.txt` is still the minimal file generated by RedTrace), RedTrace selects the closest version from Minecraft installations on this computer and copies its `options.txt`: unmodified vanilla versions take priority over modded versions; among vanilla versions, version number and release stage are compared, preferring releases and newer pre-releases/snapshots; for the same version, a version-isolated configuration is preferred over the shared installation-root configuration. Candidate directories include the standard official launcher directory, the Microsoft Store directory, and game directories configured by BakaXL; the source installation is read only and never modified. A complete existing client configuration is not overwritten. After import, `lang` is still set to the current RedTrace interface language (for example `zh_cn` for Chinese), and the language/accessibility onboarding and multiplayer warning are disabled, while video, key bindings and other settings are preserved; the imported version is written to `*RedTrace Output*`. Every invocation starts a new process; the result and client log path are written to `*RedTrace Output*`. While client files are being prepared for the first time, the echo area continuously shows metadata resolution, file checking, download percentage (downloaded/total MB and completed/total files) and the launch stage; after the client window starts it shows the process id and join address. When the player joins, RedTrace sends `op <player>` to the server console for the client it launched (using the original launch name so mixed-case names keep the correct offline UUID); when that player leaves the server (`left the game` or `lost connection`), the corresponding client process is closed automatically. External players do not receive OP, and another player's departure does not close this client; clients launched this way are closed only when the server process stops (including the temporary server automatically stopped when a debug run ends), when their own player leaves the server, or when RedTrace exits. Starting or ending debug and ordinary simulations that reuse a manual server do not itself close clients. The RedTrace debug server forces `online-mode=false`, so no Microsoft login is needed for an offline username.
- The client directory defaults to the `minecraft-client/` temporary folder beside the RedTrace executable and contains the downloaded 26.3 version JSON/jar, libraries, assets, game directory, natives and runtime logs. It can be changed at `Settings... → Minecraft server... → Client directory`, accepts a path relative to the JAR directory or an absolute path, and empty restores the default; the configuration key is `mc_client_dir`. Client files are downloaded only from Mojang's official servers, and the first run may download a large number of files; the echo area shows the current stage, download percentage and downloaded/total size. The client jar, libraries and asset objects are SHA-1 verified; installation and launch both run on a background thread. RedTrace's JARs do not bundle client files, the release workflow uploads only RedTrace's own JARs, and the `minecraft-client/` directory is ignored by Git.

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

## Supported commands

Comments start only when the very first character of a line is `#`. A `#` after leading whitespace or elsewhere in a line is not a comment (for example `say` keeps it as message text; other commands reject it as a syntax error).

### Target selectors

Command targets are now selectors over the pure-data entity list in `GameContext.entities`:

```mcfunction
@e
@a
@p
@r
@s
@e[type=minecraft:pig,distance=..5,limit=1,sort=nearest]
@e[x=0,y=64,z=0,dx=10,dy=5,dz=10,nbt={data:{owner:"Alice"}}]
@a[gamemode=!survival,gamemode=!adventure]
@e[scores={myscore=10,bar=1..5}]
```

- Variables: `@e` all entities, `@a` all players (`id` is `minecraft:player`; the type is restored by UUID when entities are refreshed from the server), `@p` nearest player, `@r` random player, `@s` current executor.
- `distance=<range>` matches Euclidean distance from the selector origin (`..5`, `3..`, `2..8`, exact values; negative/invalid ranges error).
- `x/y/z` set the selector origin as absolute coordinates or `~` offsets from the current execution position; `dx/dy/dz` define an inclusive box cornered at that origin.
- `type=<entity id>` / `type=!<entity id>` matches entity `id` with optional `minecraft:` namespace; `type=!#namespace:path` / `type=#namespace:path` reads `data/<namespace>/tags/entity_type/<path>.json` (also accepts `entity_types`), recursively expands nested tags and supports `required:false`. The `minecraft:` namespace also bundles all 49 vanilla 26.3 entity-type tags from the official client JAR, including `impact_projectiles`; a data-pack tag with the same ID is appended to the vanilla tag by default and replaces it when it sets `replace:true`. `type` may be repeated, and every condition must match.
- `nbt=<SNBT compound>` / `nbt=!<SNBT>` matches NBT subsets using `NbtMatcher` (expected compound keys must exist and match recursively; lists/arrays require equal length and order; scalars require the same NBT type and value). `nbt` may be repeated, and every condition must match.
- `gamemode=<mode>` / `gamemode=!<mode>` matches players only. Modes are `survival`, `creative`, `adventure` and `spectator`, read from player NBT `playerGameType` (0/1/2/3; a missing field defaults to survival, while non-numeric or out-of-range values match nothing). Non-player targets are always filtered out, even with a negated condition. `gamemode` may be repeated, and every condition must match; for example, `@a[gamemode=!survival,gamemode=!adventure]` selects players who are neither in survival nor adventure. This implements Java Edition syntax; Bedrock Edition `m` and `default` are not supported.
- `scores={objective=range,...}` filters entities by their scores in the current scoreboard. Each value accepts an exact score such as `10`, `10..12`, `5..`, `..15` or the full `..`; ranges are inclusive and their bounds must be 32-bit integers. Every objective condition must match, and the same objective may be repeated (all repeated conditions apply). An entity with no score for that objective does not match and is not treated as having score 0. A missing objective simply matches no entities and is not a command error; `scores={}` adds no filtering. A selector may contain only one `scores` option, with all objectives in that single `{...}`; repeated `scores`, invalid or inverted ranges and Bedrock's `!` negation produce command errors. Selectors using `scores` are detected as scoreboard reads and synchronize server scores beforehand when needed.
- `limit=<positive int>` and `sort=nearest|furthest|random|arbitrary`; `@p/@r` default to `limit=1`, `@p` defaults to nearest and `@r` to random.
- `team=<team name>` / `team=!<team name>` filters by membership in the current team collection; team names are case-sensitive, and it composes with type/tag/nbt/scores/distance/etc. `team` may be repeated with positive and negative conditions, and every condition must match. `team=red` matches only members of team `red`; `team=!red` matches every entity not in team `red` (including entities in no team and members of other teams). Referencing a team that does not exist simply matches no entities and is not a command error. A `team` selector requires a team context; otherwise it produces a command error.
- `tag=<tag>` / `tag=!<tag>` matches the entity NBT `Tags` string list (scoreboard tags); it composes with type/nbt/scores/distance/etc. `tag` may be repeated with positive and negative conditions, and every condition must match. `name`, `level`, `advancements`, `predicate`, `x_rotation`, `y_rotation` and `haspermission` remain unimplemented and produce a clear "not implemented" command error.
- Example: `execute as @e[type=!#luisb1202:no_hostil,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}] run function luisb1202:afijos/setup_spawn` selects every entity outside the `no_hostil` type tag, without the `spawn_afijo_setup` tag and not matching `Invulnerable:1b`, then runs the target function once per selected entity.
- When a selector matches no entities, the command returns failure 0 (not a command error and not counted in `Failed`) and emits `[警告] 没有找到匹配目标选择器的实体：<selector>`; debug output uses warning severity and does not trigger error pausing.
- At top level the default executor is the first player in the entity list (at its `Pos`), or world origin with no executor if there is no player. `execute as/at/in/positioned` (including `positioned as`) derives a new execution source.
- Selectors are used by `tellraw`, `title`, `scoreboard players`, and `execute as/at/positioned as/if entity/unless entity`; `say` still uses the fixed `[Unknow]` sender.
- Entity scoreboard holders use the UUID string; entities without `UUID` use `@e[list-index]`. Non-`@` names remain literal fake-player holders.

### `say`

```mcfunction
say Hello, world
```

The rest of the line after `say` is the message; leading message separator whitespace is removed and trailing whitespace is kept. Empty messages are allowed. Following the Java `/say` default chat format `[%sender] %content`, the simulator has no command-source model and uses a plain-styled `[Unknow] ` sender prefix, so `say Hello` displays `[Unknow] Hello`. The message supports Java Edition `§` formatting codes (the `[Unknow] ` prefix itself stays unstyled). Unlike `tellraw`, `say` does not parse JSON text components or expand selectors such as `@a`; `say {"text":"hi"}` displays that JSON text literally.

### `tellraw`

```mcfunction
tellraw @a {"text":"Hello ","color":"gold","extra":[{"text":"world"}]}
```

The target selector is resolved against the entity list to determine recipients; no matching target fails the command with result 0 and a warning, and success returns the recipient count. RedTrace emits the visible text and terminal-renderable styles once rather than simulating per-recipient messages. Both legacy field style and typed components (`type: "text"`, `"translatable"`, `"score"`, `"selector"`, `"keybind"`, `"nbt"`, `"storage"`) are accepted. Chat output is shown directly with **no `[聊天]` prefix** in both the batch CLI and the editor's `*RedTrace Output*` window:

On the server-backed path (debug mode, or normal mode when a server is available), the complete `tellraw` command about to execute is sent to the server first in execution order (without waiting for console feedback); the locally simulated visible text and its color, bold, italic and other styles are then printed with an INFO-level timestamp. Server feedback is not used to build the local text. If the server send fails, no simulated text is printed and a synchronization error is reported; if the send succeeds but local parsing fails, it is handled as a normal command error.

- `text`: strings, numbers, booleans or nested components; `extra` / `children` append child components recursively. Roots may be objects, arrays, strings or primitive scalars.
- `translate` / `translatable`: supports a `with` argument list, `fallback`, and `%s`, `%1$s`, `%2$s`, `%%` formatting. A small set of common chat keys (such as `chat.type.text` and `multiplayer.player.joined`) is built in; otherwise the fallback, or the key itself, is used. With no `with` arguments the key text is kept and its `§` formatting codes and inherited component styles are still parsed (useful for colored translation-key test strings).
- `score`: `{"score":{"name":"Alice","objective":"points"}}` reads the current simulated/debug scoreboard. Missing scores render as an empty string; `name` is treated as a literal holder, not a resolved selector.
- `selector`: accepts selector text such as `@s` or `@a`; selector components still emit the selector literal rather than expanding to entity names, and display fields such as `separator` are not simulated.
- `keybind`: accepts a key binding id such as `key.jump`; without a client key layout the id itself is emitted.
- `nbt`: storage sources are supported, for example `{"nbt":"message","storage":"demo:data","interpret":true,"separator":" | "}` (the `path` field and typed `type:"nbt"` form are also accepted). With `interpret:true`, selected strings are recursively parsed as text components; with `interpret:false`, strings emit their raw value and other tags emit SNBT. Multiple results are joined by `separator` (default `, `). Unnamespaced storage IDs default to `minecraft:`.
- `storage`: `{"type":"storage","storage":"demo:data","path":"message","interpret":true}` is equivalent to an NBT text component with a storage source.

`color` (16 named colors or `#RRGGBB`) becomes an ANSI foreground color; `bold`, `italic`, `underlined`/`underline`, `strikethrough` and `obfuscated` become terminal styles. These styles are inherited by `extra`/`children` and may be overridden by children. Component colors and formatting act as the base style for internal `§` codes; Java rules apply (`§r` resets color and formatting, color codes clear earlier formatting, and subsequent formatting codes can be added again). `font`, `insertion`, `clickEvent`/`click_event` and `hoverEvent`/`hover_event` are still ignored. The batch CLI and the editor's right-hand output window render these ANSI styles; inline debug summaries in the source window show the visible text with codes/styles removed. Unknown component types produce a command error.

### `title`

The Java Edition forms of `/title <targets> ...` are supported:

```mcfunction
title @a times <fadeIn> <stay> <fadeOut>
title @a title <text-component>
title @a subtitle <text-component>
title @a actionbar <text-component>
title @a clear
title @a reset
```

- `times` takes three non-negative integer ticks and updates the title timing for those targets; defaults are 10 fade-in, 70 stay and 20 fade-out ticks.
- `title`, `subtitle` and `actionbar` take a text component or plain string, applying component styles and Java Edition `§` formatting codes. `subtitle` and `actionbar` share the target's current timing settings.
- `clear` clears the title; `reset` resets the title and restores that target's timing to defaults.
- Selectors are resolved against the entity list to validate recipients; `title times/reset` state remains keyed by the raw target text. No matching target fails the command with result 0 and a warning, and success returns the recipient count.
- `title` also works after `execute ... run`; it does not call a function itself.

The command does **not** pretend to be an ordinary chat message. It emits a distinct event line with a dark purple background; `[事件]` is emphasized in bold yellow on that background, metadata is light gray, and the title text keeps its own colors/font styles while the whole line receives the event background. Example:

```text
[0:0:0#0] [事件] 设置标题时间（目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick）
[0:0:0#0] [事件] 发送标题（类型=title，目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick） Hello World
[0:0:0#0] [事件] 清除标题（目标=@a）
[0:0:0#0] [事件] 重置标题与时间（目标=@a）
```

The event background uses ANSI RGB `#3B2E5A` (SGR `48;2;59;46;90`), clearly distinct from unstyled-background `say`/`tellraw` chat output. Event lines are visible in the batch CLI and the editor's right-hand output window; inline debug summaries in the source window still show the visible text without styles.

### Output timestamps

Every simulation output record (`say`/`tellraw` chat, `title` events, `[数据]`, `[警告]`, `[错误]`, `[中止]`, batch `--trace` lines and diagnostics) is prefixed with a log-style timestamp:

```text
[0:0:0#0] [Unknow] Hello
[0:0:0#0] [事件] 发送标题（类型=title，目标=@a，淡入=10，停留=70，淡出=20，持续时间=100 tick） Hello
[0:0:0#0] [数据] n = 3
```

- Format: `[hour:minute:second#tick]`, with 20 ticks per second. All commands currently run in the same tick, so the default clock always outputs `[0:0:0#0]`.
- The timestamp is bold text with a level-specific background: **info** uses blue `#1565C0` with white text, **warning** uses yellow `#F9E2AF` with dark text, and **error** uses red `#B71C1C` with white text. One space follows before the actual output. Chat, title events, `[数据]` and `--trace` are info; `[中止]`/cancellations are warnings; `[错误]`, syntax diagnostics and execution failures are errors. A `title` event keeps its separate dark purple event background after the timestamp.
- The clock is injectable through the `SimulationClock` interface and `MinecraftContext.clock(SimulationClock)`. By default it is `SimulationClock.fixedZero()`; `SimulationClock.fromGameTicks(LongSupplier)` or a custom implementation provides the hook for later delayed scheduling at different ticks.
- Report headers, help/version output, usage errors and editor UI status are not simulation output records and do not get timestamps.

### Java Edition formatting codes

Visible text from `say` and `tellraw` supports **Minecraft: Java Edition** legacy `§` formatting codes. Codes are stripped from the visible text and converted to terminal ANSI styles:

- Colors: `§0`–`§9`, `§a`–`§f`; `§x§R§R§G§G§B§B` six-digit RGB colors
- `§k` obfuscated (keeps the original characters and sets the terminal blink style; actual blinking depends on the terminal)
- `§l` bold, `§m` strikethrough, `§n` underline, `§o` italic
- `§r` resets color and all formatting

Java semantics are followed: a color code **clears formatting that was active before it**, so formatting lasts only until the next color code. For example, the `Y` in `§lX§cY` is no longer bold; write the color before the formatting for bold red text, for example `§c§lXY`. `§r` resets both color and all formatting. Only Java Edition codes are implemented. Bedrock-only codes such as `§g` are not recognized as formatting codes and remain as literal characters in the visible text. The batch CLI and the editor's right-hand output window render these ANSI styles; inline debug summaries in the source window show the visible text with codes removed.

### `data`

```mcfunction
data get block <pos> [<path>] [<scale>]
data get entity <target> [<path>] [<scale>]
data get storage <storage-id> [<path>] [<scale>]
data merge block <pos> <nbt>
data merge entity <target> <nbt>
data merge storage <storage-id> <nbt>
data remove block <pos> <path>
data remove entity <target> <path>
data remove storage <id> <path>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> set     <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> merge   <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> append  <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> prepend <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> insert <index> <source>

<source> := value <SNBT>
          | from (block <pos>|entity <target>|storage <storage-id>) [<path>]
          | string (block <pos>|entity <target>|storage <storage-id>) [<path> [<start> [<end>]]]
          | compute (default|block <pos>|entity <target>) (integer|float) <provider>

# RedTrace extension kept for older scripts (Java Edition 26.3 no longer uses this form):
data modify (block <pos>|entity <target>|storage <storage-id>) <path> compute <operator> <source>
```

`data get`, `data merge`, `data modify` and `data remove` all support `block`, `entity` and `storage`. `<storage-id>` must include a namespace, for example `demo:data`.

When `data get/merge/modify/remove entity` cannot find its target entity, it is no longer a command error: an unmatched target selector or a missing name/UUID reports `[警告] 没有找到实体：<target>` and returns failure `0`, is not counted as a failed command, does not trigger error pausing, and later commands continue. A selector matching multiple entities, an ambiguous target name or an invalid target string remains a command error.

- **`get`**:
  - Targets: `block <pos>` reads block-entity NBT at the current execution dimension/coordinates; when the context lacks block-entity data, debug server mode reads it with `/data get block` and caches it in the referenced block. `entity <target>` accepts a target selector, UUID, offline player name (matched by offline UUID), or the entity's `CustomName`/`name`. `storage <storage-id>` reads command storage.
  - Every successful `data get` has success count `1`, so `execute store success` writes `1`; the values below are the command result used by `execute store result`. On failure, the success count and both store results are `0`.
  - Without `<path>`, the whole target NBT is shown and the command result is `1`. With `<path>`, the path must select exactly one tag; a missing path or multiple selected tags fails.
  - Result without `scale` (verified on Java Edition 26.3): numeric tags are floored; strings return their UTF-16 length (Chinese and emoji count code units); compounds return their key count; lists and typed arrays return their element count.
  - With `scale`, exactly one numeric tag is required and the result is `floor(value × scale)`. Selecting a string, compound, list or typed array fails instead of ignoring the scale; the 26.3 server feedback is `Can't get <path>; only numeric tags are allowed`. Multiple selected tags also fail.
  - Failed `data get` commands emit no `[数据]` line. The debug `[数据]` line shows the original NBT; with `scale`, the scaled value is reflected in the command result.
- **`merge`**: `data merge block <pos> <nbt>`, `data merge entity <target> <nbt>` and `data merge storage <storage-id> <nbt>` recursively merge a compound into the target NBT (compound keys merge recursively, other types are replaced, and keys absent from the source are kept):
  - `block` looks up the referenced block at the current execution dimension/coordinates; when its block-entity NBT is missing, debug server mode reads it with `/data get block`, merges it, and caches it. A non-block-entity target or unavailable NBT fails.
  - `entity` accepts a target selector, UUID, offline player name or the entity's `CustomName`/`name`, and must select exactly one entity; merging does not rewrite the entity's existing `UUID` or entity-type `id`.
  - `storage` merges into command storage and creates it when absent; the debug summary shows before/after storage differences such as `storage t:d n: 1 → 2` and `storage t:d extra: 新增 1b`.
  - `<nbt>` must be a compound tag; success returns `1` for all three target types.
- **`modify`**: `block <pos>`, `entity <target>` and `storage <storage-id>` share the same `set/merge/append/prepend/insert` actions and `value` / `from` / `string` / `compute` sources, while retaining the legacy `compute <operator>` arithmetic form; the command result is the number of targets actually changed.
  - `block` reads and writes back the referenced block's block-entity NBT; when NBT is missing, debug server mode reads it with `/data get block`. A successful modification clears that block's predicate cache. A non-block-entity target or unavailable NBT fails.
  - `entity` accepts a target selector, UUID, offline player name or the entity's `CustomName`/`name`, and must select exactly one entity; modification does not rewrite the entity's existing `UUID` or entity-type `id`.
  - `storage` is created when absent; the debug summary shows before/after storage differences for `data modify` (including writes whose source is `from`/`string`/`compute`).
  - Missing paths, type mismatches, out-of-range indices or an action that changes nothing fail; a failed `data modify` (including an entity-source warning) used as an `execute run` child writes `0` to `execute store success`/`store result`.

- **Output semantics (Java Edition 26.3 output table)**: every successful `/data` command has success count `1`, so `execute store success` writes `1`; on failure, the success count and both store results are `0`. `execute store result` stores: the special `data get` result above; `1` for successful `data merge` and `data remove`; the number of lists/arrays that gained a new element for `data modify append/prepend/insert`; the number of changed target tags for `set`; and the number of changed target compounds for `merge`.
- **`remove`**: `block <pos>`, `entity <target>` and `storage <storage-id>` are all supported; the command deletes every tag selected by the path, returns `1` on success (not the number of removed tags), and fails when the path does not exist or selects nothing. Multi-select indices such as `list[0,2,-1]` are processed from highest to lowest so earlier removals do not shift later indices.
  - `block` reads and writes back the referenced block's block-entity NBT; when NBT is missing, debug server mode reads it with `/data get block`. A successful removal clears that block's predicate cache so `execute if block` does not keep using stale match results. A non-block-entity target or unavailable NBT fails.
  - `entity` accepts a target selector, UUID, offline player name or the entity's `CustomName`/`name`, and must select exactly one entity; removal does not remove the entity's existing `UUID` or entity-type `id`.
  - `storage` fails when the command storage does not exist; the debug summary shows before/after storage differences for the command.

`remove` deletes selected tags (multi-select indices are processed high-to-low). `set` creates missing plain-key compound paths and counts only targets whose value actually changes; setting an existing target to the same value fails with result 0 (26.3's `Nothing changed`). `merge` recursively merges compounds and counts only targets whose content changes; merging an empty or no-op compound fails with result 0. `append`/`prepend` insert the whole source tag as one element, even when the source is a list or compound. `insert` uses a zero-based index and does not create missing targets. Negative indices follow Minecraft/Python style; `[]` selects all elements. The legacy `compute <operator>` supports add/sub/mul/div/mod while preserving the numeric NBT type. `from` deep-copies one selected tag, or the whole target root when the path is omitted; a missing `storage` source is treated as an empty compound `{}`. `string` slices a string or numeric tag; numeric tags are first converted to SNBT text with their type suffix (`5b`, `6s`, `12345`, `8L`, `2.5f`, `3.25d`), indices count UTF-16 code units (not Unicode code points), omitted start/end default to 0/length, negatives count from the end, and out-of-range or reversed indices fail. `compute (default|block <pos>|entity <target>) (integer|float) <provider>` evaluates an inline numeric provider as the source; `default` needs no target, while `block`/`entity` validate a position or a single entity and supply the compute context (a missing entity uses the warning/failure-0 convention). Supported providers are the existing `compute` implementations (`constant`, `storage`, arithmetic/conditional/random, etc.; evaluating the `score` provider is still unimplemented), and `integer`/`float` write Int/Float tags. Value types are strict: `{level:3}` does not match `{level:3b}`.

RedTrace also supports `set compute default integer|float <provider>` using the numeric-provider expression format described below. Numeric providers are evaluated once and written as the requested numeric type.

### `function`, tags and macros

```mcfunction
function demo:lib/announce
function demo:lib/add_counter {amount:5,label:"hi"}
function demo:lib/add_counter with storage demo:data macro_args
function demo:lib/add_counter with storage demo:data
function #demo:lib/all
```

- Function IDs use `namespace:path`, resolved to `<pack-root>/data/<namespace>/function/<path>.mcfunction` (also legacy `functions` directories).
- Direct SNBT compound arguments, `with storage <id> [<path>]` and `with entity <target> [<path>]` are supported. Omitted path uses the whole storage root or entity data; a path such as `with entity @s data` must select exactly one compound tag. `with block` is still unsupported. Function-call highlighting distinguishes the function name, `with`, `storage`/`entity`, the resource or entity target and the argument path.
- Function tags read `data/<namespace>/tags/function/<path>.json` with ordered string entries or `{"id":"...","required":false}` objects. Nested tags, deduplication, optional missing entries, missing required entries and cycle errors are handled. Return values from non-Void target functions are summed; all-Void tags return Void. `return run function #tag` stops at the first non-Void result; `execute if/unless function #tag` executes tag entries in order until the first non-Void result.
- Functions are always recognized strictly as a whole. If a function file (the main function, a called function or a macro-expanded function) contains any unparsable command line, including a command RedTrace does not support yet, that function is not recognized and none of its lines execute; the error is reported in `*RedTrace Output*`. A main-function syntax error aborts the run immediately; a called-function parse failure fails only the calling line and the caller continues. `return` immediately ends that function and propagates its success/result; reaching the end without `return` produces **Void**. `return run` treats a Void inner command as a failure returning 0. Outer `execute store result/success ... run return ...` can capture the return's own result before the function ends.
- A function is a **macro function** if any line's first non-whitespace character is `$`. Only `$` lines are macro commands: remove `$`, substitute `$(key)` from the call arguments, then parse as a normal command. At least one valid placeholder is required per macro line; keys are `[A-Za-z0-9_]`. Extra unused arguments are allowed; missing used keys or calling a macro without arguments fail that call. Non-macro functions ignore supplied arguments.
- Argument substitution follows the wiki: Byte/Short/Int/Long become decimal without suffixes; Float/Double become plain decimal text with at most 15 fractional digits (scientific notation expanded); String uses the raw value without outer quotes; List/Compound/arrays use SNBT.

### `return`

```mcfunction
return 9
return fail
return run function demo:lib/helper
execute store result storage demo:data out int 1 run return run data get storage demo:data x
```

`return <int32>` must be a 32-bit integer literal; `return fail` is an explicit failure with result 0 (no `[错误]`); `return run <command>` runs one inner command and ends the function with its success/result. `return` is itself a command with success/result, so outer `execute store` can capture it. `return run execute ... run ...` always returns and ends the function; an outer `execute ... run return run ...` does not execute `return` if the outer condition fails. `execute if/unless function` treats a value as true only when the function returns a result and it is non-zero.

### `tag`

```mcfunction
tag @e[type=pig] add farm
tag @e[tag=farm] remove farm
tag @e[type=pig] list
```

Java syntax: `tag <targets> add|remove|list [<name>]`.

- Resolves targets over the current `GameContext.entities`; normal simulation directly edits the selected entities' NBT `Tags` string list, so later `tag`/`type`/`nbt` selectors, context snapshots, context-file saves and the debug tree all observe the change.
- `add <name>` adds the tag when absent and the entity has fewer than 1024 tags, returning the number of entities that gained the tag; if every target already has it or is at the limit, fails with result 0.
- `remove <name>` on the server-backed path (debug mode, or normal mode when a server is available) first sends the full `tag <targets> remove <name>` command, then uses the local execution source and `<targets>` to select entities, collects their UUIDs, runs `data get entity <uuid> Tags` for each, and replaces each entity's `Tags` with the server result; `Found no elements matching Tags` means an empty tag list and removes the `Tags` field, while `No entity was found` means the entity is gone from the server and removes it from the game context (future command adapters follow the same convention). Without a synchronous server channel the old local-edit path remains. The success count is still based on the local pre-command tags; an empty list removes the `Tags` field, and nothing removed fails with result 0.
- `list` prints `"<name or @e[index]> has the following tags: <comma-separated tags>"` per tagged entity and returns the total number of tags across selected entities; fails with result 0 when there are no tags.
- Tag names are single whitespace-free strings; adding an existing tag does not duplicate it.

### `summon`

```mcfunction
summon minecraft:acacia_boat
summon acacia_boat 10 64 -3
summon minecraft:acacia_boat ~ ~1 ~ {CustomName:'"Probe"',NoAI:1b}
```

Java syntax: `summon <entity> [<pos>] [<nbt>]`.

- `<entity>` is an entity type ID and may omit the `minecraft:` namespace. When `<pos>` is omitted, the resolved current execution position (as produced by `execute positioned` / `at`) is used. A successful command returns result=1.
- `<nbt>` must be an SNBT compound; malformed or non-compound NBT produces a command error.
- The server-backed path always runs in this order: `execute positioned <resolved-pos> summon <entity-type> run data get entity @s` (with `execute in <dimension>` for non-overworld dimensions) spawns the entity and reads its initial NBT, from which the entity `UUID` is remembered. When no NBT was written, that initial NBT is stored directly in the game-context entity list with its `id` set to the entity type. When NBT was written, RedTrace sends `data merge entity <UUID> <original-SNBT>`, then runs `data get entity <UUID>`, adds the `id`, and appends the final NBT to the game context. The original `summon` command is never sent again through the generic mirror, avoiding a duplicate spawn.
- When the entity is spawned in an unloaded chunk, the first `data merge entity` / `data get entity` returns `No entity was found`. RedTrace then uses `forceload query` to confirm the chunk is not already force-loaded, temporarily adds `forceload add`, waits until the entity can be read again, reapplies `data merge entity`, reads the final NBT with `data get entity`, and finally runs `forceload remove` to restore the previous state; chunks force-loaded by another source are not unloaded.
- `execute summon <entity>` is also supported: it spawns an entity at the current execution source's dimension and position and switches the executor to the new entity, so `@s` in the following `run` command or final condition refers to it. Step previews conservatively treat `execute summon` as requiring real execution instead of reasoning from the old executor.
- Without a synchronous server execution channel (ordinary local simulation), RedTrace falls back to a minimal locally generated entity NBT (`id`, `Pos`, `Motion`, `Rotation`, random `UUID`), applies the NBT and stores it in the game context.
- Minecraft 26.3's `/data merge entity` cannot rewrite an entity's already assigned `UUID`. If the summon NBT contains `UUID`, the server's actual UUID is stored, which differs from direct `/summon` with an explicit UUID.

### `tp` / `teleport`

`tp` is an alias of `teleport`. The following Java Edition forms are supported:

```mcfunction
teleport <destination>
teleport <targets> <destination>
teleport <location>
teleport <targets> <location>
teleport <targets> <location> <rotation>
teleport <targets> <location> facing <facingLocation>
teleport <targets> <location> facing entity <facingEntity> [<facingAnchor>]

<rotation> := <yaw> <pitch>
<facingAnchor> := eyes | feet
```

- `<destination>`, `<targets>` and `<facingEntity>` accept target selectors, player names/UUIDs, offline player names and the entity's `CustomName`/`name`. A `<targets>` selector may match multiple entities; `<destination>` and `<facingEntity>` must select exactly one. An unmatched target selector uses the existing warning/failure-0 convention and does not stop later commands; an ambiguous target or an invalid target string is a command error.
- `<location>` and `<facingLocation>` are coordinate arguments; `~` is relative to the current execution source, not to the entity being teleported.
- `teleport <destination>` moves the executing entity to the destination entity's position and copies its `Rotation` (missing `Rotation` is treated as `0 0`); `teleport <targets> <destination>` copies the same position and rotation to every target.
- `teleport <location>` teleports the executing entity and sets its rotation to the current **command execution source** rotation (`execute at <entity>` copies that entity's rotation into the source). `teleport <targets> <location>` changes only the position and keeps each target's existing `Rotation`.
- `teleport <targets> <location> <rotation>` writes yaw and pitch to `Rotation`; the angles are wrapped to `[-180, 180)` like vanilla.
- `facing <facingLocation>` looks from the **post-teleport** position toward the given coordinates. `facing entity <facingEntity>` uses the `feet` anchor by default and the entity's eye height for `eyes` (built-in heights cover the player, armor stand and common mobs such as pig, cow, sheep, chicken, zombie, skeleton, creeper, spider, enderman, villager and iron golem; other entity types fall back to feet). yaw/pitch use the vanilla formula and are wrapped to `[-180, 180)`.
- Teleporting only rewrites the entity's `Pos` and `Rotation` (`Rotation` is left untouched by the forms that preserve it); `UUID`, `id`, `Tags` and other NBT are preserved. A successful command returns the number of entities actually teleported as its result; `execute store result` stores that count and `execute store success` stores `1`.
- The single-argument forms (`<destination>` or `<location>`) require an executing entity; without one they produce a command error. Forms with explicit `<targets>` do not require an execution entity.
- In debug/server mode the mirrored `tp`/`teleport` command always reconstructs the local execution source explicitly: `execute as <executor-UUID> [in <dimension>] positioned <source-x> <source-y> <source-z> rotated <source-yaw> <source-pitch> run <original-command>`, so relative coordinates, facing and the single-argument forms behave like the local simulation.
- Syntax highlighting colors the `tp`/`teleport` command name blue and gives selector arguments, bare target names/UUIDs, coordinates and rotation numbers, and the `facing`/`entity`/`eyes`/`feet` keywords their semantic colors.

### `team`

```mcfunction
team add red
team add blue {"text":"Blue Team","color":"blue"}
team modify red friendlyFire false
team modify red color dark_red
team join red @e[type=pig]
team join red
team leave Bob
team empty green
team remove green
team list
team list red
```

Java syntax: `team add|remove|empty|modify|join|leave|list`. The command edits the current game context's team collection directly:

- `<team>`: team names allow only `-`, `+`, `.`, `_`, `A-Z`, `a-z`, `0-9` and are case-sensitive; adding a duplicate team or operating on a missing team produces a command error.
- `team add <team> [<displayName>]` creates a team; the display name defaults to the team name. Success returns the total team count after creation. `displayName`, `prefix` and `suffix` must be valid SNBT (like objective display names, only SNBT parsing is validated, not the text-component structure).
- `team remove <team>` deletes the team and all its memberships, returning the remaining total team count after removal.
- `team empty <team>` removes all members from the team and returns the number of removed members.
- `team modify <team> <option> <value>` changes the display name or a team setting; success has result 0. Options: `displayName`; `color` (`reset`, `black`, `dark_blue`, `dark_green`, `dark_aqua`, `dark_red`, `dark_purple`, `gold`, `gray`, `dark_gray`, `blue`, `green`, `aqua`, `red`, `light_purple`, `yellow`, `white`); `friendlyFire`, `seeFriendlyInvisibles` (`true`/`false`); `nametagVisibility`, `deathMessageVisibility` (`always`, `never`, `hideForOtherTeams`, `hideForOwnTeam`); `collisionRule` (`always`, `never`, `pushOtherTeams`, `pushOwnTeam`); `prefix`, `suffix` (SNBT text components). Defaults measured on 26.3: color `reset`, both `friendlyFire` and `seeFriendlyInvisibles` are `true`, both visibilities and the collision rule are `always`, and prefix/suffix are empty strings.
- `team join <team> [<members>]`: members are scoreboard holders — target selectors (evaluated over the current entity list), player/offline player names, UUIDs, `#` fake holders or `*` (all scoreboard-tracked holders). When `<members>` is omitted, the current execution entity is used; with no execution entity the command errors. Success returns the number of passed/resolved members (already being in that team still counts), and joining a new team removes the holder from its old team.
- `team leave <members>`: `<members>` is required and uses the same syntax as `team join`. Returns the number of members actually removed from some team; holders already in no team are not counted and do not error.
- `team list` returns the team count and emits comma-separated team names as the `teams` data output; `team list <team>` returns the member count and emits comma-separated member holder keys as the `team <name>` data output.
- Team settings and memberships live in the game context and are not written to entity NBT. `team=` / `team=!` target selectors, the debug tree `Game context → Teams` branch and context-file save/load all read this data. In debug server mode the command is still sent to the server through the generic mirror while local team state is maintained by the rules above.

### `effect`

```mcfunction
effect give @e[type=pig] speed
effect give @e[type=pig] speed 60 1 true
effect give @a night_vision infinite 0 true
effect clear
effect clear @a speed
effect clear @e[type=zombie]
```

Java syntax: `effect give <targets> <effect> [<seconds>|infinite] [<amplifier>] [<hideParticles>]` and `effect clear [<targets> [<effect>]]`.

- `<targets>`: a target selector, player name or UUID; only living entities are affected, while non-living targets such as items and projectiles are ignored. `effect clear` without targets uses the current execution entity and fails when there is no execution entity.
- `<effect>`: a 26.3 `minecraft:mob_effect` registry ID, with the `minecraft:` namespace optional (`speed`, `minecraft:night_vision`); an unknown effect is a command error. 26.3 does not support effect tags (`#...`) — they were added in 26.4 snapshots.
- The 40 effect IDs supported in 26.3 Java Edition: `speed`, `slowness`, `haste`, `mining_fatigue`, `strength`, `instant_health`, `instant_damage`, `jump_boost`, `nausea`, `regeneration`, `resistance`, `fire_resistance`, `water_breathing`, `invisibility`, `blindness`, `night_vision`, `hunger`, `weakness`, `poison`, `wither`, `health_boost`, `absorption`, `saturation`, `glowing`, `levitation`, `luck`, `unluck`, `slow_falling`, `conduit_power`, `dolphins_grace`, `bad_omen`, `hero_of_the_village`, `darkness`, `trial_omen`, `raid_omen`, `wind_charged`, `weaving`, `oozing`, `infested`, `breath_of_the_nautilus`. The Bedrock-only `fatal_poison` and `freezing` are not registered in 26.3 Java Edition.
- `<seconds>`: 1..1000000 seconds (out of range is a command error); omitted, a normal effect defaults to 30 seconds (600 ticks), while `instant_health`, `instant_damage` and `saturation` use ticks directly and default to 1 tick. `infinite` is stored as `duration:-1`.
- `<amplifier>`: 0..255, default 0, stored as an unsigned byte (255 displays as `-1b`).
- `<hideParticles>`: `true`/`false`, default `false`; `true` writes both `show_particles:0b` and `show_icon:0b`, while `false` omits `show_particles` (default true) and writes `show_icon:1b`. Specifying `hideParticles` requires also writing `<amplifier>`.
- Results: on success `effect give` has `execute store success` = 1 and result / `execute store result` = the number of entities whose effect was newly added or updated; when no target is living, all targets are immune, or all already have the same or a stronger effect, the command fails with result and both store values 0. `effect clear` likewise returns the number of entities whose effect was actually removed (clearing all counts an entity once if any effect was removed; clearing a specific effect matches by effect ID) and fails when nothing can be removed. `execute store success ... run effect ...` writes 0 on failure too.
- Entity NBT: adds/updates entries in the entity's `active_effects` list with `duration`, `show_icon`, optional `amplifier`, `id`, and `show_particles` only when false; replacing an effect with a higher level but shorter duration creates a `hidden_effect` without `id`, and entries are merged according to 26.3's `MobEffectInstance.update` rules. Clearing removes the `active_effects` field when the list becomes empty. Effect durations are not ticked by the simulator.
- In debug server mode the command is still mirrored to the server; after success each affected entity UUID is refreshed with `data get entity <UUID>` and the returned NBT replaces the game-context entity (preserving `id`/`UUID` when the server output omits them). Without a server or synchronous execution channel only local NBT is maintained.
- Entity immunity (measured on 26.3): `wither` and `ender_dragon` are immune to all effects; `spider`, `cave_spider`, `nautilus` and `zombie_nautilus` are immune to `poison`; `wither_skeleton` is immune to `wither`; `parched` is immune to `weakness`. In addition, `poison`/`regeneration` follow `#minecraft:ignores_poison_and_regen`, `infested` follows `#minecraft:immune_to_infested` (`silverfish`), and `oozing` follows `#minecraft:immune_to_oozing` (`slime`).

### `kill`

```mcfunction
kill
kill @e[type=pig]
kill 00000005-0000-0006-0000-000700000008
```

Java syntax: `kill [<targets>]`:

- `<targets>` accepts a target selector, player/entity name (quoted names allowed), UUID or offline player name; when omitted, the current execution source's entity is targeted, and without an execution entity the command fails with result 0.
- On success all matching entities are removed from the game-context entity list, and the result is the number of entities actually removed (for example killing two pigs returns result 2); when nothing matches (empty selector, unknown name/UUID) the command fails with result 0, and `execute store result` writes 0. Extra arguments are a command error; a missing executor is a failure with result 0 and no error message.
- After removal the current executor and `at` coordinate-entity indices are adjusted, and already-planned `execute as @e run kill` branches are rebound by UUID, so each branch kills its own target.
- In debug server mode the command is still mirrored to the server; the mirrored command is built before local removal, so `execute as ... run kill @s` keeps `as <UUID>`, and a top-level no-target `kill` is expanded to `execute as <default-executor-UUID> run kill`. Without a synchronous execution channel only the local entity list is maintained.

### `gamerule`

Java syntax: `gamerule <rule> [<value>]`.

- Without a value, queries the current value, reports `Gamerule <rule> is currently set to: <value>`, and succeeds with result 1.
- With a value, strictly type-checks against the rule table: boolean rules accept only `true`/`false`, and integer rules accept only a 32-bit decimal integer. The value is written to the current `GameContext.gameRules`, reports `Gamerule <rule> is now set to: <value>`, and succeeds with result 1.
- Unknown rule names (case-sensitive), wrong types and out-of-range integers produce a command error and leave the rule unchanged.
- Minecraft 26.3 game rule names use the snake_case form (`keep_inventory`); `keepInventory` is not a valid rule name and is reported as an unknown rule. Syntax highlighting only colors the argument position after `gamerule`; it does not mean the rule exists or that the arguments are valid.
- Diagnostic cards check names, boolean/integer types and the 32-bit range against the same table before execution and point to the exact rule-name or value column; `keepInventory` suggests `keep_inventory`, and the same checks cover `execute ... run gamerule` and `return run gamerule`.
- Changes take effect immediately for later commands, the debug tree's Game Rules branch, and context snapshots/save files. `execute store result ... run gamerule ...` captures the successful result 1.
- Querying/setting a rule does not mean its behavior is implemented. Only `max_command_sequence_length` (function execution chains) and `max_command_forks` (multi-target function tags and `execute as/at/positioned as` branches) currently affect behavior; the other rules remain stored data only.

### `random`

```mcfunction
random value 5..10
random roll 1000.. minecraft:blocks/acacia_leaves
random value 1..2147483646 redscript:class
random reset *
random reset demo:test 42 false true
```

`random value|roll <range> [<sequence>]` draws a uniformly distributed integer. Ranges may be `a..b`, `..b`, `a..`, `..`, or one value `a`; bounds are 32-bit integers. The range must produce at least two possible values; single-value or `min > max` ranges fail with success=0/result=0 and no error. Large ranges use rejection sampling. Optional named sequences are created on first use with saved defaults (`seed=0, includeWorldSeed=true, includeSequenceId=true`); `reset *` removes sequences and updates defaults when arguments are provided; `reset <sequence>` recreates that sequence with optional seed/world/sequence flags. The simulator is deterministic with a fixed simulated world seed and is **not guaranteed to match real Minecraft randomness bit-for-bit**.

### `scoreboard`

RedTrace provides an in-memory scoreboard subset:

- `scoreboard objectives add|remove|list`
- `scoreboard players set|add|remove|get|reset|operation|enable` with `= += -= *= /= %= >< < >`
- `execute if/unless score <holder> <objective> (<comparator> <holder> <objective> | matches <int_range>)`
- `execute store result|success score <targets> <objective>`

`scoreboard players` accepts literal fake-player holders and target selectors (resolved to entity holders); `enable` records trigger enabled state, while teams, score display/number formats and reading objectives as NBT/data are not. The `/trigger` command itself is not yet implemented.

`scoreboard objectives add <objective> <criteria> [<displayName>]` validates:

- `<objective>` is one whitespace-free token using `- + . _ A-Z a-z 0-9`
- `<criteria>` accepts `dummy`, `trigger`, `deathCount`, `playerKillCount`, `totalKillCount`, `health`, `xp`, `level`, `food`, `air`, `armor`, and statistics compounds such as `minecraft.mined:minecraft.oak_log` / `minecraft.killed_by:minecraft.zombie`. `teamkill.<color>` and `killedByTeam.<color>` are syntax-checked with TODO markers; team-event scoring is not simulated
- optional `<displayName>` is a text component (JSON/SNBT object, array or string), stored as raw component text and persisted in context JSON under `scoreboard.displayNames`; display slots such as sidebars are still not simulated
- duplicate objectives, invalid names/criteria/display components fail with command errors; without a server channel (local simulation), non-dummy criteria are validated/stored only and do not auto-update from game events; on the server-backed path (debug mode, or normal mode when a server is available), non-dummy scores are synchronized from the server before commands that need to read the scoreboard (see below)
- Syntax highlighting: `scoreboard` is command blue, `objectives`/`add` are keyword purple, `<objective>` is bold bright sky blue, `<criteria>` peach, and `[<displayName>]` uses JSON coloring; a name such as `vmr.run` is colored as one objective token and its `run` is no longer mistaken for an execute subcommand keyword

`scoreboard players set <targets> <objective> <score>`:

- `<targets>` may be a selector matching multiple entities (`@a`, `@e[type=pig]`, ...), and every selected entity gets the score; a literal fake-player/entity name such as `Alex` or `#test` is also accepted
- Hidden fake-player names beginning with `#` (such as `#leafdecay_hook` or `#installed`) are valid score holders in `scoreboard players set/add/remove/get/reset`, `execute if/unless score`, and `execute store result/success score`; a `#` at the start of a line still comments out the whole line
- For plural targets, `*` expands to every score holder currently tracked by the scoreboard; `set`, `add`, `remove` and `reset` support multiple targets and `*`. `set`/`add`/`remove` return 1 on success, `reset` returns the number handled, and `operation` supports multiple targets/sources and returns the sum of final target scores (see below)
- `<objective>` is an existing objective name and supports dotted names such as `vmr.run`
- `<score>` is a 32-bit integer (`-2147483648..2147483647`); out-of-range/non-integer values or a missing objective produce command errors
- success returns 1 even when multiple entities are selected
- highlighting: command blue, `players`/`set`/`add`/`remove` keyword purple, selector targets with teal variables, purple parameter keys and soft green parameter values, literal targets sky blue, `<objective>` sky blue and `<score>` peach; the same colors also apply after `execute ... run` (and `return run`), not only to a `scoreboard` command at the start of a line
- Singular `<target>` commands (currently the holder parameter of `get`) accept exactly one score holder; `*` is invalid there and multiple selector matches are rejected

### `scoreboard players add`

```text
scoreboard players add <targets> <objective> <score>
```

- Adds `<score>` to each target holder's score in `<objective>`; a holder with no score for that objective starts from `0`
- `<score>` must be a non-negative 32-bit integer (`0..2147483647`); a negative value produces a command error and creates or changes no score
- `<targets>` accepts selectors, player names/UUIDs, `#` fake-player names and `*`; `<objective>` must already exist
- The sum is clamped to the 32-bit signed range (values above `2147483647` are stored as the maximum); success returns `1`
- `remove` uses the same syntax and non-negative restriction, subtracting from the current score (treated as `0` when missing); negative values also error
- Highlighting matches `set`: `players`/`add`/`remove` are purple keywords, selector targets use selector colors, literal targets and `<objective>` are sky blue, and `<score>` is peach

### `scoreboard players operation`

```text
scoreboard players operation <targets> <targetObjective> <operation> <source> <sourceObjective>
```

- `<operation>` supports `=`, `+=`, `-=`, `*=`, `/=`, `%=`, `<`, `>`, `><`: assignment, addition, subtraction, multiplication, floor division, remainder, minimum, maximum and swapping the target/source scores.
- For each target, a missing target score is first created as 0, then the source list is processed in order; a missing source score is also created as 0 before the operation. `+=`, `-=` and `*=` use 32-bit wrapping integer arithmetic; `/=` uses `Math.floorDiv` and `%=` uses `Math.floorMod` (the remainder takes the divisor's sign). Division by zero fails the command. Except for `><`, source scores are not changed.
- Targets and sources accept target selectors, player names/UUIDs, `#` fake-player names and `*` (all holders currently tracked by the scoreboard). With several targets/sources, targets are the outer loop and sources the inner loop: each target completes all source operations before the next target is processed. Ordering follows the target selector's returned order. In real 26.3, `@e` does not default to distance order; `@p` or `@e[sort=nearest]` provides near-to-far order, and RedTrace does not sort again.
- On success, success=1 and result is the sum of every target's final score after all source operations (32-bit addition), so `execute store result` can capture it. Failures such as division by zero abort the command while retaining changes already completed.
- Highlighting: `scoreboard` command blue, `players`/`operation` purple keywords, target/source holders colored as selectors or literal names, both objectives sky blue, and the operation symbol a purple keyword.

### `scoreboard players enable`

```text
scoreboard players enable <targets> <objective>
```

- `<objective>` must already exist with criteria `trigger`; `dummy` and other criteria produce a command error.
- `<targets>` accepts target selectors, player names/UUIDs, `#` fake-player names and `*`. Non-player entities are accepted and also receive enabled state; only players can actually use `/trigger`.
- For each target, a missing score is created as `0`, while an existing score is preserved. Only targets that change from disabled to enabled count; success result is the number newly enabled. When every target is already enabled, the command reports `[警告] 没有发生变化：记分项 <objective> 的触发器已经启用`, returns failure `0` (not counted as an error and does not stop later commands), and changes nothing.
- Enabled state is stored per holder and objective in `Scoreboard`, copied with the context, and persisted under `scoreboard.enabledTriggers`; `scoreboard players reset` and objective removal clear it, and a successful `/trigger` re-disables it. Only the `enable` subcommand is implemented here; executing `/trigger` itself is not yet wired into the simulator.
- Highlighting: `scoreboard` command blue, `players`/`enable` purple keywords, selector targets use selector colors, literal targets are sky blue, and `<objective>` is sky blue.

### `scoreboard objectives remove`

`scoreboard objectives remove <objective>`:

- On the server-backed path (debug mode, or normal mode when a server is available) with a complete command, the full command is sent to the server first; only after it completes is the objective removed locally, together with its display name and all holders' scores.
- When the local objective does not exist, nothing changes and the command returns failure 0 without a command error or warning.
- Without a synchronous server channel, the local removal path is used. Highlighting matches `objectives add`: `<objective>` is bold bright sky blue, and a name such as `vmr.run` is colored as one objective token rather than treating `run` as an execute subcommand.

### Non-dummy score synchronization

- Enabled only on the server-backed path (debug mode, or normal mode when a server is available), and only when the local scoreboard has at least one objective whose criteria is not `dummy`; with only dummy objectives no extra server queries are sent.
- Refreshes on demand: a refresh runs before execution only when the command actually reads at least one **non-dummy** objective. Commands that only read dummy objectives (for example `execute if predicate luisb1202:random2 run scoreboard players add @s[tag=afijo_aplastante] q_aplastante 3` when the predicate does not read a non-dummy objective) no longer refresh every entity and score for unrelated statistics objectives. `ScoreboardReadDetector.readsNonDummyScoreboard` is the central decision point and currently recognizes:
  - `execute` `if`/`unless`: `score`, `predicate`, and `entity`/`as`/`at`/`positioned as` target selectors containing a `scores` filter; commands after `run` are checked recursively
  - score text components in `tellraw`/`title`, plus NBT/storage text components whose `interpret` is true
  - numeric providers in `compute default` and `data modify ... compute (default|block|entity)`: `score` providers and scoreboard-reading parts of conditional predicates are detected (evaluation of the `score` provider is not implemented yet; detection is already in place)
  - `scoreboard players get`/`add`/`remove`/`operation`/`enable`, `set`/`reset` whose target is `*` (which reads the current holder set), and `execute store result/success score *` plus store target selectors with `scores` filters; other targets only check selectors with `scores` filters
  - selector `scores=...` filters are detected and filter by current scores; reads from external predicates, `scores` selectors and text/numeric providers whose objective sources cannot be listed directly use the conservative whole-batch refresh
- Precise refresh plan: `FunctionSimulator` extracts only the holder/objective pairs the parsed command actually reads into a `ScoreboardSyncPlan`. For explicit player names/UUIDs and for a top-level `scoreboard players get|add|remove|operation|enable @s ...` resolved to the current executor, only those holders are queried: the server entity list is not refreshed, one `scoreboard players list <holder>` is run per distinct holder (as one batch), and only the objectives involved in that command are written back.
- When a selector or `*` makes the holders unknown, all entities are refreshed first (`execute as @e run data get entity @s`; if any entity data lacks `id`, `execute as @a run data get entity @s UUID` restores player types), then only the objectives involved in the command are queried. `@s` inside an `execute` branch also falls back to all entity holders for that branch but still limits the objectives. Score text components in `tellraw`/`title`, external predicates, numeric providers and other reads whose objective cannot be extracted still fall back conservatively to a whole-table refresh.
- A `<holder> has N score(s):` response followed by `[objective]: value` lines (or `<holder> has no scores to show`) is parsed; online-player headers use the player name and are mapped back to the original UUID by batch query order. Only objectives requested by the current command are written back: requested objectives absent from a successfully returned holder's list clear that holder's old record, while unrequested objectives are neither read nor modified; unrecognized feedback keeps old values.
- Virtual/offline holders named directly (for example `Alice` or `#test`) are queried and updated on demand. Only selector/`*` paths remain limited to current entity UUID holders and do not automatically update unrelated virtual holders.
- `mts -us` (`minecraft_test_server -us` is equivalent) performs the same read sequence manually; after background reads finish, entities and scores are written together on the UI thread. At that time it synchronized only non-dummy objectives; `-us` now synchronizes every objective (see “Unreleased”).
- Extension points: new scoreboard-reading commands implement `ScoreboardReadDetector.Rule` and call `ScoreboardReadDetector.register(...)`; selectors, predicates, numeric providers and text components are declared in `TargetSelector.usesScoreboard`, `PredicateEvaluator.usesScoreboard`, `NumericProviderEvaluator.usesScoreboard` and `TextComponentEvaluator.usesScoreboard`.
- A query timeout or communication failure reports a synchronization error for the current command; local simulation without a server channel is unaffected.

### `compute`

`compute default integer|float <provider> [scale]` evaluates a numeric provider and returns its integer result. Float results are scaled when provided, floored and clamped to the 32-bit integer range. Integer values reject a scale.

### `execute`

Supported building blocks:

```text
execute <subcommands>... run <command>
execute <subcommands>... (if|unless) <condition>

subcommand := if <condition>
            | unless <condition>
            | store result|success storage <id> <path> <type> <scale>
            | store result|success entity <target> <path> <type> <scale>
            | store result|success score <targets> <objective>
            | as <targets>
            | at <targets>
            | in <dimension>
            | positioned <x> <y> <z>
            | positioned as <targets>
            | summon <entity>

condition  := data storage <id> <path>
            | data storage <id> <SNBT>
            | predicate <predicate-id>
            | predicate <SNBT>
            | function <id>
            | block <pos> <block-predicate>
            | score <target> <targetObjective> (=|<|<=|>|>=) <source> <sourceObjective>
            | score <target> <objective> matches <range>
            | items block <pos> <slots> <item-predicate>
            | items entity <targets> <slots> <item-predicate>

block-predicate := <block-id>|<#block-tag> [ [state=value,...] ] [ {NBT} ]

slots := <slot-name> | <slot-prefix>.* (for example armor.*, container.*)
item-predicate := * | <item-id> | #<item-tag> [ [<component>=<value>|<component>~<predicate>,...] ]
```

- Subcommands run left-to-right. A false intermediate condition aborts the branch: later conditions, stores and `run` do not execute, and **nothing is written by already-recorded stores**. This returns success=0/result=0 without an error.
- `execute` follows Java Edition's breadth-first semantics: all `if/unless`, `as/at/in/positioned` (including `positioned as`) and `store` subcommands are evaluated for every command context before any `run` executes; `store` writes are applied last, so side effects from one branch's `run` cannot affect another branch's earlier conditions or selector resolution.
- A trailing `if`/`unless` without `run` returns the condition's result (selected tag count for a path, 1 for matched SNBT/predicate, or 0). Stores recorded before a finishing condition do write based on the final success/result.
- `store result` writes the integer result; `store success` writes 1/0. The value is multiplied by `scale` and converted to the requested NBT type. A Void inner command skips the write entirely. A completed failing inner command (`run`/trailing condition) writes 0; an aborted intermediate condition writes nothing.
- `store result/success score <targets> <objective>` accepts target selectors, player names/offline-player names, UUIDs, `#` fake-player names and `*` (every holder currently tracked by the scoreboard when `store` is processed). The target selector is evaluated in the execution context at the `store` subcommand, so one store can write several holders, for example `execute as @e[type=player] store result score @s mobhpmax run data get entity @s Health`. `<objective>` accepts dotted names such as `vmr.run` and must already exist.
- `store result/success score` has no `scale` or NBT type: the integer `result`/`success` is written directly. A selector matching no entity, `*` with no tracked holder, or a missing objective fails the command.
- `store result/success entity <target> <path> <type> <scale>` uses a single entity target with the same target syntax as `data get entity` (a selector must select exactly one entity), resolved in the execution context of the `store` subcommand. The path follows the same NBT path rules as `data modify entity`; writes preserve the entity's existing `UUID` and `id`. The target entity must still exist when the store is applied, and an unwritable path fails the command.
- `data storage <id> <path>` matches if at least one tag is selected. The SNBT form matches the whole root with subset compound matching, equal-length/ordered lists and arrays, exact NBT types/values, and `true`/`false` as `1b`/`0b`.
- `function <id>` runs the function once (side effects are preserved) and tests whether it has a non-zero return value.
- **`block <pos> <block-predicate>`** evaluates referenced blocks in the current execution dimension (defaults to `minecraft:overworld` and can be changed with `in`). `<pos>` accepts absolute and `~` relative coordinates and floors the resolved position to block coordinates. The predicate accepts a block ID or `#block-tag`, optional `[state=value,...]` block states, and an optional `{SNBT}` block-entity NBT predicate; block tags are expanded recursively from data-pack `data/<namespace>/tags/block/` (with legacy `tags/blocks/` fallback). A successful trailing condition returns success/result 1, while a false intermediate condition stops later subcommands. If the referenced block is not loaded or its type/state/NBT information is insufficient, the condition fails and `unless block` also fails rather than passing; the coordinate is recorded as a referenced block with unknown data. Determined predicate results are cached in the block's `typeChecks`. On the server-backed path, unknown block-entity state is loaded first with `/data get block`; predicates that cannot be decided locally are probed with server `execute if block ... run scoreboard players set ...` and a temporary scoreboard objective, then cached, and a true probe for an exact block ID also fills in `type`. Local `^` coordinates are not yet supported because the simulator does not model execution rotation.
- **`items block|entity <source> <slots> <item-predicate>`** reads item stacks in the selected slot or slot range from block-entity or entity NBT. It supports `*`, item IDs, item tags from data-pack `data/<namespace>/tags/item/` (legacy `tags/items/` also accepted) and bundled vanilla 26.3 data, plus optional `[component=value]` / `[component~predicate]` tests. Named slots include `weapon`/`weapon.mainhand`/`weapon.offhand`/`weapon.*`, `armor.head|chest|legs|feet|body|*`, `saddle`, `contents`, `container.*`, `hotbar.*`, `inventory.*`, `enderchest.*`, `mob.inventory.*`, `horse.*`, `player.cursor` and `player.crafting.*`; blocks read `Items`, while entities read `equipment`, the player's `Inventory`/`EnderItems`, or another entity's `Items`/`Inventory`. `count=<n>` compares stack counts; `enchantments~[...]` / `stored_enchantments~[...]` use the vanilla predicate-list format with `enchantments` and `levels.min`/`levels.max`; `custom_data~{...}` uses NBT subset matching and other components use NBT equality/subset matching. On success, `result` is the sum of matching item counts across all selected slots (not the number of slots); successful `unless` returns 1. Unknown block-entity/slot information fails the condition; runtime-only slots not saved in entity NBT, such as `player.cursor` and the player's current crafting grid, are treated as empty offline. Arbitrary SNBT slot sources and custom registered slot sources are not implemented yet and report a command error.
- **`score`**: `if score <target> <targetObjective> (=|<|<=|>|>=) <source> <sourceObjective>` compares the scores of two score holders in their respective objectives; `matches <range>` checks whether the left score is inside an inclusive interval. `<target>` / `<source>` accept target selectors, player names (including offline player names), UUIDs, `#` fake-player names and `*`. A target selector must allow at most one entity (`@s`, `@p`, `@r`, or `@e`/`@a` with `limit=1`); a selector that can match multiple entities is a command error. Both objectives must exist and follow the objective name rules; a missing objective is a command error. Holders without a score and `*` make the condition fail rather than raising an error. `<range>` is a 32-bit integer range: `0` matches exactly, `..0` is less-than-or-equal, `0..` is greater-than-or-equal, `0..1` is inclusive, and `..` matches every integer. A single value is valid; minimum > maximum or a value outside the 32-bit range is a command error. A successful condition returns `1`, otherwise `0`; as a trailing condition, success and result are both `1`.
- **`positioned <x> <y> <z>` / `positioned as <targets>`**: `positioned <pos>` sets the execution position to the resolved coordinates (supporting `~` relative offsets); `positioned as <targets>` evaluates the target selector against the current execution source and creates one execution branch per target at that entity's `Pos` without changing the `@s` executor or the dimension. All target positions form command contexts in breadth-first order before subsequent subcommands and `run` execute. Each `positioned as` target branch counts against `max_command_forks`; matching no target produces a warning and failure 0 like other target-selector commands. Mirrored leaf commands use the resolved absolute coordinates in `positioned <x> <y> <z>`.
- `store` can be repeated; `store storage` targets use the same rules as `data modify set`.
- **`in <dimension>`** switches the execution dimension and scales the execution coordinates by the ratio of the current and target dimension types' `coordinate_scale`: `x' = x × s1 / s2`, `y' = y`, `z' = z × s1 / s2` (`s1` is the previous dimension type, `s2` the target). The dimension ID may omit the `minecraft:` namespace; an unknown dimension is a command error and prevents subsequent subcommands or `run` from executing. The vanilla dimension types `overworld`, `overworld_caves` and `the_end` have `coordinate_scale` 1.0, while `the_nether` is 8.0; `coordinate_scale` in data-pack `data/<namespace>/dimension_type/**.json` overrides the built-in value and applies to dimensions using that type (default 1.0; non-numeric or non-positive values are read errors). `in` and `positioned` apply in written order: `positioned 80 64 -160 in the_nether` yields `10 64 -20`, while `in the_nether positioned 80 64 -160` keeps `80 64 -160`. Mirrored leaf commands add `in <dimension>` when the final execution dimension is not the overworld.
- **`summon <entity>`** spawns an entity at the current execution source's position and switches the subsequent executor to it, so `@s` in the following `run` or final condition refers to the new entity and `@e` selectors can see it. On the server path it uses `execute positioned ... summon ... run data get entity @s` to read the initial NBT just like `/summon`, but `execute summon` accepts no position or NBT arguments; when there is no NBT, the initial NBT is added directly to the game context.
- `as/at/in/positioned` (including `positioned as`)/`summon` modifiers, `if/unless entity`, `if/unless block`, `if/unless items` and `if/unless score` are supported, as are `store result/success storage`, `entity` and `score`; other world-context modifiers/conditions (`align`, `anchored`, `facing`, `on`, `rotated`, `store block/bossbar`, biome/blocks/loaded/slots/etc.) are not implemented. Local `^` coordinates for `if block` are also not implemented yet.
- Syntax highlighting: `store`'s `result`/`success`, `storage`/`score`/`entity`, NBT type and `scale` are colored; for `store ... storage <id> <path>`, the storage ID and NBT path use their semantic colors, for `store ... entity <target> <path>` the entity target and following NBT path use their semantic colors (for example `data`, `frontier` and `x` in `data.frontier[-1].x` are all path keys and `data` is no longer misclassified as the `data` command), and commands after `run` keep their own highlighting.

### Predicates (data-pack files and inline SNBT)

`execute if predicate <namespace:path>` reads `<pack-root>/data/<namespace>/predicate/<path>.json` (legacy `predicates/` directories are also supported). The JSON field `condition` is equivalent to the `type` field used by RedTrace inline predicates, and nested subpredicates recognize both fields. A missing file, invalid id path or invalid JSON/SNBT produces a command error. Inline SNBT predicates such as `{...}` and `true` remain supported as a RedTrace extension. Supported forms:

| Form | Meaning |
| --- | --- |
| `true` / `false` or non-zero / zero numeric | Constant true/false |
| `{"type":"all_of","terms":[...]}` | All subpredicates pass |
| `{"type":"any_of","terms":[...]}` | Any subpredicate passes |
| `{"type":"inverted","term":<predicate>}` | Negates a subpredicate |
| `{"type":"int_value_check","value":...,"test":...}` | Integer provider check (range min/max or equality) |
| `{"type":"float_value_check","value":...,"test":...}` | Floating-point provider check |
| `{"type":"storage","storage":"<id>","path":"<path>","match":<SNBT>}` | RedTrace extension: path exists, or a selected tag matches `match` |
| `{"type":"random_chance","chance":...}` | Random chance using a numeric provider |
| `{"type":"entity_scores","entity":"...","scores":{...}}` | Simplified literal-holder scoreboard checks |
| `{"type":"weather_check",...}` | Simulated world defaults to clear weather |

`type` (or `condition` in data-pack JSON) may carry a `minecraft:` prefix. For example, `data/luisb1202/predicate/random2.5.json` may contain `{"condition":"minecraft:random_chance","chance":0.5}`; dots such as the one in `random2.5.json` are part of the path. Unsupported/world-dependent predicate types produce an unsupported-predicate error.

### Numeric providers

Numeric providers are used by `compute default`, `data modify ... set compute (default|block|entity)`, inline predicate value checks and `random_chance`. Implemented forms include:

- `constant`, `storage` (with optional `fallback`)
- `add`, `sub`, `mul`, `div`, `mod`, `floor_div`, `floor_mod`, `pow`, `abs`, `negate`, `min`, `max`, `avg`
- `conditional`, `number_dispatcher`
- `uniform`, `weighted_list`, `binomial`
- `from_float`, `from_int`, `floor`, `ceil`, `round`, `truncate`, `sqrt`, `sin`, `cos`, and float `length`

Storage provider IDs without a namespace resolve under the default `minecraft:` namespace (for example `"__memory__"` reads `minecraft:__memory__`). The simulator reports these computations as a recursive tree: provider type, inputs, storage/path/value or constant value, intermediate node results and final result. Random providers display their actual sampled result without being sampled again for display.

## SNBT and NBT paths

SNBT supports byte `b/B`, short `s/S`, int (no suffix), long `L/l`, float `f/F`, double `d/D`, booleans `true`/`false`, typed arrays `[B;...]`, `[I;...]`, `[L;...]`, lists, compounds, quoted strings with common escapes and bare string words. Unsuffixed decimals/scientific literals default to **Float**; use `d/D` for Double. `NaN`/`Infinity` are unsupported. Integers must fit their type and floats must be finite.

Paths use `.` for compound keys and `[...]` for list/array elements:

```text
stack[-1][-2][-1]
new_class.class
list[]
list[0,2,-1]
map."a.b".x
```

Indices are zero-based and negative indices count from the end. `[]` selects all children; out-of-range multi-select indices are ignored. Bare keys follow SNBT identifiers; quote keys containing dots/spaces. `SnbtParser.parse(...)` and `NbtPath.parse(...)` are available APIs.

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
docs/DEBUG_API.md               Debugger API and NeoForge integration
```

## Tests

```powershell
.\gradlew.bat test
.\gradlew.bat ciTest
```

`test` and `ciTest` both run the complete suite: all 69 test classes and 548 tests. The 12 formerly excluded historical UI test classes (45 cases) have been updated to current editor and debugger behavior and are back in the full gate.

Tests cover SNBT types/escaping/typed arrays/paths, storage and scoreboard operations, command/function/macro/tag/return/random semantics, predicates and numeric providers, CLI behavior, debugger API events/breakpoints/stepping, editor key decoding and rendering, Dired, editing/saving, window management, syntax highlighting, breakpoint persistence and debug traces.

## Changelog

### Unreleased

- Fixed Lesson 8's manual-server step not advancing after the server was started: the step now advances automatically when the manual server reaches `RUNNING` and still accepts Enter to skip; the background server tick drives the tutorial refresh, so no extra key press is required.
- Fixed occasional scattered characters left from the previous frame during full-screen redraws: upgraded JLine 3.30.4 → 4.7.1 (which includes the Windows virtual terminal wrap-path and full-screen synchronized-output fixes) and disabled JLine's insert/delete-line scroll optimization so high-frequency refreshes cannot leave intermediate-frame artifacts.
- Removed whole-window spotlight overlays from action steps (file window, output window and tutorial panel). In particular, Lesson 7's debug code, Game context tree and execute trees are no longer covered in yellow, so syntax highlighting, regions, the cursor and tree styles keep their original colors. Only Lesson 1's four interface-tour highlights and the mode line/echo area explanation highlights with connectors remain.
- Reduced key-to-display latency: the terminal loop now checks input every 16ms instead of every 100ms and redraws immediately after handling a key, while hover/diagnostic/server background ticks remain at about 100ms. Cursor Quest checkpoint evaluation still runs immediately at the end of key handling instead of waiting for the next periodic refresh.
- The Cursor Quest map now opens as a read-only buffer (the mode line shows `[RO]`, both from the tutorial list and via `C-x C-f`) so editing cannot break the checkpoints; the lesson no longer draws a whole-window tutorial spotlight, preserving the map text, cursor and syntax highlighting.
- Added Lesson 2, “Cursor Quest”: a 64-line challenge map with 13 checkpoints that drill `C-n`/`C-p`/`C-f`/`C-b`, `C-e`/`C-a`, `M-f`/`M-b`, `M-<`/`M->` and `C-v`/`M-v`. A level advances only when the matching movement command is actually used and the cursor is on the checkpoint (for bracketed labels, the LEFTMOST `[`; `C-e` is line end and `C-a` is line start), and every step states its exact target, so pressing Enter or random arrows does not pass. The passive wall of cursor-movement text in Lesson 1 is gone; it now goes straight to the four direction drills. There are now 10 lessons, with the old lessons 2-9 renumbered to 3-10. Added a full walkthrough regression test.
- Expanded the interactive tutorial to nine lessons and turned the key features into hands-on steps: Lesson 1 now has four separate up/down/left/right movement drills; Lesson 5's hover preview advances only after the real preview appears; Lesson 6 now has 13 steps that set a breakpoint, enter debug mode, expand the Game context/Storage/`rt_demo:demo` tree, trigger the `execute` preview tree and `i Into / s Over` prompt, step into the function with `i`, step over with `C-c s`, continue with `C-c n`, and exit with `C-c C-q`, while keeping the debug prompt in the echo area; added Lesson 7 for the server/client/game context (including actually running `M-x mts` to see its usage), Lesson 8 for editor tools (real mark/copy/cut/yank and save practice, 12 steps), and Lesson 9 for commands and data (four reference steps plus actually running a `data`/`scoreboard`/`execute store` practice file). The debug example now uses `execute ... run function` so the execution tree is shown. Added and updated regression tests.
- The tutorial now explains that the focused window's mode line is lit up and that the lit mode line follows the focus when switching with `C-x o`: Lesson 1's tour and a dedicated step in Lesson 2 call it out, and the interface legend includes it.
- The tutorial now closes the `*RedTrace Output*` window opened by the tutorial run when the lesson finishes. The mode-line badge in the tutorial panel and step instructions now reads the current language (Chinese `-- 普通模式 --`, English `-- NORMAL --`) instead of being hard-coded in English.
- In normal mode, `C-c s` now saves the current file (in debug mode it remains step over), fixing cmd/Windows Terminal environments where `Ctrl+S` is swallowed by XOFF and `C-x C-s` cannot be typed; `C-x C-s` / `C-x s` still work. Tutorial save steps now say `C-c s`, the normal/debug prefix hints show `s Save` / `s Next`, and unsaved-change and `C-s is undefined` prompts also point to `C-c s` first.
- Added the interactive RedTrace tutorial: the start menu now has an `Interactive tutorial...` button with six one-action-at-a-time lessons. The first two teach editor basics for readers who have never used Emacs (moving, typing and saving; windows, prefix keys, `C-x C-f`, Dired and `M-x`); the remaining four cover running commands, `execute` conditions, functions and macros, and breakpoint debugging. Selecting a lesson opens a read-only `*Tutorial*` step panel on the right that always shows the current step and an interface legend (file window, mode line and echo area), does not enter the `C-x o` cycle, and highlights the region for the current step with a bright spotlight. Single-line strips such as the mode line and echo area instead get a thick solid-block connector from the tutorial panel ending in a red dot on the target. Lesson 1 begins with four interface-tour steps that highlight the file window, tutorial panel, mode line and echo area one at a time; Enter advances them. Later steps automatically highlight the file window or output window, advance when the requested action is completed, and mark the lesson complete only after all steps finish. The move-down step no longer accepts Enter as a movement. Lesson files contain only commands rather than long instructional comments. Files are generated from built-in resources into `tutorial/<language>/` for the current language, with user-edit preservation, completion progress (`tutorial/progress`), `[done]` markers, a reset confirmation page, and `C-c C-t`/`C-c t`/`M-x tutorial` to return to the lesson list. Added regression tests for per-key auto-advance, unrelated actions not advancing, panel visibility, region spotlight, connector lines, runnable examples and reset.
- Removed the `M-x run` continuous data pack runner (including `C-c a` auto-scroll and the `toggle-datapack-output-auto-scroll` command), and reverted the server command completion-marker protocol, per-tick synchronization cache and asynchronous `tag remove` mirroring introduced for it: debugging and one-shot `C-c C-r` again synchronize from the server before each command that needs it, and `tag remove` again sends the complete command and reads `Tags` back by UUID. Server startup still copies data pack resources.
- Function recognition is now always strict as a whole: if a function file (the main function, a called function or a macro-expanded function) contains any unparsable command line, including a command RedTrace does not support yet, the function is not recognized and none of its lines execute; the error is reported in `*RedTrace Output*`. A bad called function fails only the calling line, and invalid entry-tag target functions are reported and skipped while the rest of the tag and later ticks continue. Both `M-x run` and debug runs follow this rule. The old “Skip unparsable lines” setting was removed, and a legacy `skip_unparsable_lines` value in `RedTrace.ini` is ignored. Added regression tests for called functions, entry tags, debug runs and continuous runs skipping bad functions.
- Added auto-scroll to the `M-x run` data pack output window (enabled by default): each refresh moves the view to the newest output. Added the `C-c a` shortcut and the `M-x toggle-datapack-output-auto-scroll` command to toggle it; when disabled, the manually viewed position is preserved. Added output-scroll and shortcut regression tests.
- Changed `scoreboard players enable <targets> <objective>`: when every target is already enabled it now reports `[警告] 没有发生变化：记分项 <objective> 的触发器已经启用` and returns failure `0` instead of a command error, without counting a failed command or stopping later commands; a missing objective, a non-`trigger` objective and invalid arguments remain command errors. Added regression coverage. Also fixed non-dummy scoreboard sync detection: selectors filtered only by `dummy` objectives and inner `execute ... run function`/`run tag` commands that do not read scores no longer fall back to a full-table server sync; commands that actually read non-dummy objectives still sync only the involved objectives. Added detector and sync-plan regression tests.
- Fixed the highlighting failure caused by the unimplemented `execute store result|success entity <target> <path> <type> <scale>` form: implemented its parsing and local execution, writing scaled values into entity NBT with the requested type while preserving the entity's existing `UUID` and `id` and requiring the target entity to still exist when the store is applied. The entity target, the path keys `data`/`frontier`/`x` in `data.frontier[-1].x`, the `int` type and `scale` now use their semantic colors, and the following `data get entity @s Pos[0]` after `run` keeps its own highlighting. Added parse, execution and highlighting regression tests for the user's x/y/z commands and for `store success entity`. `execute store ... block` remains unsupported.
- Implemented the seven Java Edition `tp`/`teleport` forms: teleport to an entity, teleport to a location (using the executor when no target is given), explicit targets plus a location (preserving target rotation), explicit rotation, facing a location and facing an entity (default `feet`, with `eyes` supported). Teleporting updates the entity NBT `Pos`/`Rotation` while preserving other NBT, and the command result is the number of entities actually teleported. Execution sources now track yaw/pitch, and `execute at` copies the target entity's rotation for `teleport <location>`. Facing uses the vanilla atan2 formula and angle wrapping; common entity eye heights are built in, with unknown types falling back to feet. Debug server mirrors reconstruct `as`, `positioned`, `rotated` and dimension explicitly for `tp`/`teleport`. Added lexer/parser, diagnostic, execution, result-count, error, server-mirror and highlighting regression tests; `tp`/`teleport` are no longer diagnosed as unsupported commands.
- Fixed block tags in `execute if/unless block` not being recognized as custom tag links: a static `#namespace:path` block tag now uses the bright cyan underlined link style, `C-c g` opens `data/<namespace>/tags/block/<path>.json` (legacy `blocks` directories are also supported), and hover preview, Find file history and per-file cursor restoration work. Plain block IDs keep their teal color. A macro tag such as `#$(name)` (for example `#$(match)` on a macro line) cannot be resolved statically before expansion, so it keeps the macro colors and is not linked. Added highlighting coverage for the user's `$execute unless block ~ ~ ~ #vm:excluded_blocks if block ~ ~ ~ #$(match) ...` line, plus block-tag jump and hover-preview regression tests.
- Implemented `data remove (block <pos>|entity <target>|storage <storage-id>) <path>`: removes all tags selected by the path, returns `1` on success, and fails when the path does not exist or selects nothing. For `block`, missing block-entity NBT is read back through debug server mode and a successful removal clears the block's predicate cache. For `entity`, exactly one entity must be selected and an existing `UUID` or entity-type `id` is preserved. `storage` keeps its existing behavior. Syntax highlighting now distinguishes all three targets like `get`/`merge`/`modify`: `block` coordinates use number colors, the `entity` target uses selector/entity-target colors, and the `storage` resource location and following NBT path are colored separately. Added regression tests for deleting from all three targets, clearing the predicate cache, preserving identity fields, error paths, parse diagnostics and highlighting.
- Fixed `tellraw` syntax highlighting: the target selector (such as `@s`) now uses selector/entity-target colors, and the following text component is highlighted as JSON/SNBT (keys, string values, numbers and booleans) instead of treating the target and whole component as one green string. Added highlighting regression tests for `tellraw @s {"text":"VeinMiner enabled for you.","color":"green"}` and `execute run tellraw ...`.
- Added `function <name> with entity <target> [<path>]` macro arguments: a compound tag read from one entity's NBT path (for example `@s data`) is passed as the macro argument object, or the whole entity data when the path is omitted; the path must select exactly one compound tag. Fixed syntax highlighting for this call form: `with`, `entity`, the entity target and the following NBT path use their semantic colors, and a path key such as `data` is no longer misclassified as the `data` command. Added execution tests for entity-NBT macro arguments, non-compound rejection, parse diagnostics and highlighting.
- Error line-number markers: parse errors, argument-validation errors and runtime errors mark the corresponding line numbers with a red background and bold white text, visible even when that line is not the current line; an erroneous current line uses the red background instead of the normal orange current-line style. Added regression tests for an off-cursor error line, relative-number red backgrounds and current-error precedence.
- Improved macro and function-argument highlighting: `function <id> with storage <id> [<path>]` now colors `with`/`storage`, the storage ID and the argument path semantically; the leading `$` macro marker and every valid `$(key)` placeholder (including those inside `say`/`tellraw` messages) use the macro style, rendered with inverse colors (yellow background, black text). Macro-line hover: for an already-called macro function (paused in debug mode or recorded by the most recent normal simulation/debug call), resting on the leading `$` for about 650ms shows the expanded command line in place, removing `$` and substituting actual values; before the delay, after moving the cursor away, or on a key press it restores the line without modifying the buffer. Editor diagnostics skip macro lines while keeping diagnostics on other lines. Added highlighting, inverse-color, function-argument, normal/debug hover-expansion and macro-argument recording regression tests.
- Fixed highlighting for `execute store result|success storage`: the storage ID, NBT path, data type and scale are now colored separately, and the path key `value` is no longer treated as the `data ... value` keyword; `scoreboard players get`/`reset` now use the same target/objective coloring as `set`/`add`/`remove`. Added a highlighting regression test for `execute store result storage vm:runtime owner.value int 1 run scoreboard players get @s vmr.owner` and a parse/execution test for the same command.
- Implemented `scoreboard players enable <targets> <objective>`: it accepts only an existing `trigger` objective and supports target selectors, player names/UUIDs, `#` fake-player holders and `*`, including non-player entity targets. Missing scores are created as `0`, existing scores are preserved, success result is the number of newly enabled targets, and enabling an already-enabled target set reports the vanilla-style error. Enabled state is stored per holder/objective, persisted under `scoreboard.enabledTriggers`, copied with the context and cleared by `reset` or objective removal. Added dedicated highlighting, read/sync detection, non-player target, missing-score, error-branch and persistence regression tests.
- Removed the `say` type probe from server entity refreshes: startup snapshots, `-ue`, `-us` and on-demand sync no longer collect entity display names, send `execute ... if entity ... run say <token>`, or keep a UUID cache of verified types. Existing `id` values in NBT returned by `data get entity` are preserved, players still receive `id:"minecraft:player"` through the UUID query, and other entities without `id` keep their returned data. Deleted `MinecraftEntityTypeProbe`, its tests and the `say` probe support in the test lifecycle double, and added regression assertions that startup/refresh no longer call `say`.
- Cache parsed functions: `FunctionSimulator` caches `ParsedFunction` for non-macro functions by function ID + source text, and caches expanded macro results by function ID + source text + macro arguments (LRU cap 512); changed function content is parsed again. During continuous `M-x run`, the tick function and its callees no longer rerun ANTLR parsing on every tick. Added regression tests for same-function reuse, reparsing after content changes, and macro-argument isolation/reuse.
- Optimized on-demand server scoreboard synchronization: added `ScoreboardSyncPlan`, where `FunctionSimulator` extracts the holder/objective pairs actually read by the parsed command. Explicit names/UUIDs or a top-level `@s` query only the relevant scores for those holders and no longer refresh the full entity list; selectors/`*` or `@s` inside an `execute` branch fall back only to all entity holders for the objectives involved; text components, external predicates and numeric providers whose objectives cannot be extracted still fall back to a whole-table refresh. Server responses now write back only the requested objectives and only clear old records for those objectives. Updated debug/ordinary server sync tests and added a targeted-query regression test for `M-x run`.
- Improved client download and on-demand real-server preparation: while `mts -j` prepares the Minecraft client for the first time, the echo area shows metadata resolution, file checks, download percentage, downloaded/total MB, completed/total files and the launch stage in real time; progress no longer overwrites the final result after launch completes. Manual `mts -s/-rs` or debug startup now asks directly for EULA acceptance when the real server is missing or not accepted instead of only pointing to settings: after acceptance it automatically downloads a missing `server.jar` and resumes the original operation; an installed server only has `eula.txt` written and continues; if EULA is already accepted, downloading starts immediately; declining EULA, download failure or unavailable Java cancels the operation and reports why. Added regression tests for progress callbacks/UI, EULA acceptance/decline, automatic download resumption, already-accepted direct download and debug-start preflight.
- Added the normal-mode continuous data pack runner `M-x run`: it infers the data pack root from the current saved `.mcfunction`, executes `#minecraft:load` once at startup, then about every 50ms (20 ticks/second) executes `#minecraft:tick`, increments internal `gameTicks` by one tick and sends `tick step 1` to an available server; `C-c C-q` stops it. The `*RedTrace Output*` report continuously refreshes `Status`, `Time` (`hour:minute:second#tick`, with 20 ticks = 1 second and normal carry), `Ticks`, `Commands` and `Failed`, and output timestamps use the advanced clock; the latest 2000 output lines are kept. It follows normal server ownership: an automatic server is stopped and cleaned after stopping, while a manual server is reused and kept frozen; without a server, or when startup fails, it falls back to local execution with no `tick step` commands. Missing `#minecraft:load` / `#minecraft:tick` tags are treated as empty; editing, other simulations, debug mode, manual `mts` commands and context load/save are rejected while it runs. Added `FunctionSimulator.runFunctionTag`, `MinecraftContext.advanceGameTicks`, entry-tag resolution and regression tests for local ticking, clock/timestamps, automatic/manual servers, stop cleanup and startup-failure fallback.
- Added strict editor-time diagnostics for `gamerule`: the same 58-rule table used at runtime now checks case-sensitive rule names, boolean values, 32-bit integer ranges and nested forms such as `execute ... run gamerule` and `return run gamerule`. `gamerule keepInventory true` now immediately shows an **Invalid argument** card with the exact column and `Did you mean "keep_inventory"?`; a static argument diagnostic on a line is no longer replaced by a generic runtime error. Added regression tests for unknown rules, camelCase/case suggestions, invalid value types/ranges, nested commands and cards before and after a run.
- Added floating diagnostic cards: press `C-c !` on a `.mcfunction` error line or wait 300ms for the cursor to open one, showing the syntax-highlighted original command, line/column with a `^` caret for parse errors, the reason, spelling suggestions and hints; `Esc` closes it without reopening while the cursor remains on that line. Cards distinguish **Parse error**, **Invalid argument**, **Not supported** and **Runtime error**, cover unsaved parse errors and runtime failures from normal simulations and debug runs, suggest close implemented commands for typos (for example `exectue` → `execute`), list supported commands for recognised vanilla commands that are not implemented, and only show a runtime column when one can be located. Cards wrap to the window width, take priority over function-link previews and never modify the buffer or cursor. Added regression tests for diagnostic classification, spelling suggestions, cache invalidation, interaction, rendering and runtime cards.
- Manually started Minecraft servers now execute `/tick freeze` as soon as they become ready. Debug and ordinary simulations that reuse such a server leave it frozen afterward; ending, cancelling or completing them no longer unfreezes it (the `tick query`/`tick unfreeze` restoration step was removed). Automatically started temporary servers are still stopped and cleaned when debug/ordinary simulation ends.

### v1.3.0

- Extended debug change highlighting to scoreboards and game rules: every command compares the full scoreboard and all 58 game rules before/after execution, producing structured differences for added/changed/removed scores, added/removed objectives and changed gamerules. The debug tree reuses red-background/white-text rows, inverted selected rows and `old value → new value`; removed scores/objectives mark their still-existing parent nodes, and paused-line summaries include `scoreboard ...` and `gamerule ...` changes. Added formatter unit tests and scoreboard/gamerule debug-tree UI tests.
- Completed `scoreboard players operation <targets> <targetObjective> <operation> <source> <sourceObjective>`: all nine operations (`=`, `+=`, `-=`, `*=`, `/=`, `%=`, `<`, `>`, `><`), multiple targets and sources (targets outer, sources inner), missing target/source scores created as 0, Java `Math.floorDiv`/`Math.floorMod`, 32-bit overflow wraparound, and failure on division by zero. A successful command returns the sum of every target's final score. Added dedicated highlighting, arithmetic/edge-case, missing-holder, multi-target/multi-source and result tests, verified against a real 26.3 server.
- Fixed RedTrace-launched Minecraft clients being closed by debug or ordinary simulations: clients are no longer unconditionally closed when a simulation starts or ends, and are closed only when the server process actually stops, their player leaves, or RedTrace exits. Clients stay open while debug and ordinary simulations reuse a manual server. Added regression tests for keeping manual-server clients across debug/ordinary simulations and closing them when the server stops.
- Implemented Java Edition 26.3 `execute (if|unless) items block|entity <source> <slots> <item-predicate>`, covering entity equipment (`weapon.*`, `armor.*`, `saddle`, etc.), player hotbar/inventory/ender chest and block containers (`container.*`, `contents`); item predicates support `*`, item IDs, data-pack `#item-tags`, bundled vanilla 26.3 item tags, `count`, `custom_data~{...}`, NBT equality/subset matching for other components, and the vanilla enchantment-predicate list format for `enchantments~[...]` / `stored_enchantments~[...]`. A successful `if` returns the sum of matching item counts; successful `unless` returns 1. Wired into execute previews and syntax highlighting, with regression tests for the user's example-equivalent command, multiple entities/slots, player inventories, block containers, tags and component predicates. Arbitrary SNBT slot sources and custom registered slot sources remain unimplemented.
- Refactored Minecraft server startup and lifecycle: added manual `mts -s`/`mts -rs` startup with Java-native `-Xms`/`-Xmx` memory arguments; `-s` keeps generated runtime data, while `-rs` clears it before startup and keeps the required installation files. The server now distinguishes automatic and manual ownership: debug and normal simulations still start a temporary server automatically when no manual server exists and stop and clean it afterward; an existing manual server (running or starting) is reused without launching a second process, and ending the simulation restores the pre-use tick state without stopping or cleaning it. `mts -c`/`-u`/`-ue`/`-us`/`-j` are also available outside debug mode while a manual server is running; exiting RedTrace stops a manual server but keeps its world and other data. Added regression tests for startup options, memory arguments, `-rs` cleanup, the single-instance rule, reuse, cancellation and exit, and verified startup arguments plus real tick query/freeze/restore feedback against a 26.3 server.
- Fixed the stall behind "Refreshing all Minecraft server state...": scoreboard synchronization previously ran one `scoreboard players get` per entity × objective, each waiting for a 250ms output-quiet window (for example 70 entities × 69 objectives ≈ 4830 commands); it now runs one `scoreboard players list <UUID>` per entity in a single command batch and parses all scores for each holder. Online-player headers use the player name and are mapped back to the entity UUID by batch query order; objectives missing from a returned holder clear the old record. `mts -u`/`mts -us` and on-demand debug synchronization share this batched path. Added regression tests for batch score parsing, multi-holder clearing and player-name mapping.
- Implemented Java Edition 26.3 `kill [<targets>]`: without targets it uses the current executor; on success all matching entities are removed from the game-context entity list and the result is the number actually removed, while no match or no executor fails with result 0. Targets accept selectors, player/entity names, quoted names and UUIDs; removal keeps the executor and `at` entity indices in sync and rebinds planned `execute as` branches by UUID; the debug-server mirror command is generated before local removal. Added `kill`, entity-removal, branch, highlighting and scoreboard-read-detection regression tests.
- Implemented the `execute in <dimension>` context subcommand: it scales x/z by the ratio of the current and target dimension types' `coordinate_scale` (y unchanged), switches the execution dimension, accepts dimension IDs with the `minecraft:` namespace omitted, and rejects unknown dimensions. Dimension definitions now carry `coordinateScale`, resolved from vanilla dimension types and data-pack `data/<namespace>/dimension_type/**.json` (`overworld`/`overworld_caves`/`the_end` = 1, `the_nether` = 8); it is wired into real execution, step prediction, debug traces, `execute in` highlighting and mirrored server commands. Added regression tests for scaling, data-pack dimension types, step prediction and highlighting.
- Implemented the Java Edition 26.3 `effect` command: `effect give <targets> <effect> [<seconds>|infinite] [<amplifier>] [<hideParticles>]` and `effect clear [<targets> [<effect>]]`, including target selectors/names/UUIDs, built-in effect ID validation, entity-type immunity, living-entity filtering, duration/amplifier bounds and `MobEffectInstance.update` hidden-effect merging. Matching the 26.3 measurements: success makes `execute store success` 1 and the result is the number of entities whose effect was actually added/updated or removed; when nothing changes the whole command fails with result and both store values 0. Successful commands update the entity NBT `active_effects` (`duration`, `show_icon`, optional `amplifier`, `id`, `show_particles` only when false, `hidden_effect`), and debug server mode then runs `data get entity` per affected UUID to refresh the game-context entity from the server. Added command, NBT, result, server-refresh and syntax-highlighting regression tests.
- Corrected `effect` entity immunity against the status effect list and measurements on the 26.3 server: spiders, cave spiders, nautiluses and zombie nautiluses are immune to poison; wither skeletons are immune to wither; the Parched is immune to weakness; and the wither and ender dragon are immune to all effects. Added regression tests for the complete effect ID list and these immunity rules. The wiki also marks `fatal_poison` and `freezing` as Bedrock-only; the 26.3 Java server rejects both IDs.
- Added clickable teleport links to the debug `Game context → Entities` tree: with a top-level entity node (whose label shows the UUID) selected, pressing `C-c g` sends a teleport `tellraw` to the debug server that shows the entity UUID and runs `tp <x> <y> <z>` from the entity `Pos` when clicked. The hover uses `show_text` (26.3 only displays `show_entity` hover when F3+H advanced tooltips are enabled) and shows the name resolved from the UUID selector, the entity type localized from `id`, and the canonical UUID. The command is sent through the server `send` path; merely selecting or moving the selection, or jumping from an `execute as` caller link, sends nothing — the entity node must be selected and then `C-c g` pressed. It is not sent when UUID, `id` or `Pos` is missing, and a non-running server reports the problem in the echo area. Added command-builder and UI regression tests.
- Completed the `data modify` `from`/`string`/`compute` sources: `from` and `string` now accept `block <pos>`, `entity <target>` and `storage <storage-id>` targets (the path is optional; a missing storage is treated as an empty compound; `string` converts numbers to their SNBT text with type suffixes, slices by index with negative values, and fails on out-of-range indices), and `compute` accepts `default`/`block`/`entity` with `integer`/`float` numeric providers. `set`/`merge` results now count only targets whose value actually changes (same-value sets and empty merges fail with result 0 as in 26.3), and failed `data modify` commands (including entity-source warnings) write 0 through `execute store`. Added syntax highlighting and regression tests for the new `from`/`string`/`compute` forms; debug summaries continue to show before/after storage differences.
- Added a team collection to the game context: `Team` stores a name, display name, color, `friendlyFire`, `seeFriendlyInvisibles`, nametag/death-message visibility, collision rule, prefix, suffix and an ordered member-holder list. Member keys match scoreboard entity holders (UUID, or `@e[index]` without one), a holder belongs to only one team, and joining a new team removes it from the old one. `GameContext` / `MinecraftContext` gain `teams()` / `withTeams(...)`; the context JSON version is now 4 and stores `teams`, while version 1/2/3 files still load with no teams; the debug tree shows a `Teams` branch when teams exist. Implemented Java Edition `team add` / `remove` / `empty` / `modify` / `join` / `leave` / `list` with the result semantics measured on 26.3, added the `team=` / `team=!` target-selector filters (repeatable with AND semantics) and wired them into step prediction. Added team-command, context round-trip, selector, prediction and debug-tree regression tests.
- Added the `C-c C-f` debug shortcut: while paused, it releases the cursor in the source window so arrows, `C-n`/`C-p`, `C-b`/`C-f`, and page keys move the file cursor normally and scroll the viewport, revealing code below the paused line that was covered by the inline game-context/execute tree. Pressing `C-c C-f` again returns to the paused line and restores its inline summary and tree. Stepping/continuing, a new pause or leaving debug mode re-locks automatically, and text editing remains disabled while debugging. Added a UI regression test.
- Fixed slow execution caused by overly broad on-demand server scoreboard synchronization: all entities and non-dummy scores are now refreshed only when the command actually reads a non-dummy objective. Commands that touch only dummy objectives (for example `execute if predicate luisb1202:random2 run scoreboard players add @s[tag=afijo_aplastante] q_aplastante 3` when the predicate does not read non-dummy scores) are no longer burdened by unrelated statistics objectives. Sync for genuine non-dummy reads, scoreboard-reading external predicates and `scores` selectors remains, with detector and synchronization regression tests.
- Changed missing entities in `data get/merge/modify entity` to warnings: an unmatched selector or a missing name/UUID now reports `[警告] 没有找到实体：<target>` and returns failure 0 without counting as a failed command, triggering error pausing or stopping later commands. A selector matching multiple entities, an ambiguous name and an invalid target string remain command errors. The existing warning when a target selector matches no entity is unchanged. Added regression tests.
- Fixed debug step prediction treating a random or temporarily undecidable condition (for example `execute if predicate luisb1202:random2.5 run data modify ...`) as a function call. An uncertain condition now triggers the "Next line calls a function" step prompt only when the command syntax actually contains `function`, `execute if/unless function`, or a function call in a nested `run` chain. Commands such as `run data modify` and `run say` that contain no function invocation step normally instead of prompting; random conditions around a real `run function` still prompt. Added a step-prediction regression test.
- Implemented the target-selector `scores={objective=range,...}` argument: exact scores, `a..b`, `a..`, `..b` and `..` 32-bit integer inclusive ranges filter entities by scoreboard values for every command and `execute` condition using target selectors. Repeated objectives are allowed and all conditions apply; entities without a score or with a missing objective do not match, and `scores={}` adds no filtering. Repeated `scores` options, inverted/invalid ranges and Bedrock's `!` negation produce command errors. Scoreboard context is threaded through step prediction and command selector calls, and selector `scores` now has dedicated highlighting: purple key, bold bright cyan objective names, peach ranges and plain braces/commas/equals signs.
- Implemented `execute if/unless score` fully: `target/source` accept target selectors, player names (including offline names), UUIDs, `#` fake-player names and `*`; comparisons support `=`, `<`, `<=`, `>`, `>=`, and `matches <range>` supports exact values, open/closed ranges and the full range. Holders without a score and `*` make the condition fail; selectors that can match multiple entities, missing objectives, invalid ranges and minimum > maximum produce command errors. Added dedicated highlighting for `execute if/unless score`: keyword-colored `score`/operators/`matches`, three-part selector targets, bold bright cyan holders and objectives, and peach ranges, with step-prediction and regression tests.
- Fixed dedicated `scoreboard` highlighting after `execute ... run`: targets and selectors, objective names and scores of `scoreboard players set/add/remove`, as well as objectives, criteria and display names of `scoreboard objectives add/remove`, keep their colors instead of only working at the start of a line. Added a highlighting regression test for the reported `execute if predicate luisb1202:random2 run scoreboard players add @s[tag=afijo_aplastante] q_aplastante 3`, plus `objectives add` / `remove` after `run`.
- Implemented `data modify block/entity`: `data modify block <pos> <path> ...` reads and writes back the referenced block's block-entity NBT (reading it from the debug server when missing and clearing the block-predicate cache after modification), while `data modify entity <target> <path> ...` accepts selectors, UUIDs, offline player names and `CustomName`/`name`, requires exactly one entity, and preserves the existing `UUID` and entity-type `id`. Both reuse the `storage` semantics for `set/merge/append/prepend/insert/compute` and data sources, returning the number of changed targets. Fixed NBT path keys such as `DeathLootTable` not being highlighted in `data modify entity`, and added coordinate, target and path highlighting for `data modify block/entity`. Added regression tests for highlighting the reported command and for block/entity/storage modifications.
- Implemented all three `data merge (block|entity|storage)` targets: `data merge block <pos> <nbt>` merges block-entity NBT of a referenced block (reading and caching it from the debug server when missing, then clearing stale block-predicate cache entries); `data merge entity <target> <nbt>` accepts selectors/UUIDs/offline player names/CustomName, requires exactly one entity, and does not rewrite the existing `UUID` or entity-type `id`; `data merge storage` keeps recursive merging. Success returns `1` for all three target types. Added coordinate, target and SNBT highlighting for `data merge block/entity`; `data merge storage` before/after differences continue to be shown by the debug summary (now covered by a regression test). Added block/entity/storage merge, server-fallback cache, invalid-input and storage-diff tests.
- Refined `scoreboard players add`/`remove`: `add` starts from `0` for holders without a score and clamps the result to the 32-bit range; negative values are now rejected as command errors per Java Edition rules instead of acting as reverse arithmetic, and create/change no scores. `add`/`remove` now get the same target/objective/score highlighting as `set`. Added regression tests for missing scores, zero values, positive additions, upper-bound clamping and negative rejection.
- Added external data-pack predicate support for `execute if/unless predicate <namespace:path>`: files are loaded from `data/<namespace>/predicate/<path>.json` (legacy `predicates/` is also supported) and cached; both the JSON `condition` field and the inline `type` field work, with nested subpredicates recognizing both. Paths may contain dots and numeric segments (for example `luisb1202:random2.5`); missing or invalid files produce command errors. External predicates are integrated with step previews and on-demand scoreboard synchronization in `ScoreboardReadDetector`. Predicate IDs use the function hyperlink style and support `C-c g` jumps and hover previews, and trailing numeric path segments are no longer miscolored as numbers. Added external-predicate execution, preview, sync-detection, highlighting and hyperlink regression tests.
- Implemented full target support for `execute store result|success score <targets> <objective>`: targets may be target selectors, player/offline-player names, UUIDs, `#` fake players, or `*` (all tracked holders). Selectors are evaluated in the execution context at the `store` subcommand and can write multiple holders; the objective must already exist. Fixed nested execute commands such as `execute as @s run execute store result score @s mobhpmax run data get entity @s Health` being rejected, and added dedicated highlighting for `store result|success score`. Added selector, UUID, `*`, dotted-objective and nested-execute regression tests.
- Implemented the Java Edition `gamemode` target-selector argument: supports `gamemode=survival|creative|adventure|spectator` and negation, repeated conditions must all match, and matching reads `playerGameType` from player NBT (missing defaults to survival); non-player targets are always filtered out. Selector highlighting now uses three colors: base variables such as `@e` teal, parameter keys purple and parameter values soft green, while `type=#...` entity type tags keep the bright cyan underlined link style. Added selector matching, command-integration, nested selector-argument and renderer regression tests.
- Fixed `say`/`tellraw`/`title`/`tag` message-mode lexer rules being triggered outside command position: SNBT keys such as `tag` in inventory data `{Slot:-106b,tag:{kalcifer:1}}` are no longer treated as message commands, so `nbt=` selector arguments and SNBT in `data modify ... value` parse correctly; message commands at line start or after `execute ... run` / `return run` still enter message mode as before. Added SNBT, `nbt=` selector and data-SNBT regression tests.
- Added dedicated `.mcfunction` highlighting for `data get`, `data remove`, `data merge`, `data modify` and `execute if/unless data storage` conditions: storage resource locations, NBT path keys, path indices, `insert` indices, `get` `scale`, `data get block` coordinates, bare `data get entity` targets, and arguments of `value`/`merge`/`compute default`/`from storage`/`string storage` now use their semantic colors. SNBT keys such as `get`, `value`, `set` and `data` are no longer miscolored by the generic command/keyword rules. Added data highlighting regression tests.
- Corrected and covered the Java Edition 26.3 `/data` output table: every successful `data get` has success count and `execute store success` value `1`, while the special numeric/string-length/element-count values only apply to `execute store result`; a failed `data get` yields `0` for both the success count and both store results. Also fixed successful `data remove` so `execute store result` returns `1` instead of the number of removed tags. Added `data get` success/failure store tests and `execute store success`/`result` table tests for `data merge`, `data remove`, and `data modify append/prepend/insert/set/merge`.
- `data get` now supports `block`, `entity` and `storage` targets with optional `<path>` / `<scale>`: entities accept target selectors, UUIDs, offline player names and custom names; blocks read referenced-block data from the game context and fetch/cache it from the debug server when missing. Return values follow Java Edition 26.3 behavior observed on a real server: no path returns 1; numbers are floored, strings return UTF-16 length, and compounds/lists/typed arrays return their element count; with a path exactly one tag must be selected. `scale` only accepts numeric tags; strings, compounds, lists and arrays fail instead of ignoring the scale. Real 26.3 probing confirmed `Can't get <path>; only numeric tags are allowed`. Added storage-result, entity-target, block-target, server-fallback, multi-select-rejection and non-numeric-scale tests.
- The debug `Game context → Entities` tree now marks the current executor: using the debug session's current execution-source index, the corresponding entity row shows an `Executor` marker on the right. The marker does not change the UUID label, node path or UUID jumps; it refreshes at pause points as `execute as` branches change and is hidden when there is no executor. Added entity-tree marker, no-executor, UUID-path preservation and UI regression tests.
- Fixed repeated target-selector conditions being overwritten by the later condition: `tag`, `nbt` and `type` now keep every condition and require all of them (AND), so `@e[tag=hostile,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]` no longer keeps only the last `tag`. The matched entity count and function-call branch count shown by `execute as` prediction are now correct. Added regression tests for repeated `tag`/`nbt`/`type` conditions and the predicted branch count.
- Fixed multi-branch function-call stepping showing only the branch prompt without the `execute` execution tree: before each branch call the simulator now produces a snapshot of the current execute tree containing completed branches' real `run` nodes and results, the current branch's pending command and waiting choice, and the remaining `as`/`at` branches; the debug UI shows that tree at the branch pause and refreshes it for the next branch. Added regression assertions for the debug-session tree snapshot and the UI display.
- Vanilla entity-type tags are now bundled with the program: all 49 `data/minecraft/tags/entity_type/*.json` files from official Minecraft Java Edition 26.3 client data are included, so `type=#minecraft:impact_projectiles`, `#minecraft:arrows` and other tags resolve recursively even in offline simulation or server-backed debugging without a downloaded client. A data-pack tag with the same ID is merged with the vanilla tag by default and replaces it when it sets `replace:true`. Added tests for nested vanilla tags, merge/replace semantics and selector matching.
- Server entity snapshots now fill in missing `id` types: the display-name prefix from `data get entity` feedback is mapped to candidate types and verified by the server with `execute as <UUID> if entity @s[type=<candidate>] run say <unique-token>` before `id` is written. This lets animals, projectiles and other non-player entities participate in type selectors and type tags while avoiding false matches such as a dropped arrow; entities with custom names are not guessed, and ambiguous names (for example the two Wind Charge types) are verified candidate by candidate. Verified types are cached by UUID for the lifetime of the server session to avoid resending messages. Added server chat-capture, startup-snapshot and `-ue` refresh, false-positive guard, ambiguous-candidate and cache regression tests, and verified a pig, a dropped arrow and a wind charge on a real 26.3 server.
- Fixed hover-preview overlays stripping all ANSI styling from covered source rows and thus removing syntax highlighting from the visible left and right parts of those rows: the original ANSI is now sliced by display column with true colors, bold and underline token styles preserved, and styling is isolated around the popup. Added regression assertions for command and string highlighting on a row partly covered by the popup.
- Fixed the pale-blue debug pause background erasing all syntax highlighting: the paused line now keeps token-level coloring for commands, keywords, strings, numbers, comments, macros, selectors, objectives, criteria, game rules, tags, block IDs/states and entity IDs, using a palette readable on the light-blue background; function names keep their deep-cyan bold underline link style. Added paused-line command, keyword and number highlighting regression assertions.
- Debug stepping now handles multi-target `execute ... run function` commands branch by branch: instead of one step prompt for the whole execute, it pauses before each target branch's function call and shows the branch ordinal and `@s` UUID prefix; stepping into one branch and returning continues asking for the next, stepping over runs that branch's function and asks for the next, and continue or `C-g` at a branch prompt clears the remaining prompts. The original single-branch prompt and preview behavior is unchanged. Added debugger, UI and predictor branch-count regression tests.
- On a client's first launch, `mts -j` now imports the closest vanilla client configuration from this computer: it scans the standard official launcher, Microsoft Store and BakaXL-configured game directories, prioritizes vanilla versions over modded ones, and selects the closest version by version number and release stage. A version-isolated `options.txt` is preferred over a shared installation-root configuration. The import keeps video, key bindings and other existing settings, changes only the language to the current RedTrace interface language and disables the first-run onboarding flags; a complete existing configuration is not overwritten. Local verification selected the isolated vanilla `26.3` configuration. Added tests for discovery, vanilla priority, isolated/shared selection, preservation rules and language/onboarding overrides.
- `mts -j` now manages its client lifecycle: for clients launched by this session through the command, it sends `op <player>` with the original launch name after the server log confirms that the player joined, and closes the corresponding client when the player leaves the server (`left the game` or `lost connection`). Stopping the debug server, ending the debug session or exiting RedTrace closes every launched client. Fixed player-join detection for 26.3 server lines with the `System chat:` prefix, which previously prevented the automatic full refresh from running, while keeping the legacy format and still excluding chat and `[Server]` text. Added coverage for multiple clients, OP grants, automatic closing on departure and 26.3 join refreshes.
- Added `mts -j "<player>"` (equivalent to `minecraft_test_server -j "<player>"`): while the debug server is running, RedTrace starts a new Minecraft Java Edition 26.3 client with that offline player name and joins the current server through `--quickPlayMultiplayer`. Client files are downloaded into the `minecraft-client/` temporary directory beside the JAR (configurable in settings; key `mc_client_dir`); before launch, the client's `options.txt` is written with the current RedTrace interface language and first-run onboarding is disabled, and the 26.3 client jar, libraries and asset objects are fetched from Mojang's official metadata with the configured proxy and SHA-1 verification. The client uses an isolated game directory, offline UUID and Java 25; installation and launch run on a background thread, and the result and log path are written to the debug output. Player names are limited to 3–16 letters, digits or underscores. Added tests for launch command construction, offline UUID/address handling, command dispatch and failure reporting. A real 26.3 server verified that `BXWBB` joins automatically.
- Fixed `execute positioned <pos>` execution traces and step previews concatenating coordinate tokens (for example, `8 5 7` was shown as `857`): the coordinate range is now taken from the original command text, preserving the spaces between coordinates.
- Implemented `execute positioned as <targets>`: it evaluates the target selector against the current execution source and creates one execution branch per target at that entity's `Pos` without changing the `@s` executor or the dimension. All target positions form command contexts in breadth-first order before subsequent subcommands or `run` execute, and each branch counts against `max_command_forks`. Matching no target produces a warning and failure 0; step previews traverse every target branch. Mirrored leaf commands use the resolved absolute coordinates `positioned <x> <y> <z>`. Tests cover highlighting for both `execute positioned <pos>` coordinates and `positioned as <targets>` keywords/selectors.
- Implemented `/summon <entity> [<pos>] [<nbt>]` and `execute summon <entity>`: after resolving the execution position and entity type, RedTrace spawns the entity with `execute positioned <pos> summon <entity> run data get entity @s` and reads the initial NBT and UUID; without NBT it stores the initial NBT (with `id` added) directly, while with NBT it applies the original SNBT through `data merge entity <uuid> <original-SNBT>` and reads the final NBT back with `data get entity <uuid>`. The original `summon` is never sent again, and `execute summon` switches subsequent `@s` to the new entity. A local minimal-entity fallback is used when no synchronous server execution channel exists. When the spawn chunk is unloaded, the readback returns `No entity was found`; RedTrace temporarily runs `forceload add` for that chunk, waits for the entity to become readable, reapplies the NBT, reads it back, and finally runs `forceload remove` while preserving chunks already force-loaded by another source. Added `summon` / `execute summon` highlighting: command name blue, entity IDs pink `#F5C2E7`, optional summon coordinates and `execute positioned` coordinates peach, and NBT in SNBT colors.
- Added syntax highlighting for `execute if/unless block` test subcommands: coordinates (`~` with offsets and numeric coordinates) use the number color, block IDs and `#block` tags are teal, block-state property names are bold bright cyan with SNBT-colored values, and block-entity NBT uses SNBT token coloring; a `#block` tag is no longer mistaken for an inline comment.
- Fixed and cleaned up all 45 historically failing tests: 12 test classes now assert current line-number gutters and soft wrapping, localization, prefilled find-file paths, terminal integration, the debug "Game context" tree (`$/__storage__` paths and added branches) and the function-call step confirmation. Fixed wrapped-row counting that double-subtracted the breakpoint gutter, keeping scroll positioning consistent with rendering. The terminal integration tests now use a synchronous `DumbTerminal` directly, avoiding CI POSIX output pumps truncating the tail of captured frames. `ciTest` no longer excludes any classes and, like `test`, runs all 63 test classes and 447 tests.
- Implemented `execute if/unless block <pos> <block-predicate>`: it matches a block ID, `#block-tag`, optional `[state=value,...]` block states and an optional block-entity NBT predicate against referenced blocks in the current execution dimension; the command source now carries a dimension. Absolute and relative coordinates are floored to block coordinates. If the block is not loaded or its type/state/NBT information is insufficient, the condition fails and `unless block` does not pass either, while the coordinate is recorded as an unknown referenced-block placeholder; determined predicate results are cached in `typeChecks`. On the server-backed path, unknown block-entity state is loaded with `/data get block` and predicates that cannot be decided locally are probed through a temporary scoreboard objective; a successful exact block-ID probe also fills in `type`. `if/unless block` also works as a trailing condition returning result 1/0, and step previews read referenced blocks and show the execution dimension, position, predicate and match result. Local `^` coordinates are not yet supported.
- Added a referenced-block list (`List<ReferencedBlock>`) to the game context, storing only blocks referenced by commands. `GameContext` gained a `blocks` component plus `withBlocks` / `block` accessors, and `MinecraftContext` supports reading, replacing, looking up by dimension and coordinates, and deduplicated writes. A `ReferencedBlock` stores `dimension`, `x`/`y`/`z`, optional exact `type`, a `states` block-state table (`null`/omitted means unknown, an empty table confirms no states), `typeChecks` boolean predicate cache, three-state `hasBlockEntity` and block-entity `nbt`; a missing type or uncached predicate stays unknown instead of being reported as non-matching. Context JSON is now `version: 3` with a `blocks` array while version 1/2 files remain readable, and the debug `Game context` tree gained a `Referenced Blocks` branch listing each block by coordinates with all non-empty fields (`dimension`, `x`/`y`/`z`, `type`, `states`, `typeChecks`, `hasBlockEntity`, `nbt`) expanded.
- `mts -us` now refreshes every objective (including dummy objectives and vanilla statistic criteria) instead of only non-dummy ones, and the new `mts -u` (`update_all`) runs every update category in order (currently entities plus all objectives) through an ordered update-category enum so future categories join the same full-update pipeline. Added the `mts -u` usage hint, full-refresh success/failure messages and matching Chinese and English text.
- Detected player joins now trigger one automatic `-u` full update: the server process exposes a raw console output-line listener via `MinecraftServerLifecycle.setOutputListener(...)`, and `EmacsSession` recognizes `joined the game` log lines. When a simulation thread is running, the refresh happens safely before its next command through `ServerCommandMirror.syncAtCommandBoundary(...)`; while paused it is fetched in the background and applied on the UI thread. Player chat with the same wording and `[Server]` text are not mistaken for join events.
- Leaf commands mirrored to the server for `execute ... run` now carry their final execution context: each entity branch that reaches `run` sends `execute as <executor-UUID> [at <position-entity-UUID>] [positioned <final-coordinates>] run <leaf-command>`, where `at` keeps the position entity and `positioned` keeps the final absolute coordinates. Leaf commands inside functions and `if/unless function` conditions inherit the owning execute context; ordinary top-level commands and commands in functions outside an execute context are still sent unchanged.
- Step previews before `C-c s` now evaluate `as`/`at`/`positioned`, `if/unless entity` and `if/unless block` against the current game-context entities, referenced blocks, current execution source (executor index, position and dimension), data-pack entity-type tags and block tags: an `as` node lists the matched callers by linked entity UUID and nests the rest of that branch under each caller; a zero-match `as`/`at` shows "分支执行中断：后续子命令不执行" and no longer displays the step prompt or "conditions passed". `if/unless block` shows the execution dimension, block position, block predicate and match result. The step decision and preview now share the same branch evaluation.
- The `execute` result tree now groups `as` branches by caller: an `as 子命令` node lists every caller selected from the current game-context entities, each labelled with its entity UUID and rendered as an underlined hyperlink; subsequent conditions, stores, nested subcommands and `run` results are nested under the caller node. With a UUID row selected, `C-c g` locates and selects the matching `Game context → Entities` row. `ExecuteTrace` gained an optional `linkTarget`, and `DebugStorageTree.Row` gained link metadata.
- In normal mode, `C-c C-r` now starts the Minecraft server asynchronously and uses the same mirrored path as debug mode when a server is available: it freezes the game, synchronizes gamerules, loads the entity snapshot, and uses `ServerCommandMirror` for on-demand non-dummy score synchronization, `tellraw` sent to the server before formatted local output, server-first `tag`/target removal, and the other server-backed behaviors. It stops and cleans up the server afterwards and keeps the normal `RedTrace simulation run` report format. If the server is not installed, fails to start, or the background simulation throws, RedTrace falls back to a local synchronous run and explains why in the echo area; while starting/running it rejects another run, entering debug mode and text editing. Debug mode always uses the same server mirror path whether or not execution is stepped or breakpoints are set.
- In debug server mode, `tellraw` now sends the complete command about to execute to the server first and then logs the locally simulated formatted text with an INFO-level timestamp, preserving the previous color, bold, italic and other styles and keeping server feedback out of the local text; if the server send fails, no simulated text is printed and a synchronization error is reported.
- Non-dummy objectives are now synchronized on demand in debug server mode: only commands that need to read the scoreboard trigger a pre-execution refresh that first refreshes entities and player types and then runs `scoreboard players get <UUID> <objective>` for every context entity UUID and every non-dummy objective. Scores are written back on success; explicit "none is set", unknown objectives, missing entities, or empty feedback clear that entity's old record, unrecognized non-empty feedback keeps the old value, and virtual holders remain unchanged. No synchronization queries run when only dummy objectives exist. `mts -us` / `minecraft_test_server -us` manually performs the read sequence and writes back on the UI thread after background reads; the manual `-us` path now synchronizes every objective including dummy ones (see “Unreleased”). `ScoreboardReadDetector.Rule` provides a registration interface and the central detector, while selectors, predicates, numeric providers and text components each expose a `usesScoreboard` marker.
- Fixed the underlined function-name highlight on a paused debug line extending to the end of the row: terminal attributes are now reset before switching between the function-name style and the normal paused-line style, then the paused-line background and foreground colors are applied again.
- In debug server mode, `scoreboard objectives remove <objective>` now sends the full command first and then removes the local objective and its display name and scores; if the local target does not exist, nothing changes and the command returns failure 0 without an error. Callbacks without synchronous server execution keep the local path; the `<objective>` token gets the same highlighting as `objectives add`.
- A target selector that matches no entities is now a warning: it prints `[警告]`, returns failure 0, is excluded from the failed-command count, and does not pause as an error; this covers the shared paths in `tellraw`, `title`, `scoreboard players`, `tag`, and `execute as/at`. Debug events gained `DebugEvent.Warning`, and ordinary simulation reports and the CLI also show warnings.
- Added syntax highlighting for the rule name after `gamerule` (including inside `execute ... run gamerule`); highlighting is positional and does not validate whether the rule exists. Minecraft 26.3 still accepts only snake_case names such as `keep_inventory`; `keepInventory` is reported as an unknown rule.
- In debug server mode, `tag <targets> remove <name>` now sends the full command first, then uses UUIDs from locally selected targets to run `data get entity <uuid> Tags` for each and replaces the entity's `Tags` with the server result; `Found no elements matching Tags` clears the tags, and `No entity was found` removes that entity from the game context. Future adapters follow the same convention. `ServerCommandMirror` gained an optional synchronous `execute` callback; ordinary simulation or callbacks without it keep the old local path. Tag names after `tag ... add|remove` now have syntax highlighting.
- Added a dimension list to the game context: it contains the three vanilla dimensions (overworld, the nether and the end) by default; each simulation/debug run recursively loads `data/<namespace>/dimension/**.json` from the current data pack and merges it by ID with the context's existing dimensions (the pack may override same-ID definitions). Dimension definitions are stored as `NbtCompound` and saved/restored through the context JSON `dimensions` field; the debug tree gains a `Dimensions` branch.
- The debug-mode `M-x mts` / `M-x minecraft_test_server` entry now takes arguments in the same `M-x` input instead of opening a second prompt: bare input shows usage; `-c "..."` runs a server command on a background serial thread (`\"` escapes double quotes and `\\` escapes backslashes); `-ue` (update_entity) reruns `execute as @e run data get entity @s` and refreshes the game-context entity list, including players; the startup entity snapshot and `-ue` share the entity query and the player-UUID completion query.
- Fixed player selectors after refreshing entities from the Minecraft server: `/data get entity` does not return `id`, so when the startup snapshot or `-ue` encounters entities without `id`, RedTrace now also runs `execute as @a run data get entity @s UUID` and adds `id:"minecraft:player"` only to matching player UUIDs; `@e` still matches every entity, and other entities without `id` are not treated as players.
- The debug-launched Minecraft server now always writes `online-mode=false` (online authentication disabled), `white-list=false` and `enforce-whitelist=false` (whitelist disabled so the server can be joined directly; existing values are overwritten) and, after the log reports `Done ...! For help`, automatically runs `tick freeze` (equivalent to `/tick freeze`); the mode-line indicator turns green after the freeze and all subsequent gamerule synchronization commands complete.
- Debug mode sends each final command that the local simulation executes successfully to the server one by one in execution order: this includes `say`/`tellraw`/`title`/`tag`/`data`/`scoreboard`/`gamerule` and other commands, commands inside functions, inner commands in `execute ... run` and `return run`, and the expanded result of macro functions after argument substitution; `execute`, `function` and `return` are only local scheduling containers and are not re-sent. Leaf commands under `execute ... run` are sent with their final context as `execute as <executor-UUID> [at <position-entity-UUID>] [positioned <final-coordinates>] run <leaf-command>`, once per entity branch that reaches `run`; commands inside functions and `if/unless function` conditions inherit the owning execute context. When starting the server, RedTrace still sends `tick freeze` followed by one `gamerule <rule> <value>` command for every rule in the current game context (58 rules in 26.3), and only enters `RUNNING` after these startup commands finish; simulated commands are then written in order, while locally failed or condition-false commands are not sent (`tellraw` is the exception: it is sent before local simulation, and a local parse or simulation failure after a successful send is still reported as a command error). Added `MinecraftServerCommandConsole.send(String)`, `MinecraftServerLifecycle.setReadyCommands(List<String>)` and `DebugSession.Builder.serverCommandMirror(...)`; a mirroring failure is reported as a command error. When earlier mirror commands exist, `execute` waits for their feedback to go quiet to avoid output cross-talk.
- Added a server entity snapshot at debug startup: after the server is ready, RedTrace runs `execute as @e run data get entity @s`, parses each returned entity NBT into an `NbtCompound`, and replaces the game-context `entities`; the debug session starts only after the snapshot is written. Debug-tree entity nodes prefer the canonical UUID, then the `id` type name, then the list index; added `MinecraftServerLifecycle.setReadyOutputListener(Consumer<MinecraftServerCommandOutput>)` for the ready-batch output. Because `world` is removed before launch, the snapshot only contains entities loaded by the server when the query runs; the server's `/data get entity` output has no `id` field, and player types are completed by the follow-up UUID query.
- Verified against the official Minecraft 26.3 server and removed `max_minecart_speed`, which is no longer in the command gamerule registry: the `GameRules` default table, debug tree and both READMEs now list 58 rules; all 58 rules were verified to be accepted by the 26.3 server.
- Added a Minecraft server console command interface: `MinecraftServerProcess` (and `MinecraftServerLifecycle`) now implement `MinecraftServerCommandConsole`, allowing serial console commands such as `tick freeze` and returning `MinecraftServerCommandOutput` (`command`, `lines`, `timedOut`, `text()`, `hasOutput()`). It collects `System chat:` text feedback, supports the default 5-second timeout or a custom timeout, and does not include the structured command result integer.
- Added an Emacs setting “Skip unparsable lines” (`skip_unparsable_lines` in `RedTrace.ini`, off by default): when enabled, normal simulation and debugging skip unparsable physical lines, preserve original line numbers and continue with the remaining lines, making incremental command support easier to debug. Commands that parse successfully but fail at execution are still reported as errors. The README also documents the architecture premise: all pure-data components (`storage`, `scoreboard`, etc.) and client-only output components (`say`, `tellraw`, `title`, etc.) are simulated by RedTrace, while entities, blocks and other real-world state are simulated by the real Minecraft server.
- Strengthened automatic Java detection for the Minecraft server: besides `JAVA_HOME` / `PATH`, RedTrace now scans `JDK_HOME` / `JRE_HOME`, Windows registry entries for JavaSoft/Adoptium/Microsoft/Azul/BellSoft and others, Mojang launcher `runtime` directories, common JDK vendor folders, and user-level locations such as `.jdks`, `.gradle/jdks`, SDKMAN and Scoop. It filters for Java 25+ using each JDK’s `release` file (falling back to `java -version`) and no longer caches an empty result.
- Fixed test environment dependencies exposed by CI: CLI help tests now pin Chinese through a temporary `RedTrace.ini` and an isolated config directory, and report-window tests locate the chat row by content, so they no longer depend on the system language or Windows temp-path wrapping.
- Hardened CI and release quality gates: `build.yml` runs the `ciTest` regression suite, adds a Windows regression job, and cancels superseded builds per ref. `release.yml` only reuses a successful branch-push build for the same commit and no longer falls back to compiling in the release job; before publishing, `.github/scripts/check_release.py` verifies the tag, `build.gradle.kts` / `BatchMain.VERSION`, both changelog sections, and the two JAR filenames. Added weekly Dependabot checks for Gradle and GitHub Actions dependencies.
- Restored a “完整更新日志 / Full Changelog” link at the end of GitHub Release summaries, pointing to the adjacent-version GitHub compare page (e.g. `v1.2.1...v1.2.2`). The release script infers the previous version from changelog heading order; the summary body still avoids commit/file lists.
- Starting a debug run now automatically starts the Minecraft 26.3 server when the verified server, accepted EULA and Java 25 are available. The mode-line `▣` changes from yellow (starting) to green (running) and is always kept at the far right, even in narrow window splits. Debug completion, cancellation, restart, leaving debug mode or quitting sends `stop` (falling back to forced termination on timeout), then recursively deletes runtime files such as `world`, `logs`, `libraries` and `versions`, preserving `server.jar`, `eula.txt`, `server.properties` and the `server.jar.sha1` verification marker. Before each launch, `mc_server_ip` and `mc_server_port` are written into `server-ip` / `server-port` in `server.properties`, `online-mode=false`, `white-list=false` and `enforce-whitelist=false` are forced, and other properties, comments and order are kept; after the server is ready, `tick freeze` is executed automatically. If the server cannot start (missing prerequisites or process creation failure), the debug run is blocked and the reason is reported.

### v1.2.2

- Localized the mode line badges `-- NORMAL --` / `-- DEBUG --` / `-- DIRED --`: their text now comes from the language files (Chinese displays `-- 普通模式 --` / `-- 调试模式 --` / `-- 目录模式 --`), and badge colors are selected from buffer type and debug state rather than comparing English badge strings.
- Fixed the leftmost terminal column shifting/going black when opening settings in legacy Windows conhost: ambiguous-width characters such as the `←` back arrow can render 2 columns wide in conhost/CJK fonts while JLine counts them as 1, making rows overflow by one column and triggering terminal wrapping. Built-in menu decorations now use ASCII-safe glyphs (`< Back`, `...`, `|`, `Up/Down`) with matching localization updates.
- Added `Settings... → Minecraft server...` to the start menu: IP, port, Java 25 path (auto-detected when empty), unauthenticated HTTP/SOCKS5 download proxy, explicit EULA acceptance/decline (`minecraft-server/26.3/eula.txt`), and a background download of the official Mojang Minecraft 26.3 server with size and SHA-1 verification and partial-file cleanup on failure. Settings persist in `RedTrace.ini`; launching or connecting to the server is not implemented yet.
- Implemented Emacs `M-x` command input in the bottom minibuffer: enter a command name and press Enter; `Tab` completion (unique match, common prefix, paginated candidates), `C-p`/`C-n` command history, and empty input repeats the last command. Added a command registry covering file, character/line/word movement, region/clipboard, window, game-context and RedTrace debugging commands.
- Split GitHub Actions workflows to avoid duplicate builds: `build.yml` builds and uploads both artifacts only for branch pushes, pull requests and manual dispatches; tag pushes are handled by `release.yml`, which waits for and downloads the successful branch-build artifacts for that commit, falling back to one release-only build only when no reusable build exists. Release summaries and both JAR assets are unchanged.

### v1.2.1

- On first launch with no `language=` in `RedTrace.ini`, detect the system locale automatically: `zh*` selects `zh_cn`, `en*` selects `en_us`, and other languages fall back to `zh_cn`, writing the detected value to the initial config. Once the user saves a choice through “Settings”→“Language”, that configuration wins on subsequent launches and is no longer overridden by the system locale.
- Added “Settings...” → “Language” to the start menu: the language page offers `简体中文` / `English` with the current language marked and a Back item. Confirming immediately retranslates and rebuilds the menus, writes `language=` back to `RedTrace.ini` while preserving other config lines, and reports a save failure if switching fails. Settings and language pages reuse the `ChoiceMenu` character-button menu.
- Added reusable character-button menu `ChoiceMenu` (one centered column, cyclic Up/Down or `C-p`/`C-n` selection, reverse-video selection with a `>` marker, `Enter` confirmation and automatic scrolling for long lists). The no-file startup page is now `*RedTrace Menu*`, with the character-art RedTrace logo from `title.txt` above the version and buttons on tall terminals (falling back to a text title when space is short); buttons are open file... / new empty scratch buffer / quit RedTrace. The earlier `title.txt` welcome component remains but is no longer the startup page.

### v1.2.0-alpha

- GitHub Release bodies now come from a user-facing update summary generated from the changelog: the exact `README.md` `### vX.Y.Z` section becomes the Chinese summary, the matching `README_EN.md` section is folded under `English summary`, and `generate_release_notes` is disabled so the Release no longer contains only `Full Changelog` or a file/commit list. If the tag's changelog section is missing, the release job fails instead of publishing an empty summary.
- Added Emacs `goto-line`: `M-g g` (also `M-g M-g`) opens the "Goto line" minibuffer; Enter moves point to the start of the requested 1-based line and scrolls it into view. Empty input defaults to the current line, invalid/non-positive input keeps the position and reports an error, out-of-range input clamps to the last buffer line, and `C-g`/`Esc` cancels; works in source and read-only output buffers.
- Fixed hash-prefixed hidden fake-player names such as `#leafdecay_hook` being rejected by the lexer: added a `HASH_HOLDER` token to `name`, enabling holders in all existing `scoreboard players` subcommands as well as `execute if/unless score` and `execute store result/success score`, while line-start `#` comments keep priority.
- Fixed `M-w` only updating the editor's internal clipboard without changing the system clipboard: the system clipboard bridge now retains the AWT owner, retries when busy and confirms by reading back; when AWT is unavailable it falls back to Windows PowerShell `Set-Clipboard` (UTF-8) or `pbcopy`/`wl-copy`/`xclip`/`xsel`. If every backend fails the command explicitly warns that only the internal clipboard contains the text; `C-y` with an empty kill ring also reads the system clipboard, including native fallback.
- Fixed stale external `language/*.json` files missing newly added keys (such as `Mark set`) falling back to English: startup/language switching now merges new bundled keys into existing external files (preserving existing custom translations and never overwriting user values), and fallback prefers the current bundled language, so older installations show the localized `已设置标记`.
- The GitHub Actions `Build JAR` workflow now builds on every `push` (no longer limited to `v*` tags) and still uploads the CLI all-in-one JAR and API JAR artifacts; the release job still runs only for `v*` tag pushes and uploads the same `release/*.jar` assets to the GitHub Release.
- Normalized localization keys to English source keys: converted 13 Chinese keys used by debug summaries (e.g. `返回完成（无返回值）`, `条件不成立，未执行`) to their English keys and updated every call site; both language files now share the same key set, and the Chinese phrase mixed into the English `Save failed: %s` value was corrected.
- Added Emacs-style mark/clipboard commands: `C-SPC` sets mark, `C-x h` marks the whole buffer, `M-w` copies the region, `C-w` kills an editable region and `C-y` yanks multi-line text. Copy from read-only output buffers yields logical plain text rather than terminal ANSI content and best-effort mirrors the system clipboard; the actual selected region is highlighted with a dark slate background (multi-line, soft-wrapped continuation rows and read-only output included while preserving syntax foreground colors), `[MARK]` appears in the mode line and `C-g` cancels it.
- Refined score-holder semantics: plural `<targets>` on `set`/`add`/`remove`/`reset` accepts multiple selector targets and `*` (all tracked holders), while singular `<target>` commands `get`/`operation` accept exactly one holder and reject `*`.
- `scoreboard players set <targets> <objective> <score>`: selectors may match multiple entities and set every selected target, dotted objective names and 32-bit score validation are supported, and dedicated highlighting colors target/objective/score so `run` inside an objective name is not misclassified.
- Fixed `scoreboard objectives add vmr.run dummy` highlighting treating `run` as an execute subcommand keyword: `scoreboard objectives add` now has dedicated highlighting with a sky-blue `<objective>`, peach `<criteria>` and JSON-colored optional `<displayName>`.
- Completed `scoreboard objectives add <objective> <criteria> [<displayName>]`: objective names accept `-+._A-Za-z0-9`, simple/statistics/team criteria are validated, and an optional text-component display name is parsed and persisted; non-dummy and team criteria behavior is not simulated yet.
- Added `/tag <targets> add|remove|list [<name>]`: directly edits the current game context entities' NBT `Tags` list, supporting multiple targets, duplicate-free add, the 1024-tag per-entity limit, removing empty `Tags` fields and listing tags; changes are visible to selectors, context saves and the debug tree.

### v1.1.2

- Entity type tag references inside selectors (`type=#namespace:path` / `type=!#namespace:path`) are now underlined bright-cyan hyperlinks: `C-c g` opens `data/<namespace>/tags/entity_type/<path>.json`, with hover preview, Find file history and per-file cursor restoration.
- Syntax highlighting now covers `execute as/at/positioned/entity` keywords and whole `@e[...]` target-selector tokens in teal (including `type=!#...`, `tag=!...` and `nbt=!{...}`; `#` inside selectors is no longer treated as a comment or truncates highlighting).
- Each file now remembers its own cursor and scroll position across hyperlink jumps, Find file opens and window-buffer replacement (line, character offset, topLine, leftColumn, goalColumn); new files still start at their default position.
- Find file path history no longer contains consecutive duplicates: normalized-equal paths are stored once (new submissions move to the front), and `C-p`/`C-n` skip entries identical to the current draft or currently displayed item.
- Function hyperlinks support hover code previews: after about 650ms on a resolvable link, a character-bordered popup below the current line shows target `mcfunction`/tag JSON content. It grows naturally up to the whole terminal boundary and can use all remaining rows below the current line; it hides on cursor leave, key press, mode change or insufficient space and never modifies buffers or window layout.
- Hover preview content now uses syntax highlighting: full mcfunction colors for function targets and key/string/number/boolean/null colors for tag JSON, preserving the popup background across ANSI resets.
- The function hyperlink shortcut changed from `M-.` to `C-c g` (`Ctrl-C`, then lowercase `g`) because terminals could not reliably deliver the `Esc` prefix; `M-.` no longer triggers jumps.
- Data-pack JSON tag files under `data/<namespace>/tags/...` get JSON syntax highlighting (keys, strings, numbers, booleans/null, comments) with unchanged layout, cursor and scrolling.
- Added target selectors over `GameContext.entities`: `@e/@a/@p/@r/@s` plus `distance`, `x/y/z`, `dx/dy/dz`, `type`, `nbt`, `limit`, `sort`; `tag`/`tag=!` matches entity `Tags`, and `type=#/!#entity_type` recursively loads entity type tags from the data pack; `team`, `scores` and similar arguments report a clear not-implemented error.
- `tellraw`, `title` and `scoreboard players` now resolve target selectors; entity scoreboard holders use their UUID (or `@e[list-index]` when `UUID` is absent).
- `execute` now uses a two-phase breadth-first plan: evaluate conditions/selectors and record `store` operations for every `as/at` branch first, run each context's command, then apply stores. Regression tests verify that one branch's `run` cannot affect another branch's conditions and that a `run` write to a store target is overwritten by the final stored result.
- `execute` now supports `as <selector>`, `at <selector>`, `positioned <x> <y> <z>` and `if/unless entity <selector>`. The top-level default executor is the first player in the entity list; each `execute as/at` target branch consumes the `max_command_forks` budget.

### v1.1.1

- Added the pure-data entity list `entities` (`List<NbtCompound>`, following Minecraft entity NBT format) to `GameContext`: deep copies, `withEntities`, context JSON `entities` SNBT array save/load, and a `Game context → Entities` debug-tree branch showing each entity's field hierarchy. No entity behavior or entity commands are implemented yet.
- Tightened comment syntax: only a `#` that is the first character of a line starts a comment. Hashes after leading whitespace or elsewhere are no longer comments; highlighting was updated accordingly.
- Added the `/gamerule <rule> [<value>]` command: queries/sets Bool/Int game rules in the current context, strictly validates unknown rules, types and 32-bit integer ranges, returns result 1 on success and prints value feedback. Changes immediately affect later commands, the debug tree and context saves.
- Function hyperlinks: jumpable names/tags are shown in underlined bright cyan; `M-.` (Emacs' standard go-to-definition key) on a name opens the resolved `.mcfunction` (or tag JSON) using the inferred data-pack root. Source and target paths are added to Find file history for `C-x C-f` `C-p`/`C-n` navigation.
- `C-x C-f` now prefills the current file's full path (or the working directory for scratch) and supports shell-like `C-p`/`C-n` navigation through this session's path history (up to 100 entries, preserving the current draft).
- `max_command_forks` is currently modeled only for multi-target function-tag calls: each target function consumes one command context and exceeding the rule throws `SimulationLimitException`. Entity-context forks such as `execute as/at` are not implemented and error messages state that scope.
- Implemented `max_command_sequence_length` only for function execution chains: main and nested functions abort when their cumulative executed command count reaches the rule value (default 65536, capped by `SimulationOptions.maxCommands`). Error messages explicitly state the function-only scope; command-block chains and the other 57 rules remain unimplemented.
- Debug tree root changed to `Game context`, with fixed `Storage`, `Scoreboard` and `Game Rules` branches. The rules branch lists all 58 names and current values; storage mutation highlighting paths now live under Game context → Storage.
- Added the Minecraft: Java Edition 26.3 game-rules defaults table (58 rules) and current values to `GameContext`, with category/type/default queries and context JSON persistence. Only `max_command_sequence_length` was later wired to function execution chains; the remaining rules are an unimplemented data table annotated entry-by-entry in source.
- Added the `GameContext` record combining storage, scoreboard and simulation time. Supports JSON context save/load, shared normal/debug editor context and saving intermediate paused-debug state; added `C-c C-l` load, `C-c C-w` save and minibuffer path completion.

### v1.1.0

- Editor UI localization: added `RedTrace.ini` (`language=zh_cn` by default) and a sibling `language/` loader, bundling and auto-extracting `zh_cn.json` / `en_us.json`. Console help, mode line, prefix hints and common UI messages support Chinese and English; adding a language requires only a JSON file and an ini change.
- Output timestamp badges are now colored by log severity: blue background for info, yellow for warnings and red for errors. Chat/title events/data/trace lines are info; `[中止]`/cancellations and `[警告]` are warnings; `[错误]`/diagnostics/execution failures are errors.

### v1.0.2

- Expanded `tellraw` / text component support: `text`, `translate`/`translatable` (`with`, `fallback`), `score`, `selector`, `keybind`, `nbt` (storage, `interpret`, `separator`), `storage` components, and recursive `extra`/`children` children. Component `color` (named/`#RRGGBB`) and `bold`/`italic`/`underlined`/`strikethrough`/`obfuscated` styles inherit and render as ANSI styles; chat output is shown directly without the `[聊天]` prefix.
- Updated `say` to use the Java Edition default sender format `[Unknow] message` (fixed `Unknow` placeholder without a command-source model). The message supports Java Edition `§` formatting codes but does not parse JSON text components.
- Added Java Edition `title` commands (`title`, `subtitle`, `actionbar`, `times`, `clear`, `reset`) with text-component and `§` styling. Events render on a dark purple background with a bold yellow `[事件]` marker and include title type, target, fade-in/stay/fade-out and total duration metadata.
- Added an injectable log-style timestamp `[0:0:0#0] ` before every simulation output record, colored by severity: blue background for info, yellow for warnings and red for errors. The default clock is fixed at tick 0; `SimulationClock` / `MinecraftContext.clock(...)` is the extension point for future per-tick delayed output.
- Added Minecraft: Java Edition `§` formatting codes (colors, RGB, bold, italic, underline, strikethrough, obfuscated and reset). Java semantics are followed: color codes clear previously active formatting, so bold red requires `§c§l`. Chat output renders ANSI styles in the batch CLI and the editor's right-hand output window; Bedrock-only codes are not treated as formatting codes.
- Prominently noted Minecraft: Java Edition 26.3 as the simulation target in both READMEs.
## Contributing

RedTrace is still evolving; many command edge cases and debugging interactions are refined through real-world usage. If you hit an exception, find behavior that differs from expectations, or have an idea for the editor experience, please open an Issue to discuss it. If you would like to improve something yourself, pull requests are very welcome.

To make reports easy to reproduce, include a minimal `.mcfunction`, any required initial storage values, the actual output and the expected output. For UI, key-binding or debugging-flow changes, describe the steps and the use case. Small behavior fixes and new command support are both valuable.

## Differences and limitations

- Only `storage` is modeled. There are no worlds, blocks, entities, players, coordinates, selectors, `block`/`entity` NBT sources, tags-on-entities, bossbars, schedules or `tick`/`load` scheduling. Randomness is a deterministic simulation with a fixed world seed, not bit-identical Minecraft randomness.
- Function tags and `execute if/unless predicate <namespace:path>` predicates are read (`data/<namespace>/predicate/<path>.json`, with legacy `predicates/`, `condition` or `type` fields and nested predicates); loot-table and advancement JSON resources are not. Inline SNBT predicates remain a RedTrace extension. `function ... with entity` reads macro arguments from an entity NBT path; `function ... with block` remains unsupported.
- `say` and `tellraw` only produce visible plain text; selectors, colors, hover/click events and real receivers are not modeled.
- `compute`, inline predicates and some `data modify ... insert` index details are RedTrace-defined semantics; see the tests when exact parity matters.
- Functions are parsed on each call (macros after expansion). There is no Java hot reload, concurrent scheduling or generic world persistence. A failing ordinary command does not roll back earlier data changes.
- Parsing is always strict as a whole: an unparsable command line in the main function reports a syntax error and aborts the run; a called function or macro-expanded function containing an unparsable command is not recognized or executed at all, and its calling line reports an error while the caller continues. Invalid entry-tag targets are reported and skipped. Commands that parse but fail at execution are still reported as ordinary errors.
- This is an interpreter, not a Minecraft server. Matching command text for one Minecraft version does not guarantee every vanilla edge case.
- In debug mode, `if/unless function` chains still use a conservative pre-line confirmation path rather than pausing individually at each `if function`.

## AI-assisted development

AI-assisted tools were used during code implementation, troubleshooting, tests and documentation. Their output was reviewed, verified and curated by the maintainer before being included. Feature decisions, final code and releases remain the maintainer's responsibility.

## License

This project is licensed under the [MIT License](LICENSE), copyright (c) 2026 BXWBB. You may use, modify and distribute it, including commercially, provided the copyright and license notices are retained.
