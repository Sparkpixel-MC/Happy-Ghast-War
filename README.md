# Happy Ghast War

A Paper 1.21.11 mini-game plugin built around the "Happy Ghast War" rules: protect your team's ghast, gather resources, upgrade your gear, and be the last team standing as the border keeps shrinking.
It uses **AdvancedSlimePaper (ASP)** for world management and supports multiple concurrent arenas on one server, optional dedicated waiting worlds, and TAB scoreboard integration.

> The rules in [GAME_RULES.md](GAME_RULES.md) are the single source of truth. Version `3.0.0` includes a lifecycle refactor and the gameplay systems implemented from the rule document:
> the code has been compiled and unit-tested locally (development aid only), but **no runtime behavior has been verified on a real server yet**.
> Do not use it on a production server until it has passed in-game verification.
> Before going live, run every check in [docs/05-verification.md](docs/05-verification.md) and paste the real output back.
> Items that still need your confirmation are listed in the "Items needing confirmation" section of [docs/SUMMARY.md](docs/SUMMARY.md).

## ✨ Features

- 🐸 Ghast protection gameplay: each team has one ghast; losing all ghasts eliminates the team
- 🗺️ Border shrinks in 6 stages (12 minutes by default, 200 → 50 blocks); out-of-bounds damage increases each stage, with a warning broadcast before each shrink
- 🧱 Read-only template world lifecycle: in-game changes are never written back to the `.slime` template, and all entities created by the game are swept when a world closes
- 🛒 Core shop: gear, materials, upgrade templates, and unique items (rule §7 price table; prices and per-team purchase limits are configurable by admins)
- 🔨 Forge: apply upgrade templates to gear and enhance it tier by tier (separate routes for armor / melee / bow / crossbow / pickaxe / mace, rules §8–§9)
- 🐎 Ghast harness: at most 2 per team, boosts movement speed, and higher tiers regenerate health (rule §10)
- 📦 Three crate tiers (normal / rare / center) plus a per-team shared key; 3 template shards craft a random basic template (rules §7.2–§7.3)
- 🪂 Unique items: catapult, rapid crossbow, teleport hook, heavy crossbow; each player can carry at most 1 at a time (rule §11)
- 💀 Rule-based death drops: half of resources and shards drop, bound gear is kept, and unique items drop (rule §13)
- 👥 Party system (a party joins the same waiting room together and is never split)
- 🏆 One match statistics record per game (always written to JSONL, optional JDBC)
- 🖥️ HUD: global timer, next border shrink countdown, team name/survival state, and victory text (built-in BossBar + action bar, or Custom Nameplates)
- 🎬 Match replay: every match is recorded automatically; admins can replay it in an idle arena (custom compact file format)
- 📊 Match statistics: each match is written to PostgreSQL, and players' lifetime totals are synced across game servers through Redis
- 🩺 In-plugin self-checks: `/hgw doctor`, `/hgw selftest …`, runnable from the console and logged

## 🚀 Quick Start

### 1. Build

JDK 21 is required. Use the Gradle Wrapper bundled in the repository (no separate Gradle / Maven installation needed):

```bash
./gradlew build          # Windows: gradlew.bat build
```

Output: `build/libs/HappyGhastWar-<version>.jar`; unit test report: `build/reports/tests/test/index.html`.

### 2. Prepare the Server

- Paper **1.21.11** (using the AdvancedSlimePaper server jar is recommended; it is a Paper fork)
- AdvancedSlimePaper API (provided by the server; the plugin disables itself if it is missing)
- TAB (optional), Custom Nameplates (optional, for the Nameplates HUD backend)
- PostgreSQL JDBC driver (only when `stats.jdbc.enabled=true`): place the driver jar in the server root directory
- Redis (only when `stats.redis.enabled=true`; used to sync lifetime player stats across game servers; the plugin implements the Redis protocol itself, so no extra driver is needed)

### 3. Prepare the Map Template

Arena worlds come from Slime templates. The template directory defaults to `<server root>/slime_worlds/` (`config.yml` → `slime-worlds-folder`).

1. Import the map as `slime_worlds/<world-name>.slime` using AdvancedSlimePaper's built-in commands;
2. Run `/gw admin create <world-name> <display-name>` to register the arena (this opens the world asynchronously);
3. Complete the locations with `/gw admin setwait / setcenter / setradius / setspawn <team> / setghastspawn <team>`;
4. After building, register crates with `/gw admin addchest [normal|rare|center]` (look at the chest), then run `/gw admin enable`.

