## 1.37.0 — 2026-12-27

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.

## 1.36.0 — 2026-12-26

- Needs Vystorm Core 0.91.0 or newer.
- YAML error handling now comes from Vystorm Core: a config.yml with a typo is still left as it is, the start still uses config.last-good.yml and a reload keeps the settings in use. Data files with a typo (styles, hours, homes and warps, spawns, energy, upgrades) are still copied aside before anything is written again.

## 1.35.1 — 2026-12-26

- Less work per player move: turning the head no longer runs the portal checks, and a step only looks at the portals near the player instead of every portal on the server. Servers with many portals and players save the most.
- The random teleport forgets cooldowns that have run out, so its memory no longer grows with every player who ever used `/rtp`.
- Water and lava stopped by a lit flat portal, and explosions putting out flat portals, now run in Vystorm Core's shared event order like the other block checks, so other Vystorm plugins see the stopped flow as stopped. Nothing changes in play.
- Waiting times in messages and in the `energy_full_in` placeholder ("2m 5s") are now shown in the player's language.

## 1.35.0 — 2026-12-23

- New: random teleport. `/rtp [class]` (also `/vportal rtp` and a new "Random" tab in the homes and warps menu) finds a safe place at a random distance and opens a gate in the floor about 10 blocks ahead of you. Instead of a window, the gate shows a small model of the destination's surface inside a frame on the ground, with a red post where you will land. Step onto it to travel.
- Three distance classes ship in `config.yml`: near (300–1000 blocks), medium (1000–5000) and far (5000–20000). Each class sets its distance, whether it is measured from the player or the spawn, an optional target world, its own cooldown, an optional permission and whether it uses portal energy. The place always lies within the distance range and inside the world border.
- The search skips water, lava, fire, cactus, magma, leaves and powder snow, and searches below the roof in the Nether. If no safe place turns up, you are told so and nothing is charged.
- Friends with the `vystormportals.rtp` permission can follow you through the same gate. The trip is one-way by default (`random-teleport.return`).
- `/rtp` is not taken over when another plugin already has it; `/vportal rtp` always works. Turn the whole feature off with `random-teleport.enabled: false`.

## 1.34.0 — 2026-12-20

- Simpler portal menu (`/vportal menu`). The "Portals (1/1)" line under the title is gone; with more than one page it now reads "Page 2 of 3". The main buttons come first: "New portal" (was "Create a portal here"), "Link door" and "Homes & warps", then the page arrows and Close.
- New "Nearby" button under the portal list: it lists the nearest portals you may use in your world with their distance, like `/vportal nearby`. Trips follows, and "Back to /vmenu" is now the quieter button at the end.
- Portal details: the tab with rename, trusted players and delete is now called "Manage" (it had the same name as the "Settings" list above it), the style tab is just "Style" and "Opening hours" became "Hours" so the tabs fit. The opening time fields are named "Opens" and "Closes"; the time zone moved into their tooltip instead of being cut off.
- The portal access menu for another player also drops its page line when there is only one page.
- Homes & warps menu (`/homes`, `/warps`): the tab shows the list with its count ("Homes 1/3", "Warps 4") and the list no longer repeats it as a heading; the Spawn tab has no extra "Spawn" heading and its main button is "Go to spawn"; "Gate upgrades" is now the short tab "Upgrades" with "Your levels: 7" above the offers. The fields are "New home" and "New warp". The name filter only shows when the list has more than one page. In the footer the Homes/Warps switch and the page arrows come first, "Portals" is the quiet way back next to Close. The chest version of the menu drops "(1/1)" from its title when there is only one page. Fixed: with the spawn gate switched on, the screen version of this menu could not be drawn (two parts had the same id).

## 1.33.1 — 2026-12-17

- Everything is on by default again (with Vystorm Core 0.85.0 or newer): a new install starts with all features on, exactly as shipped, and there is no "click to set it up" line any more. Switch off what you do not want in `/vadmin features VystormPortals` or in the setup wizard (`/vadmin setup VystormPortals`), which is now optional. Noisy chat messages are off by default. A server that installed this plugin with Core 0.84.0 and never changed it gets its features switched on once when Core 0.85.0 starts; anything you chose yourself stays as it is.
- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Apart from the points above, commands, permissions, configs and saved data stay the same.
- Requires Vystorm Core 0.88.0 or newer.

## 1.33.0 — 2026-12-16

