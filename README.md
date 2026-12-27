# VystormPortals

Private portal previews, linked travel and saved multi-stop trips for Bukkit servers. Manual portals can be public, private, trusted-player-only or paused for maintenance. Existing Nether/End portal previews, entity transfer, menus and access checks remain available.

## Random teleport through a hole in the ground (1.35.0)

- `/rtp [class]` (also `/vportal rtp`, and the **Random** tab of the homes and warps menu) looks for a safe place at a random distance, then a gate forms in the floor about 10 blocks in front of you: a dark frame lying on the ground and, inside it, a small model of the destination's surface built from its real blocks, with a red post on the landing spot. You see where you will land before you step onto it.
- Distance classes in `config.yml` (`random-teleport.classes`): shipped are `near` (300 to 1000 blocks), `medium` (1000 to 5000) and `far` (5000 to 20000). The place always lies between `min` and `max`, measured from the player or from the spawn (`from`), inside the world border. A class can send players into another world (`world`), have its own cooldown, need a permission (`permission`) and charge portal energy (`energy`).
- Safe landing: no water, lava, fire, cactus, magma, leaves or powder snow; in the Nether the place is searched below the bedrock roof. When no safe place is found within `attempts` tries, nothing is charged and no cooldown starts.
- Others with `vystormportals.rtp` may follow through the same gate (`take-others-along`). The trip is one-way unless `return: true`.
- The model uses block displays: no collision, never saved with the world, removed when the gate closes. Size and look: `preview.hole-size`, `preview.area`, `preview.relief`, `preview.frame-block`, `preview.marker`.
- Switch: `random-teleport.enabled`. `/rtp` is left alone when another plugin already has it (`random-teleport.short-commands`); `/vportal rtp` always works. Permission `vystormportals.rtp` (everyone).

## More destinations, entry commands and riders (1.33.0)

- **More destinations:** in the portal menu (Settings → More destinations) a linked portal gets up to 16 more destinations. Each passage picks one the player may use and that is open now, at random or in turn (switch per portal). Switch: `more-destinations.enabled`.
- **Entry commands:** players with `vystormportals.commands` (op) add commands in the portal menu (Settings → Entry commands) that run when somebody comes through: console commands run as the server console, player commands as the player with his own permissions. `{player}`, `{uuid}`, `{portal}`, `{destination}`, `{world}`, `{x}`, `{y}`, `{z}` are filled in. Switch: `entry-commands.enabled`.
- **Riders:** a boat, minecart, horse or pig a player rides goes through a portal with everybody on it, when every player on it may use the portal. Switch: `entity-travel.riders`.
- For the console and scripts: `/vportal extras NAME [dest add|remove PORTAL | mode random|rotate | cmd add console|player COMMAND | cmd remove NUMBER | cmd clear]` (hidden from help, permission `vystormportals.commands`). Everything is kept in `portal-extras.yml`; renaming or deleting a portal updates it.

## Nether portal size (1.30.0)

Light a Nether portal with a 4 by 5 opening and the plugin prepares a 4 by 5 opening facing the same way on the other side. This works up to the vanilla limit of 21 by 21 inside the frame. If a portal already links to yours, the plugin uses it as it stands. If a new frame needs more room, the plugin looks nearby within the server's portal creation radius. If the larger frame cannot fit, the plugin tries a 2 by 3 opening with the same block checks.

## Dark portal views (1.28.1)

What a player sees through a portal is made of client-only blocks copied from the other side, 10 blocks deep (14 without the shell) and 8 to each side. The copied space is fixed per portal, so the view does not jump while the player moves: shown blocks keep their block, new ones are added at the edges and blocks are only taken back once they are clearly out of sight. With `views.shell` (on by default) the copied space is closed for that player where it ends: a wall behind it and walls beside it, so the world behind the portal never shows through. Air of the other side stays air; the real world is never changed. The block is `views.shell-block` (default `BLACK_CONCRETE`). It applies to manual, door, flat and travel gate portals and to the Nether, End and gateway views.