> **About polluted templates**: older versions saved live worlds back into the template, so existing `.slime` files may still contain leftover ghasts, furnaces, airdrop chests, or even blocks.
> The new version sweeps leftover **entities** when loading a world, but **blocks and container contents** cannot be restored automatically—please re-import a clean map. See [docs/01-audit.md](docs/01-audit.md) for details.

### 4. Two Waiting Modes

| Mode | Config | Description |
|---|---|---|
| legacy (default) | `waiting.enabled: false` | Wait points are inside each arena world; keeps the old behavior |
| Waiting worlds | `waiting.enabled: true` | Players first enter dedicated `waiting_room_01/02/03` rooms (24 players each); existing rooms are filled first, and a new room opens only when all are full |

All waiting rooms are instances of the same map: import the waiting map as `slime_worlds/waiting_room.slime` (or set your template name in `waiting.clone-source`).
This mode has not yet been verified on a real server, so it is disabled by default; set `waiting.enabled` to `true` after verifying it on a test server.

## 🛠️ Commands

Main command `/hgw` (aliases `/gw`, `/ghastwar`).

| Command | Permission | Description |
|---|---|---|
| `/hgw join [arena]` | `gw.join` (everyone by default) | Join a game / waiting room; selects automatically when no arena is given |
| `/hgw leave` | `gw.leave` | Leave the waiting room or current game |
| `/hgw gui` | `gw.gui` | Open the arena selector menu |
| `/hgw status` | `gw.status` | Show current arena statuses |
| `/hgw stats [player]` | `gw.stats` | In-game: current match stats; outside a game: server-wide lifetime stats (requires Redis stats sync) |
| `/hgw shop` | `gw.shop` (everyone by default) | Open the core shop; read-only preview when outside a game or during waiting |
| `/hgw rules` | `gw.rules` (everyone by default) | Browse the rule summary page by page |
| `/hgw admin …` | `gw.admin.*` (OP by default) | Arena setup and management: create / setwait / setcenter / setspawn / setghastspawn / setradius / settargetradius / setghastamount / addchest [normal\|rare\|center] / removechest / addzone / removezone / enable / disable / resetgame / endgame [team] / reload / backup / freeze [on\|off] / rollback / settemplateprice / setuplimit / replay |
| `/hgw debug info [arena]`, `/hgw debug start` | `gw.debug.*` | Debug: print internal state / skip the wait |
| `/hgw doctor` | `gw.admin.doctor` | **Runtime health check (read-only)**: leftover entities, read-only protection, task/HUD/scoreboard leaks, stats and proxy status |
| `/hgw selftest <world \| schedule --simulate \| stats --dry-run \| hud <player> \| rules>` | `gw.admin.selftest` | **In-plugin self-tests**, printing `[HGW-SELFTEST] PASS/FAIL` lines; `rules` checks static consistency of the shop / forge routes / resource table / crates / drops / language packs / arena config |

From the console you can run `doctor`, `selftest` (except hud), `rules`, `debug info`, and the `admin` subcommands reload / endgame / resetgame / enable / disable / backup / freeze / rollback / settemplateprice / setuplimit.
`/gw admin replay` is run by a player: with no arguments it lists recorded matches, `/gw admin replay <game-id>` replays one in an idle arena, and `/gw admin replay stop` exits.
`/hgw admin backup <arena>` is the **only** operation that writes template files at runtime (its meaning is "publish the current world as a template"; the arena must be disabled and empty).

Party command `/party` (alias `/p`): create / invite / accept / decline / leave / kick / transfer / disband / info / chat.

## 🔁 World Lifecycle (Core Change in 3.0)

- **Read-only templates**: templates are always read in read-only mode, so ASP auto-save and shutdown-save never write them back; block, chest, and entity changes in live worlds are discarded on close.
- **Close = sweep + no save**: before closing a world, remove all owned entities and transient entities (arrows, fireballs, dropped items, etc.), then call `unloadWorld(name, false)`.
- **Sanitizing sweep on load**: when a world opens, leftover ghasts/furnaces/interactions/nameplates from older templates are removed.
- **Task scopes**: all per-match tasks are registered in a single `TaskScope` and cancelled together when the match ends, so nothing leaks across matches.
- **Generation checks on delayed callbacks**: if a world was closed or reopened while an async read was in flight, the stale result is discarded.

