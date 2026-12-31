<p align="center"><img src="media/header.gif" alt="Grim Storage Industries" width="100%"></p>

# Grim Storage Industries

Storage and autocrafting for NeoForge 1.21.1. One network holds your items, fluids, energy and XP, and crafts for you.
No channels, no byte or type limits, no cable rules: anything touching the network joins it.
Part of the Grim Industries family with **Grim Soul Industries** and **Grim Pipe Industries**.

Made by **xTri6**.

<p align="center"><img src="media/features.gif" alt="Store, craft, learn, fluids, remote, link" width="100%"></p>
<p align="center"><img src="media/shot-workshop.jpg" alt="A workshop running on one network" width="800"></p>

<p align="center"><a href="https://discord.gg/p8vhxBYG4X"><img src="media/discord.gif" alt="Join the Discord" width="100%"></a></p>

## The machines

Every machine has its own core, colour and top part, so you can tell them apart from across the room.

<p align="center"><img src="media/shot-machines.jpg" alt="Stock Keeper, Soul Infuser, Redstone Emitter and Network Interface" width="800"></p>
- **Network Controller:** pulsing purple lens, antenna on top.
- **Soul Drive:** eight bays with blinking lights, two data plugs on top.
- **Soul Terminal:** scrolling cyan screen, small antenna.
- **Soul Infuser:** swirling purple core, a crystal on top.
- **Soul Assembler:** a 3x3 grid lit cell by cell, a fan on top.
- **Stock Keeper:** amber level meters, a dial on top.
- **Redstone Emitter:** pulsing red lamp, a red beacon on top.
- **Processing Interface:** a card slot with moving green arrows.
- **Network Interface:** six ports with lime lights, four plugs on top.
- **Void Filter:** a purple swirl into a black hole, a dark orb on top.
- **Quantum Link:** a cyan ring with orbiting light, a cyan crystal and two antennas.
- **Buses and Chest Link:** the same frame, each with a glowing icon in its colour (green import, orange export, violet machine bus, cyan chest link).


## Getting started

Every player gets a **Grim Storage Guide** the first time they join. It explains everything below, with live recipes.
Lost it? Craft one from a book and a Soulite Ingot.

1. Mine **Soulite** (Overworld Y -48 to 16) and smelt it into ingots.
2. Craft a **Network Controller**, a **Soul Drive** and a **Copper Storage Cell**. Put the cell in the drive.
3. Place a **Soul Terminal** touching the network. Open it and start storing.
4. Use **Soul Cable** or **Soulite Glass** to reach blocks that are not touching.
5. Run cable up to any chest, tank or machine and use an **Import Bus** or **Export Bus** on it. The bus clips onto the
   end of the cable and moves things in or out.

## Blocks