- A portal with more destinations says so while you stand at its view: "Leads to one of 3 places, picked at random (or in turn). The view shows NAME." in the action bar when the view opens and every three seconds, so the view of the link is not mistaken for the only destination.
- Runs on Folia. Portals, portal views, travel gates, homes, warps, trips and entities going through portals all work there. Off on Folia: the previews through vanilla Nether, End and gateway portals (travelling through those portals works as usual), and `spawn.on-respawn` when the spawn lies in another region.
- Needs Vystorm Core 0.88.0.
- More destinations (`more-destinations.enabled`, on): in the portal menu a linked portal can get up to 16 more destinations besides its link. Each passage picks one that the player may use and that is open, at random or in turn (set per portal).
- Entry commands (`entry-commands.enabled`, on): commands that run when somebody comes through a portal, set in the portal menu by holders of `vystormportals.commands` (op). `console:` lines run as the console, `player:` lines as the player with his own permissions; `{player}`, `{portal}`, `{destination}`, `{world}`, `{x}`, `{y}` and `{z}` are filled in.
- Riders (`entity-travel.riders`, on): a ridden boat, minecart, horse or pig goes through a portal together with everybody on it.

## 1.32.1 — 2026-12-12

- Choosing your default home and switching portal particles or sounds on or off now answers in your own language instead of a short English line.
- Clearer Italian, Brazilian Portuguese and Russian texts for losing access to a portal.

## 1.32.0 — 2026-12-09

- New installs start with all gameplay features off. They switch on when you run the setup wizard: Vystorm Core shows admins a "Click to set it up" line when they join, or type `/vadmin setup VystormPortals` (from the console `/vadmin setup VystormPortals all`). Existing servers keep their current settings.
- The setup was skipped on every start because of a wrong setting name and an empty answer; it works again. Its Nether question now also covers portal warmups (both were one setting).
- Needs Vystorm Core 0.84.0.

## 1.31.2

- Requires Vystorm Core again (the no-Core Lite mode was removed).

## 1.31.1 — 2026-12-06

- Flat portal builders can manage their own frames.
- Flat and door portals go out like a Nether portal when their frame breaks, whether by hand, explosion, piston, fire or anything else. Putting the block back does not relight them. Light the frame again with flint and steel, or mark the door again, and the portal keeps its name and link. Water and lava no longer flow into a lit flat portal. Renaming a portal keeps its schedule, style and saved trip stops.
- A broken manual portal file leaves independent travel available. Startup can recover validated settings without replacing the damaged configuration.
- Gate upgrades, standing-room checks, private effects and energy messages now reflect the route the player can actually use. Players can choose a default home.
- Trips support sightseeing pauses and retrying confirmation. Long itineraries have shorter previews, and zero warmup takes effect immediately.
- Setup offers spawn-only travel, existing-destination previews and separate Nether and manual warmup settings. Admins can pair loaded worlds and enter opening hours as clock times.
- HuskHomes import keeps distinct normalized names and writes a per-destination report.

## 1.31.0 — 2026-12-03

- Open the Portals menu with `/vportal` or `/vportals`. The chat list is still available with `/vportal list`.
- Build a trip by choosing stops in order, preview its route, and start, confirm, cancel or delete it from the menu.
- Portal owners can choose upright dimensions, rename portals and revoke access for offline players. Portal access now lists every owned portal across pages. Disabled maintenance and opening-hours controls are hidden.
- Replacing portal links, deleting a portal and overwriting a home or warp now ask for confirmation. Chest menus also confirm the XP price of upgrades and changes to spawn points.
- `/homes` and `/warps` open the matching section, with a name filter and page buttons. Warp managers can complete every warp name with `/delwarp`. The Portals overview links back to `/vmenu`.
- Portals can now run standalone. In Lite mode, sneak and right-click a framed lodestone compass to travel to its lodestone. Install Core 0.66.0+ for the full portal plugin.

## 1.30.0 — 2026-12-02

- Lighting a large Nether portal now prepares a counterpart with the same opening and orientation. Existing portals keep their size. If there is no safe space nearby for the larger frame, the plugin tries a safe spot for the usual 2 by 3 opening.
- Turn off `nether-portals.match-size` in `/vadmin features` to use vanilla size for all new counterparts.

## 1.29.1 — 2026-12-02

- Return gates: only the player who opened a gate and those who came through it can walk back, so somebody standing at a warp or the spawn never ends up at another player's base. Both ends of a gate have the same size.
- Animals follow you through gates and portals like hunting mobs: an animal that follows the food in your hand (within 10 blocks) and your own wolves, cats and parrots that are not sitting come through after you, also through private portals, without turning on you.
- At warps and the spawn, mobs, animals and items that are standing there stay; only what came through goes back. Primed TNT and falling blocks never pass a gate, and the `entity-travel` switches (objects, projectiles, mobs, vehicles) now apply to gates too. A gate that carried something counts as used, so its energy is not given back. Gates close when a reload turns their switch off.
- Fixed black blocks beside portals: a portal view placed every block that was even partly seen through the opening, so beside a free-standing frame whole columns of the dark shell showed next to the portal. Now a block is only shown when everything of it outside the opening lies behind the frame, a wall or the rim. The black rim around a portal view only fills air; a real frame (obsidian, a wall) keeps its look.