## Flat portals (1.28.0)

Portals can lie in a floor or a ceiling. A flat portal is a closed hole of 2 to 8 by 2 to 8 blocks in one layer (all four sides solid, corners free; a floor hole has a solid bottom and open space above it and its rim, so a room never counts; a ceiling hole has open space below):

- **Light it:** build a flat ring of obsidian on the ground or into a ceiling and right-click its inside with flint and steel (permission `vystormportals.flat`, at most `flat-portals.max-per-player` each, default 4). No fire is placed; the portal is named `flat-1`, `flat-2` and so on. A second frame lit by the same player within ten minutes is linked with the first, so two frames anywhere (also in the Nether) form a pair.
- **Or create it:** `/vportal create NAME` while you look down at the bottom of the hole makes a floor portal, while you look up into it a ceiling portal. Without a closed hole in view the command makes an upright portal as before.
- **Look:** a swirling purple Nether portal surface lies at three quarters of the hole's height, seen from above and below (block displays: no collision, never saved with the world, not breakable, untouched by block updates). From above you see the other side through it (client-only blocks like every portal view).
- **Use:** fall into a floor portal, jump or fly up into a ceiling portal. You come out beside a floor portal (on the middle of one side, facing away), below a ceiling portal on the first floor within 8 blocks, or at the foot of an upright portal; your falling speed is dropped and you take no fall damage. Flat portals always travel at once (nobody can wait inside a hole). Items, mobs and vehicles of public portals travel too and lie still where they arrive.
- Flat portals link with upright and door portals like any portal (`/vportal link`, the menu); styles, opening hours, trust and pause apply. Like a Nether portal, a flat portal goes out when a frame block is broken or a cell of the hole is filled (by hand, an explosion, a piston, fire, anything), and putting the block back does not light it again: use flint and steel on the frame again and it keeps its name and link. Water and lava do not flow into a lit flat portal. A door portal goes out the same way when its door is broken; mark the new door with `/vportal door` to light it again. Switch: `flat-portals.enabled`.

## Door portals (1.28.0)

`/vportal door [NAME]` while you look at a door (wooden, iron, copper; both halves of a double door count; no trapdoors or fence gates), or the "Link door" button of the portal menu, makes it a portal; the next door you mark within ten minutes is linked with it. While a linked door is open, everybody who may use the portal and walks through it comes out of the other door, walking forward. A closed door is an ordinary door, and players who may not use the portal just walk through. With `doors.view` the open doorway shows the other side (client-only blocks behind the door; the door itself and the wall stay real). Needs `vystormportals.create`. Switch: `doors.enabled`.

## Spawn (1.28.0)

`/spawn` opens a travel gate to the spawn (like `/warp`: cooldown, and with portal energy on the energy of a warp; it does not need `travel-gates.enabled`), `/setspawn` sets the spawn where you stand. Both also as `/vportal spawn` and `/vportal setspawn`, and as buttons in the "Homes and warps" menu. Until `/setspawn` is used, `/spawn` leads to the world's own spawn point. If another plugin already has `/spawn` or `/setspawn`, Portals leaves that command alone and says so in the console; `/vportal spawn` always works.

| Setting | Default | Meaning |
| --- | --- | --- |
| `spawn.enabled` | true | The spawn part |
| `spawn.scope` | server | `server`: one spawn; `world`: one per world, `/spawn` leads to the spawn of the world you are in |
| `spawn.short-commands` | true | Register `/spawn` and `/setspawn` (restart) |
| `spawn.use-gate` | true | false: travel at once, without a gate (cooldown and energy stay) |
| `spawn.energy` | true | The spawn gate costs portal energy like a warp |
| `spawn.take-others-along` | true | Others with `vystormportals.spawn` may use your spawn gate |
| `spawn.on-first-join` | false | New players start at the spawn |
| `spawn.on-join` | false | Every join goes to the spawn |
| `spawn.on-respawn` | false | Players without a bed or anchor respawn at the spawn |