| Block | What it does |
|---|---|
| Network Controller | The heart of a network. Exactly one per network. Open it to see storage use and crafting jobs (and cancel them). |
| Soul Drive | Holds 8 storage cells. Cells keep their contents when moved. |
| Soul Terminal | An Everything tab shows items and every other resource in one list. Browse, search (`@mod` searches by mod; it also finds enchanted books by enchantment, and forgives small typos), filter with the side tabs (ores, ingots, tools, armor, food, mob drops, farming, building, misc, and Craftable for everything the network can make), take, store, order crafts, middle-click an item to see everything the network's machines and cards can turn it into (with Add all to use up everything you have), and craft by hand in the built-in 3x3 grid that refills itself from storage. Hold Shift and nothing moves, so you can shift-click the same spot again and again. A Crafting jobs tab shows every running craft step by step. Settings (the gear): share the search with JEI, EMI or REI, type to search on open, keep the search, craft alerts, and size (Auto, Normal, Tall, Taller). |
| Soul Cable / Soulite Glass | Connect network blocks. Cable is 4 px thick and each of its sides can hold an Import or Export Bus. One cable carries everything (items, fluids, energy, XP, chemicals, Source) to every bus, interface and machine on the network. The glass is decorative and see-through. |
| Soul Assembler | Holds 9 Recipe Cards and runs them. Up to 4 Speed Upgrades, each doubling its speed. |
| Processing Interface | Faces any machine (any mod). Sends Processing Card inputs in and pulls the outputs back. |
| Chest Link | Clips onto a chest, barrel or drawer and makes it part of storage: in and out, only in, or only out, and optionally filled before the cells. |
| Redstone Emitter | Redstone signal when an item is at least or below an amount, or crafts the item up to that amount while powered. |
| Machine Bus | Clips onto a machine like a bus and learns every recipe it can make, no cards needed: furnaces, smokers and blast furnaces, the Brewing Stand, and machines from Mekanism and its add-ons, Create, Ender IO, Applied Energistics 2, ExtendedAE, Industrial Foregoing, Modern and Extended Industrialization, Oritech, Powah, Integrated Dynamics, EvilCraft, Ars Nouveau, Mystical Agriculture, Productive Bees, Farmer's Delight, Actually Additions, Iron Furnaces and Immersive Engineering (others by name, or add them with a `grimstorage_machines` datapack file). Keeps furnaces fuelled, powered machines charged and tanks topped up with fluids and chemicals from the network, takes back every output (extras like sawdust too, and fluids and chemicals the machine makes), and opens Mekanism machine sides by itself. Machines that only take and make chemicals (Chemical Washer, Crystallizer, Infuser, Separator) work too, so whole Mekanism ore lines plan as one craft. Gives an Ars Nouveau Imbuement Chamber exactly the Source each recipe costs. Several on several furnaces share big jobs. Holds 9 Processing Cards for any other machine. |
| Stock Keeper | "Always keep N of this": up to 9 items it keeps crafted. |
| Import Bus | Sticks onto the face of any block (chest, tank, furnace, generator, any modded machine) and pulls items, fluids, energy, XP, chemicals and Source from it into the network. Facing open air it picks up dropped items and XP orbs. 9-slot filter (whitelist/blacklist, exact or ignore-NBT) and an on/off switch per resource. |
| Export Bus | The reverse: pushes from the network into the block it is on. Sends only the items you pick by default, and powers machines from your Energy Cells by itself. Switch on fluids, XP, chemicals or Source to send those too. |
| (both buses) | Pipes from any mod plug into a bus on any side: pipes push into an Import Bus, and pull out of an Export Bus (only what its filter and switches allow). Tested with Grim Pipe Industries omni pipes and hoppers. |
| Wireless Import / Export / Machine Bus | Work like the wired ones with no cable. Look for the small satellite dish on the back. Copy your controller's network number with a Network Wrench, click the bus with it to bind it, and add a range card. |
| Network Interface | Lets pipes, hoppers and other mods use the network. Items, fluids, energy, XP, chemicals and Source can all be pushed in. Items can only be pulled out if you pick them in its 9 slots; the other resources each have a Pull switch (off by default). |
| Void Filter | When storage is full, the items you pick are destroyed instead of backing up. |
| Quantum Link | Joins two networks across any distance or dimension. Pair two links with a Soul Tether. Both sides must be loaded. |
| Soul Infuser | The mod's machine: Soulite Ingot + Soul Sand + Quartz makes Infused Soulite, and Diamond + Netherite Scrap makes a Netherite Infused Diamond. Joins the network by touch. Pipes insert from any side and pull the output. |

## Items