## 1.29.0 — 2026-11-30

- Walk back: every home, warp and spawn gate now has a second gate at the destination, right behind the spot where you arrive. Turn round and walk into it to go back while the gate is open; a home gate no longer closes when you use it. Opening a new gate closes your old one, so one home never has more than one open gate. Coming back costs no portal energy. `travel-gates.return: false` makes gates one-way as before.
- Gates now take 5 seconds to form: the outline grows and the action bar counts down, then you can walk in. The gate stays open for `lifetime-seconds` after it has formed.
- Floor gates: look down while you type `/home`, `/warp` or `/spawn` and the gate lies in the floor in front of you; step onto it to travel. Switch `travel-gates.floor-gates`.
- Mobs and animals use gates: mobs, animals, items, arrows and empty minecarts or boats that get into an open gate come out at its other end, also at home gates (`travel-gates.entities`). A mob that hunts you when you walk in follows you through and keeps hunting you on the other side. On Paper and its forks it walks to the gate; on Spigot a hunter within 12 blocks follows after the time it would need to walk there. A mob that fights somebody right in front of a gate stays where it is.
- Hunting mobs also follow you through your own portals, private ones included (only the mobs that hunted the player who went through). Animals you hold on a lead now arrive with you through gates and portals; before, the lead broke. A leashed animal no longer travels through a portal on its own.
- Gate upgrades: players spend experience levels on bigger gates (1×2, 2×2, 2×3, 3×3), a shorter forming time (5 seconds down to 1) and a longer open time (up to 20 seconds more), in a new section of the "Homes and warps" menu, in a chest for servers without screens, or with `/vportal upgrades [size|build-time|open-time]`. Every step and price is a list under `travel-gates.upgrades` in config.yml; players in creative mode pay nothing. New permission `vystormportals.upgrades` (everyone), new file `upgrades.yml`, switch `travel-gates.upgrades.enabled`.
- Portal energy is now written to `energy.yml` every few seconds and when the server stops, instead of on every gate, so opening a gate no longer writes a file during the game tick.
- With Vystorm Core 0.74.0 or newer and Vystorm Protect, open **Plugins** in Protect's area menu to control manual portal travel, portal creation and linking, entity travel, travel gate entry, and where players can start /home, /warp or /spawn. Without these integrations, portals and commands work as before. Core 0.66.0 remains the minimum.
- Still runs with Vystorm Core 0.66.0 or newer.

## 1.28.2 — 2026-11-28

- Portal views no longer jump while you move. Before, the view was worked out again from your exact eye position on every step, so blocks along the edges of what you see through the opening switched between the other side, the dark wall and your own world, and the back wall moved forwards and back as the view got bigger or smaller. Now the space a portal shows is fixed for each portal: a block that is shown keeps its block while you walk, new blocks are only added at the edges, and blocks are only taken away once they are clearly out of sight. Turning your head changes nothing, and standing still sends nothing once the view is complete. The view now always shows 10 blocks of the other side with the dark wall behind them (14 blocks with `views.shell: false`); before it showed up to 15 when you stood further away and fewer when you came close.
- Blocks at the edge of the opening now show the other side instead of the dark wall, so the dark wall only appears where the copied space really ends.
- Still runs with Vystorm Core 0.66.0 or newer.

## 1.28.1 — 2026-11-28

- Portal views are closed in black now: what you see through a portal is copied from the other side up to 16 blocks deep, and where that copy ended your own world showed through behind it, beside it and along the edges of the opening. Now a client-only wall closes the copied space there (a back wall at the depth limit and walls along the edges of what you can see through the opening), so the view looks like a dark room into the other side. Air of the other side stays air; only the player who looks sees the wall, and nothing in the world changes. This works for manual, door, flat and travel gate portals and the Nether, End and gateway views. New settings `views.shell` (on) and `views.shell-block` (`BLACK_CONCRETE`, any full block). When you stand very close to a big portal the view is a little less deep, so that it stays within the 4096 blocks one view may have.
- Fixed: portals with an even width (2, 4, 6 or 8 blocks wide, `/vportal create NAME 2 3`) sat half a block beside their opening: the view showed your own world in a strip on one side and you came out half a block off centre. New portals sit on their opening, and portals saved by older versions are moved onto it once at the first start (one line in the console says how many).
- Known: with Vystorm AntiXray 0.2.0 the part of a portal view that lies below the ground around the portal (for example a cave or a lower floor on the other side) stays plain stone, because AntiXray hides those blocks from the player. This needs a fix in AntiXray.
- Still runs with Vystorm Core 0.66.0 or newer.

## 1.28.0 — 2026-11-27

