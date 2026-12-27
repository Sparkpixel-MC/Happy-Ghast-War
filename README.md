# Happy Ghast War

A Paper 1.21.11 mini-game plugin: each team protects its Ghast, mines wood / coal / iron, buys gear and upgrade templates, and fights while the border closes in. Built on AdvancedSlimePaper (ASP) template worlds; supports multiple arenas, optional waiting worlds, party queues, BossBar HUD, replays and match statistics.

> **Current status**: compiled and unit-tested locally only — runtime behavior still needs in-game verification on a test server before production use.

## Requirements

- Paper **1.21.11** server (AdvancedSlimePaper server jar recommended, since arena worlds are Slime templates)
- Java **21**
- Optional: TAB (tab list / scoreboard), Custom Nameplates (HUD backend)
- PostgreSQL / Redis are **not required**; if enabled, the PostgreSQL JDBC driver is already bundled in the plugin jar and Redis uses the plugin's built-in client

## Build

```bash
./gradlew build          # Windows: gradlew.bat build
```

The plugin jar is written to `build/libs/HappyGhastWar-<version>.jar`.

## Deployment Guide

### 1. Install the plugin

1. Put `HappyGhastWar-<version>.jar` into the server's `plugins/` folder.
2. Start the server once, then stop it. This generates `plugins/HappyGhastWar/` with `config.yml`, `languages/` and `arenas/`.
3. Make sure the `slime_worlds/` folder exists in the server root (ASP template directory; change `slime-worlds-folder` in `config.yml` if needed).

### 2. Prepare the map template

Arena worlds are loaded from Slime templates, never saved back.

1. Import your map as `slime_worlds/<world-name>.slime` (for example `test.slime`). Use lowercase letters, digits, `_`, `-`, `.` or `/` for world names.
2. Start the server and join as an OP.
3. Run `/gw admin create <world-name> <display-name>`. The world opens and you are teleported into it in creative mode.

### 3. Configure the arena

Set the locations while standing at the target spot in the arena world:

```
/gw admin setwait                     # waiting point (legacy waiting mode)
/gw admin setcenter                   # border / airdrop / shrink center
/gw admin setradius <blocks>          # initial border radius
/gw admin settargetradius <blocks>    # final border radius
/gw admin setspawn <TEAM>             # team spawn point, e.g. RED / BLUE
/gw admin setghastspawn <TEAM>        # team Ghast spawn point
/gw admin setghastamount <amount>     # Ghasts per team
```

Look at a chest and run `/gw admin addchest <type>` to register it:

- `normal` / `rare` / `center` — supply crates (refilled on a timer; `center` is the richest)
- `team` — shared team chest (stores/retrieves items shared by the whole team)
- no argument uses `crates.default-tier`

Use `/gw admin removechest` while looking at a registered chest to remove it.
Other setup commands: `/gw admin addzone` / `removezone` for neutral resource zones, `/gw admin setlobby` for the lobby point.

### 4. Edit or update an existing arena

- To rebuild the map in-game: `/gw admin edit <world-name>` (auto-disables the arena, opens the world in creative mode, gives build access).
- When finished: `/gw admin endedit <world-name>` — publishes the current world as the new `.slime` template and re-enables the arena.
- To change `arenas/<world-name>.yml` by hand: edit the file, then run `/gw admin reloadarena <world-name>` (or `reloadarena` with no argument for all arenas).
- `/gw admin backup <world-name>` publishes the current world as the template (arena must be disabled and empty).

### 5. Enable the arena

```
/gw admin enable
/gw admin reload        # reload plugin config / language / HUD / rules after config.yml edits
```

Enable the arena once at least two teams' spawn points, Ghast spawn points, center and waiting point are set. The arena is then joinable.

### 6. Test a match

1. Need at least `join.min-players` players (default 4) to start the countdown.
2. Players run `/gw join` (or `/gw gui`).
3. In game: right-click your Ghast or a furnace to open the core shop; right-click a Smithing Table to open the forge.
4. Admin helpers:
   - `/gw admin spectate [arena]` — invisible spectator with scoreboard/HUD (`/gw leave` to exit)
   - `/gw admin endgame [arena] [team]`, `/gw admin resetgame <arena>`, `/gw admin freeze [on|off] <arena>`
   - `/gw admin replay` — list/play recorded matches
5. Run `/gw doctor` and `/gw selftest rules` to verify the setup.

### 7. Optional: waiting worlds

Default mode (`waiting.enabled: false`) keeps the waiting point inside each arena map. To use dedicated waiting rooms:

1. Import the waiting room map as `slime_worlds/waiting_room.slime`.
2. Set `waiting.enabled: true` in `config.yml` (rooms, capacity, countdown and unload delay are configurable there).
3. `/gw admin reload`.

### 8. Optional: statistics storage

Match results are always written locally to `plugins/HappyGhastWar/stats/games-yyyy-MM.jsonl`.

- **PostgreSQL**: set `stats.jdbc.enabled: true`, fill in `url` / `user` / `password` in `config.yml`. The PostgreSQL driver is bundled; leave `driver` empty for `jdbc:postgresql://...` URLs. The table is auto-created by default.
- **Redis** (cross-server lifetime stats): set `stats.redis.enabled: true` and fill in host / port / password. No extra driver is needed (built-in RESP client).

## Configuration Files

| Path | Purpose |
|---|---|
| `plugins/HappyGhastWar/config.yml` | Economies, shop prices, crate settings, rules, HUD, waiting worlds, stats, replay |
| `plugins/HappyGhastWar/languages/*.yml` | Messages (7 languages included; update existing server copies after upgrading) |
| `plugins/HappyGhastWar/arenas/<world>.yml` | Per-arena points, timers, teams, chests, zones |
| `plugins/HappyGhastWar/stats/` | Match JSONL records and pending retry queue |
| `plugins/HappyGhastWar/replays/` | Recorded match replays |

## Commands

Main command `/hgw` (aliases `/gw`, `/ghastwar`).

Player commands:

| Command | Description |
|---|---|
| `/gw join [arena]` | Join a game / waiting room |
| `/gw leave` | Leave the waiting room or current match |
| `/gw gui` | Arena selector menu |
| `/gw shop` | Open the core shop (preview outside a match) |
| `/gw rules` | View the rule summary |
| `/gw status` | Show arena statuses |
| `/gw stats [player]` | Match / lifetime statistics |
| `/party` (`/p`) | Party: create / invite / accept / decline / leave / kick / transfer / disband / info / chat |

Admin commands (`gw.admin.*`, OP by default):

```
/gw admin create <world> <display>
/gw admin edit <world> | endedit [world]
/gw admin setwait | setcenter | setradius n | settargetradius n
/gw admin setspawn <team> | setghastspawn <team> | setghastamount n
/gw admin addchest [normal|rare|center|team] | removechest
/gw admin addzone | removezone | setlobby
/gw admin enable | disable | reload | reloadarena [world]
/gw admin spectate [world]
/gw admin endgame [world] [team] | resetgame [world] | freeze [on|off] [world]
/gw admin backup <world> | rollback | upgradeghastarmor
/gw admin settemplateprice <template> <price> | setuplimit <template> <n>
/gw admin replay [game-id | stop]
```

Diagnostics: `/gw doctor`, `/gw selftest rules|world|schedule --simulate|stats --dry-run|hud <player>`.

## Gameplay Overview

1. **Waiting**: players join until the minimum count is reached and the countdown starts.
2. **Development**: mine resources, trade in the core shop, apply templates at the forge; border holds.
3. **Battle**: fight other teams and protect your Ghast.
4. **Shrinking**: border shrinks in 6 stages; outside damage increases each stage.
5. **Endgame**: after shrinking finishes, all Ghasts take damage until one team remains.

Core economy uses **wood / coal / iron**; emeralds and diamonds are used for higher-tier templates and unique items, and drop from refreshing supply crates.

## FAQ

- **Server rejects the plugin on startup**: check that the server is Paper 1.21.11 with AdvancedSlimePaper support and Java 21.
- **`/gw admin create` says template not found**: verify `slime_worlds/<world-name>.slime` exists and the name matches exactly.
- **Old Ghasts/displays appear in the map**: the loader sweeps tagged and leftover plugin entities on load; if the `.slime` template was polluted by an older version, re-import a clean map or run `/gw admin edit` → `/gw admin endedit`.
- **Shop prices do not match what I expect**: price strings use currency codes: `W`=wood, `C`=coal, `I`=iron ingot, `E`=emerald, `D`=diamond, `HC`=heavy core, `WC`=wind charge, `TS`=template shard, `NA`=netherite ingot. Override in `config.yml` → `shop.prices` / `shop.template-prices` and run `/gw admin reload`.
- **Statistics database cannot connect**: confirm the `stats.jdbc.url` starts with `jdbc:postgresql://`, the database exists, and `stats.jdbc.enabled: true`.

## License

For learning and research purposes only.