Permissions: `vystormportals.spawn` (everyone), `vystormportals.spawn.set` (op). The spawn points are stored in `spawn.yml`. `/setspawn first` sets a separate first-join spawn (`/setspawn first clear` removes it): with `spawn.on-first-join` on, new players start there, else at the spawn. Every arrival is exact (position, yaw and pitch as saved, also on carpets, slabs and paths); only a really unsafe spot is refused or, when built over, raised up to three blocks with a message.

Travel gates can also look like a door: `travel-gates.look: door` (default `portal`) shows a door (`travel-gates.door-block`, default dark oak) in the wall or standing free, which swings open when you come within 3.5 blocks.

## Travel preferences

- Use `/vportal menu defaulthome NAME` to choose where `/home` takes you. Without a choice, a home named `home` takes priority. If several other homes exist, the command lists them.
- Use `/vportal menu effects particles off` or `/vportal menu effects sound off` to mute ambient portal and travel-gate effects for yourself. Use `on` to restore them.
- Admins can choose a source and destination from loaded worlds with `/vportal menu worlds`. Setup offers existing-destination previews and a spawn-only preset. List world names in `native-delay-worlds` to retain their native Nether delay. The separate `native-instant-travel` switch inherits `instant-travel` until explicitly set.
- Set `entity-travel.private-hunters` to false to stop pursuing mobs from following through private routes. Set `travel-gates.bring-from-home` to false to keep entities already at home from taking the return gate. Both retain their released behaviour by default.
- Opening hours accept 24-hour times such as `18:30`. To keep the nearby schedule countdown visible, enable `opening-hours.continuous-countdown`.
- After a HuskHomes import, `huskhomes-import.txt` in the plugin data folder lists original names, world names, assigned keys and skipped entries.

## Gate upgrades, return gates and floor gates (1.29.0)

- **Forming time:** a gate takes 5 seconds to form (its outline grows, the action bar counts down); then you can walk in.
- **Walk back:** every gate has a second gate at the destination, behind the spot where you arrive. Turn round and walk into it to go back while the gate is open. Opening a new gate closes your old one, so a home never has more than one open gate. `travel-gates.return: false` makes gates one-way again.
- **Floor gates:** look down (55 degrees or more) while you open a gate and it lies in the floor ahead; step onto it to travel. `travel-gates.floor-gates`.
- **Mobs and animals:** mobs, animals, items, projectiles and empty vehicles that get into an open gate come out at its other end, also at home gates. Mobs that hunt you when you walk in follow you through and keep hunting you on the other side (on Paper and its forks they walk to the gate; on Spigot a hunter within 12 blocks follows after the time it would need to walk there). Animals you hold on a lead arrive with you, also through your own portals. A mob that fights somebody right in front of a gate stays. `travel-gates.entities`.
- **Upgrades:** players improve their own gates for experience levels in the "Homes and warps" menu or with `/vportal upgrades [size|build-time|open-time]` (permission `vystormportals.upgrades`, everyone): the size (1×2, 2×2, 2×3, 3×3 for 10, 20 and 30 levels), the forming time (5, 4, 3, 2, 1 seconds for 5, 10, 15 and 20 levels) and how long a gate stays open (+5, +10, +20 seconds for 5, 10 and 20 levels). Every value and price is a list under `travel-gates.upgrades`; players in creative mode pay nothing. Levels are kept in `upgrades.yml`; `travel-gates.upgrades.enabled: false` gives everybody the first values and keeps the levels. A gate without room for its size forms door-sized; with `look: door` a gate is always a 1×2 door.
- Hunting mobs also follow you through your own portals, even private ones (only the hunters of the player who went through); other mobs still pass public portals only.

## Home and warp gates (1.21.0)