This version also contains the unreleased 1.27.0 below.

- Flat portals: portals can now lie in a floor or a ceiling. Build a flat ring of obsidian (corners free, inside 2 to 8 by 2 to 8) and right-click its inside with flint and steel; a second frame lit within ten minutes is linked with the first, also between the Overworld and the Nether. Admins also make one with `/vportal create NAME` while looking down at the bottom of a closed hole (or up into one). The surface is a swirling Nether portal pane seen from above and below; from above you see the other side. Fall into a floor portal or jump up into a ceiling portal; you come out beside a floor portal facing away, below a ceiling portal or in front of an upright one, without fall damage and without falling back in. A floor hole needs a solid bottom and open space above it and its rim, so a small room never counts as a hole; marking a hole or a door where a protection plugin does not let you build is refused. Items, mobs and vehicles travel too. New permission `vystormportals.flat` (everyone, at most `flat-portals.max-per-player`, default 4), switch `flat-portals.enabled`.
- Door portals: `/vportal door [NAME]` while looking at a door, or the new "Link door" button of the portal menu, makes it a portal; the next door you mark within ten minutes is linked with it. Walk through an open linked door and come out of the other one; through the open doorway you see the other side (`doors.view`). A closed door is just a door. Switch `doors.enabled`.
- Spawn: `/spawn` opens a gate to the spawn, `/setspawn` sets it (`vystormportals.spawn.set`, op), also as `/vportal spawn`, `/vportal setspawn` and as buttons in the "Homes and warps" menu. One spawn for the server or one per world (`spawn.scope`); until `/setspawn` is used the world's own spawn point is used. Optional teleports on first join, every join and respawn without a bed are all off. If another plugin already has `/spawn`, Portals leaves it alone and names it in the console. Switch `spawn.enabled`.
- Precise places: `/spawn`, `/home`, `/warp` and the join and respawn teleports put you exactly on the saved spot, with the saved view direction. Fixed: homes, warps and spawns set on a carpet, slab, farmland, path, snow layer or fence, or at the edge of a block, were refused as "not safe"; now only a really unsafe spot (inside a block, in water, lava or fire, over magma, a campfire or cactus, or with nothing below) is refused, and a spot that has since been built over moves you up to three blocks higher and says so. Places saved without a view direction keep yours.
- First-join spawn: `/setspawn first` sets an own place where new players start (`/setspawn first clear` removes it), also as buttons next to "Set spawn" in the Homes and warps menu. With `spawn.on-first-join` on, new players go there, or to the spawn while none is set. One for the server or one per world, as the spawn. With `spawn.on-respawn` on, players respawn exactly on the spawn, without Minecraft's spawn radius.
- Travel gates can look like a door that swings open as you come close: `travel-gates.look: door`.
- Every part has its own switch now (table in the README); a server can run only the spawn.
- Fixed: portal views no longer copy ores and ancient debris that are buried in solid rock at the destination into your view (an x-ray client could read them there); such a block shows as the rock around it.
- Going back to 1.27.0 or older: flat and door portals would load as upright portals there; delete them first.
- Still runs with Vystorm Core 0.66.0 or newer.

## 1.27.0 — not released on its own, part of 1.28.0

- New menu "Homes and warps": plain `/homes` and `/warps` now open it, the portal menu has a button for it, and it is listed in Core's main menu `/vmenu`. It lists your homes and the warps you may use; a click opens the travel gate, exactly as `/home NAME` and `/warp NAME` do, with the same permissions, home limit, cooldown and portal energy. "Set home here" asks for a name, and every home can be deleted after a confirmation. Players with `vystormportals.warp.manage` also set and delete warps there.
- The menu works as a Vystorm Screen and as a chest menu (Spigot, Paper 1.20.6, screens off). In the chest, left-click opens the gate and a second right-click deletes; "Set home here" and "Set warp here" ask for the name in a text window.
- Every typed command keeps working as before: `/home NAME`, `/sethome NAME`, `/delhome NAME`, `/warp NAME`, `/setwarp NAME`, `/delwarp NAME` and the `/vportal` forms. With `menu.enabled: false`, `/homes` and `/warps` print the list in chat as before.
- Still runs with Vystorm Core 0.66.0 or newer.

## 1.26.0 — 2026-11-22