| Item | What it does |
|---|---|
| Storage Cells | Copper 4k, Gold 64k, Diamond 1M, Netherite 64M items. Any mix of item types. |
| Fluid Cells | 256 / 4,096 / 65,536 / 1M buckets. Any mix of fluids. |
| Chemical Cells | Same sizes, for Mekanism gases, infuse types, pigments and slurries (needs Mekanism). |
| Energy Cells | 16M / 256M / 4B / 64B FE. |
| Experience Cells | 100k / 2M / 50M / 2B XP. Liquid XP from other mods (`c:experience`) converts at 20 mB per point. |
| Source Cells | 10k / 100k / 1M / 10M Source (needs Ars Nouveau). |
| Singularity Cell | Unlimited amount of one item. Use it with that item in your off hand to lock it. |
| Recipe Card | Use it, click items into the 3x3 grid, and it saves the crafting recipe. No items needed with JEI, EMI or REI: press + on any crafting recipe, or drag items from its list onto the grid. The terminal's pencil button writes its crafting grid onto a card. Filling the terminal's grid shows missing ingredients faded; click them (or the hammer) to craft them and the grid completes itself. The Craftable tab has a list of every machine on the network: click one to see only what it can make. Sneak-use to clear. |
| Processing Card | Same, for machines: what goes in, what comes back. Right-click a slot to add one more. The + button (JEI, EMI or REI) on a recipe of any mod fills both sides in. |
| Wireless Terminal | Sneak-use on a controller to bind. 128 block range, same dimension. |
| Singularity Terminal | Wireless terminal with unlimited range, any dimension. |
| Speed Upgrade | Doubles a Soul Assembler's speed (up to 4), or adds a bus's base speed again (up to 10 per bus, for 11x). |
| Network Wrench | Right-click a controller to copy its 8-digit network number, then a wireless bus to bind it. Sneak-right-click a bus to unbind it. |
| Range Cards | How far a wireless bus reaches: Low 32, Medium 128, High 512 blocks, Infinite any distance and dimension (all in the config). Wireless buses use no power by default; packs can charge FE per bus per tick with `wirelessBusEnergyPerTick`. |
| Soulite Dust | With Mekanism: crush ingots, or enrich ore (1 makes 2) or raw Soulite (3 make 4). Smelts into ingots. |
| Creative Energy Battery | Creative only: endless FE. The network shows ∞ FE while it is in a Soul Drive. |
| Soul Wrench | Cut or rejoin cable connections, take buses off cable, turn machines to face the side you click, and sneak-click to pick up Grim Storage blocks. |

**Look and feel:** every screen uses a translucent dark theme by default. Click the sun/moon button in a screen's
corner to switch to light mode; panel opacity is in the mod's Config screen (mod list) or `config/grimstorage-client.toml`.

**Keys:** **Y** (default) opens the wireless terminal from anywhere, and **R** over an item in the terminal opens its recipes in JEI, EMI or REI. Both can be changed under Controls.

**Dump key (G by default):** while carrying a bound wireless terminal, press it to send your main inventory
(not hotbar or armor) into the network.

## Autocrafting

<p align="center"><img src="media/shot-crafting.jpg" alt="The plan, before anything is made" width="800"></p>

Every crafting table recipe works straight away: the terminal has a crafting table built in, so nothing has to be taught.
They are in the Craftable tab under **Crafting Table**, with what you can make from storage first. (Packs can switch this
off with `craftingTableRecipes`.)

Recipe Cards in a Soul Assembler choose the exact recipe (they always go first), feed Stock Keepers, and craft much faster. Craftable items show in the terminal with a "Craft" label.
Click one (or ctrl-click a craftable item you already have), type an amount, and the network works out the
whole tree: it uses what is stored, crafts what is missing (including sub-recipes), and tells you exactly
what it is missing if it cannot. Machine steps use Processing Cards in a Processing Interface or Machine Bus, and a Machine Bus on a furnace learns its recipes by itself. When an item can be made more than one way, the network picks a way it has the ingredients for.
Fluids and chemicals that machines make are planned as steps too: order Iron Crystals and the network runs the Chemical Washer
and then the Crystallizer.

The terminal's crafting tab is a queue: move jobs up or down (shift-click to send one to the top), pause and resume them, or
cancel them. Jobs higher up get the Soul Assemblers and machines first. Each player can run up to 16 jobs on a network at once
(`maxJobsPerPlayer` in `config/grimstorage-common.toml`, next to `maxJobsPerNetwork`).

## Progression