`/home [NAME]` and `/warp NAME` open a door-sized (1×2) portal in the wall in front of you, or free standing when there is no wall, that shows the destination. Walk into it within 10 seconds to travel (1.29.0: after it has formed, and you can walk back through the gate at the destination while it is open). Home gates are only for you, warp gates take friends along. `/sethome`, `/delhome`, `/setwarp` and `/delwarp` (admins) manage the places; `/homes` and `/warps` open the "Homes and warps" menu (also in the portal menu and in `/vmenu`), where a click opens the gate and homes and warps are set or deleted without typing (with `menu.enabled: false` they print the list in chat). Every command also works as `/vportal home` and so on. Optional portal energy (`travel-gates.energy.enabled`) recharges over time, and longer trips or trips into another world cost more. Settings are under `travel-gates`. Permissions are `vystormportals.home`, `vystormportals.warp`, `vystormportals.warp.manage`, `vystormportals.homes.N`, `vystormportals.energy.bypass` and `vystormportals.upgrades`.

## Portal designer (1.18.0)

In the portal menu → Style, owners pick frame particles, an ambient sound and an arrival effect for each portal, with a private preview. Styles live in `styles.yml`.

## Multi-stop trips (1.15.0)

```text
/vportal trip save sightseeing town museum harbor
/vportal trip list
/vportal trip show sightseeing
/vportal trip start sightseeing
/vportal trip confirm
/vportal trip cancel
/vportal trip delete sightseeing
```

Trips are private to their creator and contain 2–8 distinct existing manual portals. `start` shows the route, with full stop details for short trips. `show` lists coordinates and warmups for every stop. Confirm within 30 seconds while standing within four blocks of the first portal. At a reached stop, use `/vportal trip pause` to explore. Return to the arrival point and use `/vportal trip resume` within the original three-minute journey limit. Otherwise remain still between stops: after the first warmup, travel proceeds in order with a three-second viewing pause plus each portal's warmup. `/vportal trip cancel`, movement, disconnect, death or an external teleport ends the session.

These are explicit temporary direct legs between accessible portals; they do not rewrite permanent portal links. Every stop must remain present, open and accessible. Changing any saved portal definition invalidates a pending/active route. Vehicles and passengers cannot enter a trip. Each arrival requires a loaded destination chunk and safe standing room. Cancelled teleports stop immediately; missing chunks time out after 15 seconds beyond the leg's departure deadline, and the entire trip is bounded to three minutes. A failed trip leaves the player at the last reached location, without retrying cancelled travel.

`vystormportals.use` grants trip commands and existing portal access rules still apply. Plans persist atomically in `trips.yml` (16 per player, 256 total); runtime travel/confirmation never resumes automatically after a restart. At most 16 trips run simultaneously. Chunk requests use the existing bounded destination ticket service; routes never generate terrain as a side effect.

## Installation and existing features

Install Vystorm Core **0.91.0+**, then the VystormPortals release JAR in `plugins/` and restart. Java 21 bytecode is used; run the Java version required by your Minecraft server. Tested on Paper and Purpur 26.2, Paper 1.20.6 and Spigot 26.2. It also runs on Folia; there the previews through vanilla Nether, End and gateway portals are off (vanilla travel through them works as usual).

## Area flags

With Vystorm Core 0.74.0 or newer and Vystorm Protect, open **Plugins** in Protect's area menu to allow or deny each feature. Existing server switches and portal permissions still apply.

| Flag | What a denial prevents |
| --- | --- |
| `portals-use` | Players travelling from a manual portal in the area, including departures on multi-stop trips. |
| `portals-create` | Creating a manual portal in the area or linking one there, including automatic pairing. Both ends of a new link are checked. |
| `entity-travel` | Items, mobs, projectiles and vehicles travelling from a manual portal in the area. |
| `travel-gates` | Players teleporting through a home, warp or spawn gate whose base is in the area. |
| `teleport-commands` | Players starting /home, /warp or /spawn while standing in the area, including menu actions and /vportal equivalents. |

## Feature switches (1.24.0)