- Rankings for boards: with Vystorm Core 0.67.0 or newer and Vystorm Boards 1.21.0 or newer, a board can show the players with the most portal trips (`portals:travels`) and with the most portals built (`portals:built`), for example `{type: top, source: "portals:travels", rows: 10}` with a `text` element above it as the heading. Both list offline players too and never show a portal's name, place or destination.
- `portals:travels` counts trips through manual portals and travel gates (homes and warps). Counting starts with this update, so this ranking begins empty. Trips and the players' last known names are kept in the new file `players.yml`, written at most once a minute and when the server stops. Going back to 1.25.1 is fine: older versions ignore the file.
- `portals:built` counts the manual portals each player owns, private portals included. It is read from `portals.yml`, so it is complete from the first start.
- The same rankings work as placeholders in every text that shows Vystorm placeholders: `%vystorm_portals_top_travels_1_name%`, `%vystorm_portals_top_built_1_value%`, `%vystorm_portals_rank_travels%` and more, listed in the README. `/vadmin placeholders rankings portals` shows them with their names in seven languages.
- New switch `rankings.enabled`, on by default and listed in `/vadmin features` in seven languages. Off, both rankings are removed as soon as the settings are reloaded and no trips are counted; the counts already kept stay. With `manual-portals.enabled` off there is no `portals:built`.
- The plugin still runs with Vystorm Core 0.66.0 or newer. On a Core older than 0.67.0 it offers no rankings and everything else works as before.

## 1.25.1 — 2026-11-20

- With travel gate energy on (`travel-gates.energy.enabled`), `energy.yml` now keeps only players whose energy bar is not full. A player whose bar has filled up again is left out at the next save and starts full, as before, so nobody sees a different value.
- The file no longer grows with every player who ever opened a gate, so each `/home` or `/warp` gate writes a small file even on servers with thousands of past players.
- The file format stays the same: 1.25.0 reads the new file, and a player missing from it starts full there too.

## 1.25.0 — 2026-11-20

- Fixed: a `config.yml` with a YAML mistake no longer resets the settings when it is reloaded (for example from `/vadmin config`). The file is left as it is, the console names the line and column of the mistake, and the last working settings stay active (at start: the default settings).
- Fixed: `styles.yml`, `hours.yml`, `travel.yml` and `energy.yml` with a YAML mistake are copied to `<name>.broken-<date-time>` before the plugin writes the file again, so portal styles, opening hours, homes, warps and energy are never lost to a typo; the console names the line and column.
- `/vadmin features` names every switch of the plugin in seven languages ("Portal energy", "End gateway views") instead of the key path ("Travel gates › Energy").
- A command whose own switch is on but which needs another switch now names that switch: `/vportal menu`, `/vportal trip` and the Style page answer "This needs “Own portals” (manual-portals.enabled), which is switched off on this server.", and `/home`, `/warp`, `/homes`, `/warps` and `/vportal energy` name `travel-gates.enabled`.
- The portal menu shows a portal's settings as a list on Vystorm Screens: public access, pause, warmup, the three style choices and the opening hours each sit in one row with the full name on the left, the value on the right and a one-line description below. The trust page of the player menu does the same. Players with the client mod or the web page see the menu as before.
- README: the supported servers are written as tested: Paper and Purpur 26.2, Paper 1.20.6 and Spigot 26.2.
- Requires Vystorm Core 0.66.0 or newer. Update Core before you update this plugin.

## 1.24.0 — 2026-11-18

- Requires Vystorm Core 0.65.0. Update Core before you update this plugin.
- Switches now apply at once: a change in `/vadmin features` or `/vadmin config` is applied without a restart. Open portal views close by themselves when their switch goes off. Only `travel-gates.short-commands` and `tutorial.enabled` still need a restart.
- Every feature can now be switched on and off, with a one-line description in all seven languages in `/vadmin features`. Core adds the new switches to your existing `config.yml` with their comments; a missing switch counts as on, so nothing changes until you switch something off.
- New master switch `manual-portals.enabled` for your own portals: views, travel, entity travel, styles, the `/vportal` portal commands and the portal menu. Saved portals stay when it is off.
- New switches: `trips.enabled`, `designer.enabled` (particles, ambient sound, arrival effect and the Style page), `maintenance.enabled` (off ignores the pause flags), `travel-gates.homes.enabled` and `travel-gates.warps.enabled` (homes and warps can now be switched apart), `import.enabled` (HuskHomes), `use-world-links`, `tutorial.enabled`.
- Older keys that now also show in `/vadmin features`: `nether-portals.prepare-counterpart`, `end-portals.prepare-arrival-platform`, `end-portals.generate-destination-chunks`, `travel-gates.warps.permission-per-warp`.
- A command of a switched-off feature answers "This feature is switched off on this server." It is also gone from tab completion and help while the switch is off, and so are the short commands `/home`, `/warp` and the others while homes or warps are off. The portal menu entry, the Style page and the portal access entry in the player menu disappear while their switch is off.
- Placeholders: the plugin registers the namespace `portals` with 11 values (portal energy, homes, warps, own portals, whether a portal is open). Examples: `%vystorm_portals_energy%` and `%vystorm_portals_portal_open_market%`. They work in Vystorm texts and, through PlaceholderAPI, in other plugins. A value of a switched-off feature is empty.
- Tab completion and help follow a switch at once, without registering the command again.
- README: the install line names the right jar, and the compatibility line says what the build and the recorded Spigot check prove.