| Tier | Gate | Unlocks |
|---|---|---|
| 1 | Soulite Ingot | Controller, Drive, Terminal, Cable, Glass, Network Interface, Import Bus, Export Bus, Chest Link, Redstone Emitter, Void Filter, Recipe and Processing Cards, Copper Cell, Soul Infuser |
| 2 | Soulite + Gold | Gold Cell, Soul Assembler |
| 3 | Infused Soulite | Diamond Cell, Speed Upgrade, Stock Keeper, Machine Bus, Wireless Terminal, Network Wrench |
| 4 | Echo Soulite | Netherite Cell, Processing Interface, Quantum Link, Soul Tether, wireless buses, Infinite Range Card |
| 5 | Singularity Core | Singularity Cell, Singularity Terminal |

## Ores

| Block | Where |
|---|---|
| Soulite Ore, Deepslate Soulite Ore | Overworld, Y -48 to 16. Iron pickaxe. |
| Soul Sand Soulite Ore | Soul Sand Valleys. Drops 2-3 Raw Soulite. |
| Echo Soulite Ore | Deep Dark only. Drops Echo Soulite Shards. Diamond pickaxe. |

## For pack makers

- The guide's text is in `assets/grimstorage/guide/en_us.json`. Override it with a resource pack to change or translate it
  (add `guide/<language>.json` for other languages). Pages support `**bold**`, `` `highlight` `` and `- ` bullet lists, plus
  `items` and `recipe` fields that are drawn live.
- Turn off the first-join book with `giveGuideOnFirstJoin` in `config/grimstorage-common.toml`.
- Balance settings live in the world's `serverconfig/grimstorage-server.toml`: `itemCellCapacities` (the four item
  cell sizes), a `<kind>CellCapacities` list for each fluid/chemical/energy/XP/Source cell, `busSpeedMultiplier`
  (0.25 to 64), `assemblerSpeedMultiplier` (0.25 to 64) and `wirelessRange` (blocks). Also there: `maxNetworkBlocks`, `maxJobsPerNetwork`, `maxJobsPerPlayer`.
- The mod and its guide ship in English, Chinese (zh_cn), Russian, Portuguese (pt_br), Spanish, German and French.

- Common `c:` tags throughout (`c:ores/soulite`, `c:ingots/soulite`, `c:gems/echo_soulite`, ...).
- Every recipe, loot table and ore feature is datapack JSON. Override files in
  `data/grimstorage/worldgen/placed_feature/` or `data/grimstorage/neoforge/biome_modifier/` to change ore generation.
- Soul Infuser recipes use the `grimstorage:infusing` type, so you can add your own:

```json
{
  "type": "grimstorage:infusing",
  "ingredients": [{"tag": "c:ingots/soulite"}, {"item": "minecraft:soul_sand"}, {"tag": "c:gems/quartz"}],
  "result": {"id": "grimstorage:infused_soulite", "count": 1},
  "time": 100
}
```

## Fluids, chemicals, energy, XP and Source

Put the matching cell in any Soul Drive. In the terminal, the tabs along the top switch between Items, Fluids, Chemicals,
Energy, Source and Experience. Click a fluid with an empty bucket (or any tank) to fill it, or click anywhere with a full one to store it;
chemicals work the same way with Mekanism tanks. In the Experience tab, click to take a level, shift-click for 10, right-click to
store all of your XP.

The easiest way to move these resources is a bus: an Import Bus on a generator stores its power, on a tank empties it, and
under a mob farm soaks up XP orbs and drops. You can also use pipes with a Network Interface: push in from any side, and flip
its Pull switch for a resource to let pipes take it back out.

## Import and Export Buses

<p align="center"><img src="media/shot-buses.jpg" alt="Import Bus, Export Bus and Chest Link" width="800"></p>

- **On cable:** run Soul Cable up to a chest or machine and use the bus on that block (or on the cable). The bus
  goes onto that side of the cable, facing the block. Right-click it for its screen; break it to take just the bus off.
  One bus per cable side, and the network never passes through a side with a bus.