Every feature has its own on/off switch in `config.yml`, listed with a one-line description in all seven languages in `/vadmin features`. A change applies at once: the plugin now has a reload hook, and the portal views and gates read their switches every tick and close when one is off. Only `travel-gates.short-commands` and `tutorial.enabled` need a restart. Core adds new switches to an existing `config.yml` with their comments; a missing switch counts as on.

- New in 1.24.0: `manual-portals.enabled` (master switch for your own portals: views, travel, entity travel, styles, the `/vportal` portal commands and the portal menu), `trips.enabled`, `designer.enabled` (particles, ambient sound, arrival effect and the Style page), `maintenance.enabled` (`/vportal pause` and `resume`; off ignores the pause flags), `travel-gates.homes.enabled`, `travel-gates.warps.enabled`, `import.enabled` (HuskHomes), `use-world-links`, `tutorial.enabled`.
- `nether-portals.match-size` (1.30.0) is on by default. Turn it off in `/vadmin features` to prepare new counterparts at vanilla size. With `nether-portals.prepare-counterpart` off, Minecraft creates the destination on travel.
- New in 1.26.0: `rankings.enabled` (the rankings `portals:travels` and `portals:built` and the trip counting for them, see below).
- Already there: `end-portals.enabled`, `nether-portals.enabled`, `entity-travel.enabled`, `menu.enabled`, `trust.enabled`, `opening-hours.enabled`, `travel-gates.enabled`, `travel-gates.energy.enabled`, and the declared `instant-travel`, `end-portals.gateways`, `end-portals.return-view`, `entity-travel.objects|projectiles|mobs|vehicles`, `trust.player-menu`, `travel-gates.short-commands`, `travel-gates.warps.take-others-along`.
- Older keys that now also show in `/vadmin features`: `nether-portals.prepare-counterpart`, `end-portals.prepare-arrival-platform`, `end-portals.generate-destination-chunks`, `travel-gates.warps.permission-per-warp`.

### The parts and their switches (1.28.0)

Each part can be switched off on its own; a switched-off part answers "This feature is switched off on this server.", leaves tab completion, help and the menus, does no work and keeps its saved data. A server that only wants `/spawn` switches everything else off.

| Part | Switch | Needs |
| --- | --- | --- |
| Own portals (`/vportal create`, views, travel) | `manual-portals.enabled` | |
| Flat portals | `flat-portals.enabled` | own portals |
| Door portals | `doors.enabled` (view: `doors.view`) | own portals |
| Entity travel | `entity-travel.enabled` (+ objects, projectiles, mobs, vehicles) | own portals |
| Portal menu | `menu.enabled` | own portals |
| Trusted players | `trust.enabled`, `trust.player-menu` | own portals |
| Multi-stop trips | `trips.enabled` | own portals |
| Portal designer (styles) | `designer.enabled` | own portals |
| Maintenance (pause) | `maintenance.enabled` | |
| Opening hours | `opening-hours.enabled` | |
| Home and warp gates | `travel-gates.enabled`, `travel-gates.homes.enabled`, `travel-gates.warps.enabled` | |
| Portal energy | `travel-gates.energy.enabled` (off by default) | |
| Gate upgrades | `travel-gates.upgrades.enabled` | home and warp gates or spawn |
| Return gates, floor gates, mobs through gates | `travel-gates.return`, `travel-gates.floor-gates`, `travel-gates.entities` | home and warp gates or spawn |
| Spawn | `spawn.enabled` | |
| Nether and End portal views | `nether-portals.enabled`, `end-portals.enabled`, `end-portals.gateways` | |
| Instant travel | `instant-travel` | |
| HuskHomes import | `import.enabled` | |
| Rankings | `rankings.enabled` | |
| Tutorial | `tutorial.enabled` (restart) | |

A command of a switched-off feature answers "This feature is switched off on this server."; it disappears from tab completion and help at once (also `/home` and `/warp` with their switch) and comes back when the switch is on again. Saved portals, trips, styles, hours, homes, warps and energy stay.