## 1.23.0 — 2026-11-17

- Requires Vystorm Core 0.64.0 or newer. Update Core before you update this plugin.
- The order in which Vystorm plugins react to the same event is now set in one place, Vystorm Core (`event-order` in Core's `config.yml`). The guard that stops players from breaking or building into the blocks of a portal view now denies before other plugins act.
- License: GPL-3.0 from this version. Earlier versions stay under the MIT License.

## 1.22.0 — 2026-11-15

- **Feature switches:** with Core 0.60.0 every Portals feature is in `/vadmin features` and can be switched off on its own: End and Nether portal views, End gateways, entity travel (objects, projectiles, mobs, vehicles), the menu, trusted players, opening hours, travel gates, their short commands and portal energy. Changes apply after a restart.
- **Import from HuskHomes:** `/vportal import huskhomes` (admins or console) copies all HuskHomes homes and warps into the travel gates. It reads the database named in HuskHomes' config (SQLite, MySQL or MariaDB) and changes nothing there. Homes and warps that already exist keep their place; names are lowercased. Afterwards you can turn off HuskHomes' /home and /warp.

## 1.21.0 — 2026-11-15

- **Home and warp gates:** `/home` and `/warp NAME` open a door-sized portal (1 wide, 2 high) that shows the destination. It forms in the wall in front of you, up to 3 blocks away (the wall only looks open to you, nothing is broken). Without a wall it stands free in front of you, one block higher on a step. Walk in within 10 seconds to travel, and then the gate breaks down. Home gates are only for their opener; warp gates take along anybody who may use the warp. New commands: `/sethome`, `/delhome`, `/homes`, `/setwarp`, `/delwarp` and `/warps`, also as `/vportal home` and so on. Turn off `travel-gates.short-commands` if another plugin owns /home. Homes per player are set by `travel-gates.homes.max` or the permission `vystormportals.homes.N`.
- **Portal energy (optional):** with `travel-gates.energy.enabled` every gate costs energy, more for longer trips (1 per 100 blocks), 25 extra into another world. Energy recharges over time, also offline. The cost is shown in the HUD corner window with Core 0.59, or in chat. An unused gate gives its energy back. Check yours with `/vportal energy`.
- Tutorial page "Home and warp gates" in all languages.

## 1.20.0 — 2026-11-15 (released with 1.21.0)

- Rebuild the portal overview, details, link picker, style, opening-hours and player trust menus as Core Panels, with paged selection and confirmed destructive actions.
- Keep all original chest menus as fallbacks for unavailable panels or older Core; no item-transfer menus exist in this plugin.

## 1.19.1 — 2026-11-14

- Performance: the portal check that runs on every player movement now skips portals in other worlds and far away before doing the crossing math.

## 1.19.0 — 2026-11-12

- Timed portals: portal menu → Opening hours. Pick the days and a daily time window (also past midnight). Outside its hours a portal refuses travel and tells the next opening time; players near a timed portal see a countdown in the action bar. Trips and entity travel respect the hours too. Settings under `opening-hours` (with an optional time zone), also in the first-run setup.

## 1.18.0 — 2026-11-11

- Portal designer: owners give each portal its own look in the portal menu → Style. Choose frame particles (sparks, portal mist, runes, soul flames, cherry petals, snowflakes and more), an ambient sound and an arrival effect (flash, swirl, sparkle). Preview shows it to you only. Particles appear when a player is within 32 blocks; styles are kept in `styles.yml`.

## 1.17.0 — 2026-11-11

- Short tutorial in the main menu (/vmenu → Tutorials) in all seven languages.
- /portal and /portals work as short names for /vportal.
- Unknown portal or player messages now say what to do.

## 1.16.0 — 2026-11-10

- First-run setup: when the plugin is installed for the first time, admins answer a few questions or take the recommended settings, with a preview before anything is saved (needs Vystorm Core 0.54.0 or newer).
- All settings, including extra configuration files, appear in Core's new `/vadmin config` menu.

## 1.15.1 — 2026-11-08

- Reject malformed saved itineraries without silently discarding stops, and enforce saved plan limits on load.
- Reject extra trip command arguments; stop trips reliably after movement, disconnects, cancellation or teleport errors.
- Release destination tickets when worlds unload and retry failed chunk requests after a short delay.
- Restore trip tab completion and respect editing permissions in portal suggestions.
- Translate portal validation errors and access information in all seven languages.
- Allow even-width portals beside blocks outside their actual opening.

## 1.15.0 — 2026-11-07

- Add private saved multi-stop trips with full route preview, confirmation, ordered travel and bounded cancellation/failure handling.
- Include all seven bundled languages and targeted persistence, ownership and cancellation tests.
- Preserve Bukkit/Spigot fallback paths and existing Paper behavior.

## 1.14.0 (2026-11-07)

- Use shared Core compatibility adapters for Bukkit/Spigot rich text, menus and the server operations used by this plugin.
- Requires Vystorm Core 0.51.0 for Core integration. Server acceptance is recorded separately; a successful build alone does not establish runtime compatibility.

## 1.13.0 (2026-11-06)

- Add complete French (`fr`), Brazilian Portuguese (`pt_br`), Italian (`it`) and Russian (`ru`) language bundles. Minecraft client locales and the Core language selector choose them automatically.
- Validate packaged language keys, placeholders, formatting and tutorial coverage in server-loader tests.

## 1.11.0 (2026-11-03)

- Runs on Paper 1.20.6 – 26.x. Java 21 bytecode, minimum API 1.20.6, Vystorm Core 0.48.0 required for portable dialogs and feature detection.
- The bundled modern adapter preserves current respawn lookup and portal-delay rules. Older Paper uses its available gamerules and respawn lookup; the latter can synchronously load the respawn chunk during End return previews.
- Portal creation prompts fall back to Core chat input when native dialogs are unavailable. Nether portal search and End arrival platform preparation also support the older Paper internal signatures; no portal feature is deliberately disabled on 1.20.6. Unknown internal signatures disable only the affected preview preparation with one console warning; vanilla travel remains available.
- Offline `compat1206` compilation is part of `check`; adapter selection and an isolated 1.20.6 API runtime check cover the fallbacks.

## 1.10.0 (2026-11-02)

- New: maintenance mode for manual portals. Owners and admins can `/vportal pause NAME` and `/vportal resume NAME`, or use the switch in portal details. Pausing either endpoint stops both directions of player/entity travel and previews, including for admins, and cancels pending warmups. Links, access and trust stay intact. The optional `paused` state is saved atomically in schema 1 and defaults to false for older files. Info and menu cards show the state; paused portals remain manageable. English, German and Simplified Chinese commands and messages included. Uses existing editing permissions; native portals are unaffected.

## 1.9.0 (unreleased)

- New: End gateways get a view onto their exit, like the big End portals: standing up to 4 blocks from a gateway, the gateway block becomes a one-block window that shows the exit area in your looking direction (the gateway keeps your yaw too). Minecraft fixes a gateway's exit on its first use, so an unused gateway shows nothing. Same permissions as the End portal view (`vystormportals.end-view`); `end-portals.gateways: false` turns it off.

## 1.8.0 (unreleased)

- New: `/vportal rename <name> <new-name>` (German `umbenennen`, Chinese `重命名`) gives a portal a new name without rebuilding it. Position, size, access, warmup, owner and trusted players stay, and the linked partner keeps its link to the renamed portal. Owner or admin, same name rules as `create`; taken names are refused. Tab completion offers your editable portals.

## 1.7.0 (unreleased)

Needs Vystorm Core 0.45.0.

- Simplified Chinese (zh_cn) translation.
- `/vportal` now runs through Vystorm Core's command system: subcommands, keywords (`public`/`private`), help, tab completion and error messages in the player's language (`/vportal verbinden a b`, `/vportal 连接 a b` work next to the English names for everyone), a clickable `/vportal help` (`hilfe`, `帮助`), a "did you mean" for typos and an entry in `/vhelp`. New localized root commands `/portale` (German) and `/传送门` (Chinese) from the language files (`commands.vportal.*`); which languages are active is set server-wide in Core (`commands.localized-aliases`). `/vportal` and every English subcommand stay; width, height and warmup are checked as whole numbers before anything changes. The command is no longer declared in plugin.yml.

## 1.6.0 (2026-10-30)

- New: **portal menu**. `/vportal menu` or Core `/vmenu` → World → Portals lists every portal you may use (your own first, 45 per page) with world, position, size, access, warmup, target and owner. Owners and admins switch access, link through a picker, unlink, change the warmup by clicking (left +10, right -10, shift ±50 ticks), delete (shift-click) and create a 3x3 portal where they stand by typing a name. "Show me where" prints position and distance and outlines the portal. Every button runs the matching `/vportal` action with the same permissions and checks. New permission `vystormportals.menu` (default: everyone), config `menu.enabled: true`.
- New: **trusted players**. `/vportal trust <name> <player>` lets a single player use a private portal (travel and preview), `/vportal untrust <name> <player>` takes it back, `/vportal trust <name>` shows the list; the player is told when online. With Core 0.43.0 owners can also sneak + right-click a player → "Portal access" and toggle each of their portals. Items and mobs still only travel through public portals. Config `trust.enabled`, `trust.max-per-portal` (16, max 64), `trust.player-menu`. Stored as an optional `trusted` list in `portals.yml`; older files load unchanged.
- Tab completion for `menu`, `trust` and `untrust` (online players / trusted names); player-name completion now ignores letter case.

## 1.5.0 (2026-10-29)

- New: `/vportal info <name>` shows world, block position, size, access, warmup, linked target and owner of a portal you may use. Needs only `vystormportals.use`; tab completion offers every portal you can access.
- New: `/vportal unlink <name>` disconnects a portal from its partner without deleting either one (owner or admin). Fix: `/vportal link` now also clears the old links of both portals, so re-linking A from B to C no longer leaves B pointing one-way at A.

## 1.4.1 (2026-10-28)

- Registers itself for the Vystorm Core update check (Core 0.40.2+); older Cores are unaffected.

## 1.4.0 (2026-10-28)

- Texts are now English and German through the Vystorm Core language system (`lang/en.yml`, `lang/de.yml`, per player language) instead of German-only texts in `config.yml`. Texts you changed under `messages:` keep working and win.
- New: entities travel through manual portals. Dropped items, XP orbs, primed TNT, falling blocks, arrows, snowballs, tridents, ender pearls, mobs and empty minecarts/boats that fly or walk through a public portal (both ends public) arrive at the linked portal and keep their momentum, rotated like a player's. Throw loot through, shoot arrows through, let mobs follow you. Players keep their own travel rules. Fishing hooks, the ender dragon and the wither never travel; entities with riders stay put. The destination must be loaded (it is while someone looks through the portal); otherwise the entity simply passes the frame. Each group can be switched off under `entity-travel`, and at most 16 entities travel per tick (`max-per-tick`).
- `/vportal create` and `/vportal warmup` now say "width must be a whole number" instead of showing a raw Java parser message for non-numeric sizes or ticks.

## 1.3.2 (2026-10-26)

- Enable instant travel by default: manual crossings teleport in the move event and retain rotated momentum. Temporarily set native Nether dwell-time gamerules to zero, retaining vanilla portal events and destination handling. Set `instant-travel: false` to retain manual warmups and vanilla delays.
- Increase upright and End portal projection depth from 12 to 16 blocks.
- Show a one-block black concrete rim around portal views, including corners. The rim is client-only and restored with the view; native portal blocks remain unchanged.
- Reserve rim capacity within the 4096-block view limit and retain the 512-change per-tick budget.
- Still requires Core 0.36.0 or newer; built and tested against Core 0.38.0.

## 1.3.1 (2026-10-26)

- Refresh every tick with a 512-change/viewer budget; prioritize the aperture and newly visible nearby sides while retaining cleanup progress. Cache stationary sampling and increase upright depth/coverage.
- Transfer destination biome colors using Core 0.36.0 spatial biome overlays, including composition/restoration with WinterIsComing.
- Recheck nearby Nether portals on block movement and prepare already-loaded counterpart chunks without async throttling.

## 1.3.0 (2026-10-26)

- Automatically recognize lit native Nether portals, resolve/create their counterpart through Paper and project the target through the real portal surface. Manual create/link commands are no longer required for native portals.
- Bound asynchronous preparation, share chunk-ticket leases and honor cancellable native creation events. Preserve vanilla travel and restore views on player/plugin lifecycle changes.
- Resolve conventional and canonical dimension families, with explicit multiworld preview mappings.
- Prepare an empty first End arrival platform through Paper without clearing existing blocks; retain native return travel and credits.
- Add unit coverage and a disposable Purpur integration harness for real lookup, creation, cancellation and reuse.

## 1.2.2 (2026-10-25)

- Accept PUBLIC/PRIVATE in any letter case for access commands.
- Reject surplus create arguments before creating a portal, so command typos cannot silently change portal data.

# 1.2.1 (2026-10-24)

Complete portal commands with arguments appropriate to each action: access modes, editable portal names, and no portal names in numeric fields. Match command prefixes and existing portal names case-insensitively. Exclude the source portal from link target suggestions.

# 1.2.0 (2026-10-23)

Add automatic visual support for native End entry and return portals, using Core 0.30.0 horizontal aperture masks. Preserve vanilla dimension transitions, credits and respawn decisions. Keep centre pillars and frame-layer blocks intact. Bound asynchronous destination generation and release tickets with plugin/player lifecycle. Keep the native surface visible if no destination terrain is available.

# 1.0.1 (2026-10-23)

Preserve pending portal traversal through Paper's synchronous movement correction teleport. Other teleports still cancel pending traversal; correction matching expires after one event/tick. Found in real-client acceptance testing.

# 1.0.0 (2026-10-23)

Initial independently implemented plugin with a new configuration/data schema. See README.md for supported behavior and validation limits.