## 📖 Documentation

| Document | Contents |
|---|---|
| [GAME_RULES.md](GAME_RULES.md) | Game rules (single source of truth) |
| [docs/01-audit.md](docs/01-audit.md) | Audit report: hidden issue list, module health, command system, Paper 1.21.11 compatibility checklist, rule traceability matrix |
| [docs/02-plan.md](docs/02-plan.md) | Refactor / rewrite and verification plan |
| [docs/03-implementation-plan.md](docs/03-implementation-plan.md) | Phased implementation plan, file list, and unplanned change log |
| [docs/04-key-code.md](docs/04-key-code.md) | Key code notes (lifecycle, sweeping, task scopes, scheduling, verdicts, HUD, stats) |
| [docs/05-verification.md](docs/05-verification.md) | Runtime verification package: commands and expected assertions (no results recorded) |
| [docs/06-gradle.md](docs/06-gradle.md) | Gradle migration notes |
| [docs/SUMMARY.md](docs/SUMMARY.md) | Summary of this work and items awaiting confirmation |
| [docs/sql/create_stats_table.sql](docs/sql/create_stats_table.sql) | Match statistics table creation script |

## 📦 Project Structure

```
Happy-Ghast-War/
├── src/main/java/top/sparkpixel/hgw/
│   ├── lifecycle/      # World lifecycle: TaskScope, EntityTags, WorldLifecycleService
│   ├── game/core/      # Pure logic: GameClock, ShrinkPlan, WinResolver
│   ├── game/rule/      # Pure logic: rule values and checks (currency, prices, upgrade tables, shop, crates, drops, building)
│   ├── schedule/       # Joining and waiting rooms: JoinService, WaitingRoomManager, WaitingRoomAllocator
│   ├── arena/          # Arena and match state machine
│   ├── hud/            # HUD model, rendering, and Custom Nameplates bridge
│   ├── stats/          # Match statistics pipeline (JSONL + optional JDBC + optional Redis cross-server sync)
│   ├── game/replay/    # Match replay: recording, file format, playback
│   ├── diagnostics/    # Doctor / SelfTests
│   ├── game/{shop,forge,chest,prop,economy,item,systems,result}/  # Bukkit adapters for the rule systems (shop, forge, harness, crates, unique items, economy, building, results)
│   └── …               # commands, events, ghast, scoreboard, tab, util
├── src/test/java/      # Pure-logic unit tests (no Bukkit runtime required)
├── src/main/resources/ # config.yml, plugin.yml, languages/, maps/example.yml
├── docs/               # Audit, plan, and verification documents
├── build.gradle.kts    # Gradle build script (Kotlin DSL)
└── gradlew(.bat)       # Gradle Wrapper
```

## 🔧 Tech Stack

- **Server**: Paper 1.21.11 (AdvancedSlimePaper server)
- **APIs**: AdvancedSlimePaper API 4.1.0, TAB-API 6.1.2, Custom Nameplates 3.0.33 (all `compileOnly`, provided by the server)
- **Build tool**: Gradle (Kotlin DSL) + Gradle Wrapper
- **Testing**: JUnit 5
- **Java version**: 21

## 🎯 Gameplay

1. **Waiting phase**: players join; once the minimum player count is reached, the countdown starts
2. **Development phase**: gather resources, buy gear and upgrade templates in the core shop, apply templates at the forge; the border does not shrink yet
3. **Battle phase**: fight other teams and protect your own ghast
4. **Shrinking phase**: the border shrinks in 6 stages; players outside keep taking damage
5. **Endgame phase**: after shrinking finishes, all ghasts start taking damage until only one team remains

## 🤝 Contributing

Issues and pull requests are welcome! When reporting an issue, please include the output of `/hgw doctor` and the relevant `/hgw selftest` runs.

## 📄 License

This project is for learning and research purposes only.

## 🔗 Related Links

- [PaperMC](https://papermc.io/)
- [AdvancedSlimePaper](https://github.com/InfernalSuite/AdvancedSlimePaper)

---

**Version**: 3.0.0 (runtime behavior is pending in-game verification; see [docs/05-verification.md](docs/05-verification.md))