- **On its own:** use the bus on a block with no cable next to it and it places as its own block on that face.
- **Import Bus (green)** takes things out of the block into the network; **Export Bus (orange)** sends things from the
  network into the block, only what you pick. Placed the wrong one? The direction button in its screen switches it.

- Place against the block you want to use; the bus sticks to that face. Run cable to its back. The network never connects
  through a bus's front, so a bus facing another network's interface moves things between the two networks without merging them.
- Filter: 9 ghost slots. Buckets and tanks filter their fluid or chemical. **Only these** (whitelist) or **All but these**
  (blacklist); **Exact match** or **Ignore NBT**. Energy, Source and XP have no types, so their switch alone decides.
- Defaults: the Import Bus pulls everything; the Export Bus sends only what is in its filter.
- Pipes: every side of a bus takes pipes from any mod (items, fluids, FE, Mekanism chemicals, Ars Source, liquid XP).
  Pipes can push into an Import Bus, and pull out of an Export Bus whatever its filter and resource switches allow.
- Speed: a busy bus runs every tick and moves up to 128 items, 32 buckets, 32,000 mB of chemicals, 10,000 XP or Source,
  and as much FE as the block allows. An idle bus backs off to checking about once a second and wakes as soon as a
  neighbour changes. Measured in the dev check: 255 buses cost about 0.1 ms per server tick in total.

## Look and feel

- Every network block is animated, with a glowing layer that stays bright in the dark: controller and quantum link rings
  chase around their cores, drive LEDs blink, the terminal screen scans, the stock keeper's bars rise and fall, cable
  pulses along its length, bus rings spin, and Soulite ore glints. The controller, quantum link and void filter give off
  soul wisps.
- Cells show their tier at a glance: a tier-colored cap, 1 to 4 lights down the side, a moving shine on Diamond, glowing
  ember seams and the enchant glint on Netherite, and brighter name colors per tier (plus a colored tier line in the tooltip).
- Encoded Recipe and Processing Cards glint, blank ones do not.

## JEI, EMI and REI

With any of them installed, Soul Infuser recipes have their own page (look up Infused Soulite),
and chemical or Source cells are hidden when Mekanism or Ars Nouveau is not installed.

## Known limits

- Quantum Links do not keep chunks loaded; the far side must be loaded (or chunk-loaded) to connect.
- Processing Cards hold items only. Fluid and chemical steps come from what a Machine Bus learns from the machine.
- "How many?" orders items. To make a fluid or chemical on its own, use "What can it make?" on an item it is made from.
- Ars Nouveau recipes that need items on pedestals are not learned (the network can't place those).
- New Mekanism tanks start with their chemical sides closed. Open the side a bus touches with a Configurator, the same as
  for any pipe. (A Machine Bus on a Mekanism machine opens the sides it needs by itself, only ones you haven't set.)

## Reporting a problem

Look at any block of the network and run `/grimstorage debug`. It writes a report to `grimstorage-debug/` in your game
folder (click the link in chat to open it). Attach that file to your bug report.

## Building

Install JDK 21, then double-click `BUILD.bat` (Windows) or run `./gradlew build`. The jar lands in `build/libs/`.

Dev checks (never shipped in the release jar):
- `./gradlew runOreCheck` generates terrain and counts ore in every Soulite location.
- `./gradlew runSystemCheck` builds a network in a test world and checks storage, autocrafting, machine processing,
  stock keeping, voiding, pipe access, terminal clicks, card editing, a Nether Quantum Link, Import/Export Buses, XP, and
  the tick cost of 255 idle buses. Run it twice to
  also check that everything survives a restart.
- `./gradlew runShots` opens screens, the guide and JEI in a real client on that world and saves screenshots.
- Drop other mod jars into `libs-dev/` (ignored by git) to run them in dev. With Grim Pipe Industries there, the system
  check also wires real omni pipes into an Import Bus and out of an Export Bus.

## License

All Rights Reserved. See [LICENSE](LICENSE).