## Placeholders (1.24.0)

With Vystorm Core 0.65.0 the plugin registers the namespace `portals`: `energy`, `energy_max`, `energy_percent`, `energy_full_in`, `energy_enabled`, `homes_count`, `homes_max`, `warps_count`, `portals_owned`, `portals_total`, `portal_open` (with a portal name as argument). Each works as `%vystorm_portals_<key>%` (also through PlaceholderAPI) and as `{portals:<key>}` in Vystorm texts; `/vadmin placeholders portals` lists them. Examples: `%vystorm_portals_energy%` and `%vystorm_portals_portal_open_market%`. A value of a switched-off feature is empty. `portals_total` also answers off the server thread; the others answer on the server thread.

## Rankings (1.26.0)

With Vystorm Core 0.67.0 or newer the plugin offers two rankings that Vystorm Boards 1.21.0 or newer can show on a board and that every text with Vystorm placeholders can use. Both list offline players too. No portal name, place or destination is shown.

| Source id | Counts | Needs |
| --- | --- | --- |
| `portals:travels` | Trips through manual portals and travel gates (homes and warps). Counting starts with 1.26.0. | `rankings.enabled` |
| `portals:built` | Manual portals the player owns, private ones included; the same number as `%vystorm_portals_portals_owned%`. Complete from the first start. | `manual-portals.enabled` |

Trips and the players' last known names are kept in `plugins/VystormPortals/players.yml`, written at most once a minute and when the server stops; older versions of the plugin ignore the file. An owner who has not joined since 1.26.0 is named once at start from the server's player cache.

Placeholders (`<key>` is `travels` or `built`, `<n>` is 1 to 100): `%vystorm_portals_top_<key>_<n>_name%`, `%vystorm_portals_top_<key>_<n>_value%`, `%vystorm_portals_top_<key>_<n>_raw%`, `%vystorm_portals_top_<key>_<n>_uuid%`, and for the viewer `%vystorm_portals_rank_<key>%` and `%vystorm_portals_value_<key>%`. Short form in Vystorm texts: `{portals:top_travels:1:name}`, `{portals:rank_built}`. A board in Vystorm Boards:

```yaml
elements:
  - {type: text, text: "<gold>Most portal trips", x: 16, y: 12, size: 22}
  - {type: top, source: "portals:travels", x: 16, y: 48, rows: 10}
```

`rankings.enabled: false` removes both rankings as soon as the settings are reloaded and stops counting; the counts already kept stay. `/vadmin placeholders rankings portals` lists them. On a Core older than 0.67.0 the plugin runs as before and offers no rankings; it still needs Vystorm Core 0.66.0 or newer.

Use `/vportal help` for portal creation, linking, trust, preview, menu and maintenance commands. Settings live in `config.yml`; portal definitions in `portals.yml`. Localized text is supplied in English, German, French, Spanish, Italian, Brazilian Portuguese, Russian, Simplified Chinese, Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. Core provides language selection, command aliases and safe fallback dialogs.

## Build

Use JDK 25 and Gradle 9.4.1: `./gradlew -PcoreJar=/path/to/Core.jar build`. The build includes source compilation against Paper 1.20.6, current tests and the older-API runtime test task. Native preview adapters are isolated and fail locally on unknown signatures; vanilla travel remains available.

License and attribution files in this repository remain applicable. This is a Java server plugin; portal previews are private visual projections backed by Core.

## License

Copyright (c) 2026 Esoren / Vystorm

Versions after 1.22.0 are licensed under the GNU General Public License v3.0 (GPL-3.0), see [LICENSE](LICENSE).
Version 1.22.0 and earlier were released under the MIT License ([LICENSE-MIT-until-1.22.0.txt](LICENSE-MIT-until-1.22.0.txt)) and stay available under those terms.

## Support

Questions, bug reports and update news: [Vystorm Discord](https://discord.gg/U9DK6Huv7z)
