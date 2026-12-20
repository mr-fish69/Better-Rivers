# Better Rivers – WorldPainter Plugin Documentation

Better Rivers is a WorldPainter layer plugin that turns painted river areas into shaped riverbeds when you export a Minecraft world. It deepens the bed, shapes the banks and bends, can cut channels into hillsides, and can use Conquest Reforged blocks to smooth slopes.

## Overview

You paint the river with the Better Rivers layer. On export, the plugin carves the bed under the painted area, fills it with water, and optionally dresses the bed and banks with materials and Conquest Reforged layer, stair and slab blocks.

| Item | Value |
|---|---|
| Plugin name | Better Rivers (`org.riverlayers`), version 1.1.0 |
| WorldPainter | 2.27.1 (the version the plugin is built against) |
| Java | 17 |
| Minecraft | 1.20.1 (tested with Fabric) |
| Optional | Conquest Reforged, needed only for the Conquest options |

The layer has one settings dialog ("River layer settings") with four groups of controls: Shape, Material, Terrain carving and Conquest. Layered banks are made by a separate Bank layers layer with its own settings dialog, "Bank layer settings" (see Bank layers below).

## Interface

The River layer settings dialog lists the Shape, Material, Terrain carving and Conquest controls from top to bottom, with a live preview of the river on the right.

### River Layer

![River layer settings dialog](images/images/images/images/river-layer-settings-dialog.jpg)

### Bank layers

![Bank layer settings dialog](images/images/images/images/bank-layer-settings-dialog.png)

## Installing

You must use Dude's plugin loader to use this plugin.

## Quick start

1. Create a Better Rivers layer and open its settings. Choose a depth and a bank steepness.

2. Paint the layer where you want rivers. The painted shape is the river's outline at the surface; draw it as wide as you want the water to be.

3. Export the world. The plugin works on the exported area plus a 256-block margin, so rivers that cross tile or region edges stay consistent.

4. Inspect the result in game. Water, banks and bed are produced at export time, not in the WorldPainter preview.

A good first setting is depth 6, bank steepness 5, bend erosion 2, smooth water off, and "River cuts into terrain" on.

For layered banks, add a Bank layers layer, paint it on the ground beside the river so it touches the river's paint, and give it a bank material (see Bank layers below).

## Settings reference

Every control in the layer editor, with its range and default.

### Shape controls

#### Riverbed depth

**Range (default):** 1–32 blocks (4)

![Riverbed depth slider at 1 block](images/images/images/riverbed-depth-slider-at-1-block.png)

![Riverbed depth slider at 32 blocks](images/images/images/riverbed-depth-slider-at-32-blocks.png)

How deep the river is cut below the surface at its deepest.

![A shallow river in game](images/images/images/a-shallow-river-in-game.jpg)

![A deeper river in game](images/images/images/a-deeper-river-in-game.jpg)

#### Bank steepness

**Range (default):** 1–20 (5)

![Bank steepness slider at 1](images/images/images/bank-steepness-slider-at-1.png)

![Bank steepness slider at 20](images/images/images/bank-steepness-slider-at-20.png)

How quickly the bed drops from the bank. Low values give a gentle V from the bank to the centre. High values squeeze the slope towards the edge, so the bed drops steeply at the bank and stays flat further in. Above 10 the slope limit is lifted progressively.

![River cross-section at bank steepness 1](images/images/images/river-cross-section-at-bank-steepness-1.jpg)

![River cross-section at bank steepness 20](images/images/images/river-cross-section-at-bank-steepness-20.jpg)

#### Bend erosion

**Range (default):** 0–10 (2)

![Bend erosion slider at 0](images/images/images/bend-erosion-slider-at-0.png)

![Bend erosion slider at 10](images/images/images/bend-erosion-slider-at-10.png)

Makes bends asymmetric: a deep channel and cliff on the outside of a bend and a shallow bar on the inside. 0 turns it off. The effect follows how sharp the bend is.

![A river bend with bend erosion 0](images/images/images/a-river-bend-with-bend-erosion-0.jpg)

![A river bend with bend erosion 10](images/images/images/a-river-bend-with-bend-erosion-10.jpg)

#### Water surface

**Range (default):** 0–2 (0)

![Water surface slider: Off](images/images/images/water-surface-slider-off.png)

![Water surface slider: 1 - stepped water](images/images/images/water-surface-slider-1-stepped-water.png)

![Water surface slider: 2 - smooth water](images/images/images/water-surface-slider-2-smooth-water.png)

0 = off. 1 = stepped water, with partial water layers so the surface slopes between whole-block levels and never rises above the banks. 2 = smooth water, with each layer spread over several blocks so the surface is one continuous line.

![River water with water surface Off](images/images/images/river-water-with-water-surface-off.jpg)

![River water with water surface 1 - stepped water](images/images/images/river-water-with-water-surface-1-stepped-water.jpg)

![River water with water surface 2 - smooth water](images/images/images/river-water-with-water-surface-2-smooth-water.jpg)

With water surface 0, each column's water follows the ground it was cut from. The exporter then tidies the surface steps and the water's edge (see the next section). With Conquest layers on, where the water drops a level, the bed on the higher side starts level with the lower bed at the step and rises in layers, an eighth of a block for each block away from it, instead of ending in a wall or the block at the edge being turned into water.

### Material controls

A list of rules replaces blocks on the riverbed and the cliffs. The first rule that fits a spot is used.

#### Material list

![Material list](images/images/images/material-list.png)

![Material list with minecraft:blackstone](images/images/images/material-list-with-minecraft-blackstone.png)

The riverbed and cliff materials, in order. The first one that fits a spot is used. Remove deletes the selected entry; Up and Down change its order.

#### Block ID or custom material

![Block ID or custom material](images/images/images/block-id-or-custom-material.png)

![Block ID or custom material: minecraft:blackstone](images/images/images/block-id-or-custom-material-minecraft-blackstone.png)

Add a block such as `minecraft:stone` or a custom material from the project. can also edit existing materials.

![Riverbed and cliffs in minecraft:blackstone](images/images/images/riverbed-and-cliffs-in-minecraft-blackstone.jpg)

#### Place on slope

![Place on slope: Any slope](images/images/images/place-on-slope-any-slope.png)

![Place on slope: Above](images/images/images/place-on-slope-above.png)

![Place on slope: Below](images/images/images/place-on-slope-below.png)

Any slope, only slopes steeper than the angle, or only slopes gentler than it.

#### Slope angle

![Slope angle: 0](images/images/images/slope-angle-0.png)

![Slope angle: 45](images/images/images/slope-angle-45.png)

In degrees: 0 is flat, 45 is one block up per block, 90 is a vertical wall.

![Riverbed and cliffs in minecraft:blackstone](images/images/images/riverbed-and-cliffs-in-minecraft-blackstone.jpg)

![Slope angle in game](images/images/images/slope-angle-in-game.jpg)

#### Centre out to (blocks from bank)

![Centre out to: 0](images/images/images/centre-out-to-0.png)

![Centre out to: 10](images/images/images/centre-out-to-10.png)

![Material list: blackstone to 10, sand to 20](images/images/images/material-list-blackstone-to-10-sand-to-20.png)

The material covers the river from the centre out to this distance from the bank. 0 covers everything, right to the bank and the cliffs. materials with higher values overwrite materials with lower values.

![Riverbed and cliffs in minecraft:blackstone](images/images/images/riverbed-and-cliffs-in-minecraft-blackstone.jpg)

![Centre out to in game](images/images/images/centre-out-to-in-game.jpg)

![Centre out to in game, several materials](images/images/images/centre-out-to-in-game-several-materials.jpg)

### Terrain carving

#### River cuts into terrain, max slope

**Range (default):** angle in degrees (20)

![River cuts into terrain, max slope 1](images/images/images/river-cuts-into-terrain-max-slope-1.png)

![River cuts into terrain, max slope 20](images/images/images/river-cuts-into-terrain-max-slope-20.png)

Where the ground is steeper than the angle, the river keeps to the angle and cuts a steep, rough V-shaped channel into the ground instead of following it.

![River cut into terrain at max slope](images/images/images/river-cut-into-terrain-at-max-slope.jpg)

![River cut into terrain, second view](images/images/images/river-cut-into-terrain-second-view.jpg)

#### Cut wall angle

**Range (default):** degrees from vertical, 1–80 (20)

![Cut wall angle control](images/images/images/cut-wall-angle-control.png)

![Cut wall angle control at 80](images/images/images/cut-wall-angle-control-at-80.png)

How far the walls the cut leaves beside the river lean back from vertical. Low values give steep walls, 1 is nearly sheer; high values give gentle banks and a wider cut. The default of 20 matches the fixed angle used before this setting existed. A wall gentler than the default keeps its angle only for the first 12 blocks from the water, then rises at the default angle to meet the ground, so a gentle setting does not cut a hillside down for tens of blocks. It applies around waterfalls too: the face beside the fall stays straight up to the level the water falls from, and the angled wall starts from there. Needs "River cuts into terrain".

![Cut wall angle in game](images/images/images/cut-wall-angle-in-game.jpg)

![Cut wall angle with waterfalls in game](images/images/images/cut-wall-angle-with-waterfalls-in-game.jpg)

#### Staggered cut

**Range (default):** on/off (off)

![Staggered cut checkbox](images/images/images/staggered-cut-checkbox.png)

![Staggered cut checkbox ticked](images/images/images/staggered-cut-checkbox-ticked.png)

Cuts the walls in ledges and cliffs, like an eroded gorge, instead of one even slope. Each step is a sheer face about 4–6 blocks high with a flat ledge at least 2 blocks deep, and each ledge runs along the gorge as a shelf for a good stretch before it steps up or down. The ledges and faces are left a little rough (up to about two thirds of a block) and the edges of the ledges are ragged, so they read as naturally eroded rock. The ledges never cut deeper than the even wall and on average follow the cut wall angle, so a steep angle leaves room for only one or two ledges and a wider angle gives more. Needs "River cuts into terrain".

![Staggered cut in game](images/images/images/staggered-cut-in-game.jpg)

![Staggered cut in game, second view](images/images/images/staggered-cut-in-game-second-view.jpg)

#### Round the top edge over

**Range (default):** blocks, 0–8 (3)

![Round the top edge over control](images/images/images/round-the-top-edge-over-control.png)

Curves the top edge of a cut wall over into the surrounding terrain instead of ending in a sharp lip, by lowering the ground just behind the edge. The number is how far back from the edge the curve reaches and about how far the ground drops at the edge; 0 leaves the edge sharp. The curve is at most half as deep as the wall is high, so walls under 3 blocks are left alone. It never lowers ground to within a block of the water, and it leaves columns where a Bank layers layer is painted to the banks. It rounds the whole length of the cut. Within 3 blocks of a waterfall the ground is never cut below a block above the top of that fall, so the edge is not cut back behind the fall. The ground only eases off moving away from the edge, so no lone lowered row is left further back. Needs "River cuts into terrain".

![Round the top edge over in game](images/images/images/round-the-top-edge-over-in-game.jpg)

![Round the top edge over in game, second view](images/images/images/round-the-top-edge-over-in-game-second-view.jpg)

#### Waterfalls, carve at most

**Range (default):** blocks (4)

![Waterfalls, carve at most 4 blocks](images/images/images/waterfalls-carve-at-most-4-blocks.png)

![Waterfalls, carve at most 20 blocks](images/images/images/waterfalls-carve-at-most-20-blocks.png)

Where the river would have to cut deeper below the surface than this, it stays shallow and drops in a sheer eroded wall with water falling down it. Blocks touching the sides of a fall are always whole blocks. The block under the foot of each fall becomes one more block of the fall (water under the thin pieces in front of the sheet), and where the foot is level with the top of the pool it pours into, it is turned to water so the pool lies flat. Needs "River cuts into terrain".

![Waterfalls in game](images/images/images/waterfalls-in-game.jpg)

![Waterfalls in game, second view](images/images/images/waterfalls-in-game-second-view.jpg)

#### Conquest waterfall

**Range (default):** on/off

![Conquest waterfall](images/images/images/conquest-waterfall.png)

Replaces the falling water with Conquest waterfall blocks, some of them thinner layers, so the falls look rougher. Needs "Waterfalls".

![Conquest waterfall in game](images/images/images/conquest-waterfall-in-game.jpg)

#### Arda mist

**Range (default):** on/off (off)

Puts one hisea:arda_mist block in the open cell in front of each block along the bottom of every waterfall, over the pool it lands in (up to 3 blocks out, or beside the bottom of the fall where the front is wall). Needs "Waterfalls"; it works with or without "Conquest waterfall". 

(warning: very laggy in game)

![Arda mist in game](images/images/images/arda-mist-in-game.jpg)

![Arda mist at the foot of the waterfalls in game](images/images/images/arda-mist-at-the-foot-of-the-waterfalls-in-game.jpg)

### Conquest controls

These need Conquest Reforged in the game.

#### Conquest layers on the riverbed

**Range (default):** on/off

![Conquest layers on the riverbed (smooth curve)](images/images/images/conquest-layers-on-the-riverbed-smooth-curve.png)

Puts a Conquest layer block on top of the bed so it curves smoothly. It matches the block underneath, for any Conquest material that has layers (for example `conquest:smooth_pebbles`).

Soil beds get layers too: grass and mycelium use their own layer blocks (for example `conquest:grass_block_layer`), dirt, podzol and rooted dirt use loamy dirt, and stone uses limestone.

![Conquest layers on a dirt and gravel riverbed in game](images/images/images/conquest-layers-on-a-dirt-and-gravel-riverbed-in-game.jpg)

#### Layers up to (degrees)

**Range (default):** 1–89 (30)

![Layers up to 30 degrees](images/images/images/layers-up-to-30-degrees.png)

![Layers up to 89 degrees](images/images/images/layers-up-to-89-degrees.png)

Slopes gentler than this get layer blocks. 

(no visual difference on my test world.)

#### Use vertical layers

**Range (default):** on/off

Allows stairs on the middle range of slopes, and vertical slabs, quarters and corners on the steepest. Off keeps to layers and full blocks.

![Use vertical layers in game](images/images/images/use-vertical-layers-in-game.jpg)

#### Vertical slabs from (degrees)

**Range (default):** 1–89 (60)

![Vertical slabs from 60 degrees](images/images/images/vertical-slabs-from-60-degrees.png)

![Vertical slabs from 89 degrees](images/images/images/vertical-slabs-from-89-degrees.png)

Slopes steeper than this get vertical slabs. Between the two angles the plugin uses stairs. 

(no visual difference in my test world.)

### Bank layers

These need Conquest Reforged in the game. A Bank layers layer gives the river it touches layered banks. Add it from the layer menu like a Better Rivers layer, paint it on the ground beside the river so the paint touches the river's paint, and open its settings (the "Bank layer settings" dialog). Banks are made only on painted blocks, spreading out from the river across the paint, and only for the river layer the paint touches. Each Bank layers layer has its own materials, so different stretches of river can have different banks; where two overlap, the first by name is used. The bank reaches all the way to the edge of the paint, along stretches cut into the terrain too. Paint on top of the river layer itself is ignored, and the bank's edge beside the river is never more than one layer above the water there and never below it, so beside a full block of water the bank ends in a full block.

Layered banks used to be a tick box in the river layer's settings. That box and the bank materials are no longer there: a river layer saved with Layered banks on makes no banks until a Bank layers layer is painted beside it.

#### Painting the layer

**Range (default):** painted or not

![Layered banks: off](images/images/images/layered-banks-off.png)

![Layered banks: on](images/images/images/layered-banks-on.png)

Banks are made where a Bank layers layer is painted next to the river: Conquest layers on the ground beside the water, out to the edge of the paint. The line meets the water's layers and fades into the ground. Blocks that are not painted get no bank.

![Layered banks along a river bend](images/images/images/layered-banks-along-a-river-bend.jpg)

![Layered banks around a river bend, second view](images/images/images/layered-banks-around-a-river-bend-second-view.jpg)

#### Bank materials list

**Range (default):** list

![Bank materials list](images/images/images/bank-materials-list.png)

add, remove and update materials to place on the river bank, in the settings of the Bank layers layer. 

#### Out to (blocks from the water)

**Range (default):** blocks (2)

![Out to (blocks from the water)](images/images/images/out-to-blocks-from-the-water.png)

![Out to 4 blocks from the water](images/images/images/out-to-4-blocks-from-the-water.png)

How far from the water this bank material reaches. Past the last material's distance, the material with the highest distance carries on to the edge of the paint, so a single material covers the whole bank. Changing it while a material is selected updates that material.

![Bank material reaching out from the water](images/images/images/bank-material-reaching-out-from-the-water.jpg)

![Bank material reaching out from the water, second view](images/images/images/bank-material-reaching-out-from-the-water-second-view.jpg)

#### Slope gradient to the terrain

**Range (default):** on/off (off)

Instead of one flat shelf of layers at the water's level, the top of the bank climbs in a smooth curve of layers from the water's layers beside the river to the height a smooth Conquest-layer ground cover would have at the outer edge of the bank (a WorldPainter Ground Cover layer with Smooth ticked, 1 block thick), so the bank meets that ground cover there. The outer edge is the edge of the painted area. Where the terrain is far above the water the climb is steep.

![Bank sloping up to the terrain in game](images/images/images/bank-sloping-up-to-the-terrain-in-game.jpg)

![Bank sloping up to the terrain in game, second view](images/images/images/bank-sloping-up-to-the-terrain-in-game-second-view.jpg)

## How the export works

The exporter runs in two phases, carving and then adding features, one WorldPainter tile or region at a time.

### Carving

1. **Bed profile.** The depth at each painted column comes from its distance to the bank and the Bank steepness setting.

2. **Bend erosion.** Bends get a deep outside and a shallow inside, then the profile is smoothed along and across the river.

3. **Slope limits.** The bed may not be steeper than a limit that rises with the steepness setting, and bumps are filled in.

4. **Terrain cut.** With "River cuts into terrain", the ground beside the river is cut back in walls at the cut wall angle (optionally in ledges, with a rounded top edge) (and waterfalls are made where the cut would be too deep). The cut looks well beyond the exported tile so neighbouring tiles agree.

5. **Water.** The bed is carved and the river filled with water, following the water surface setting. At each point along the river the water is level from bank to bank and held no higher than the lower bank, so it only slopes down along the river.

6. **River mouth.** Where the river runs into existing water (a lake or the sea), its bed opens out in a fan that widens away from the river and slopes gently down until it meets the bed of the water. The fan keeps the material of that bed, and its edges blend into the bed beside it. A beach standing out of the water is cut only where the river itself runs through it, and its edge is rounded off. The mouth is cut once the whole export is finished, so it fits whatever other layers (Slabify, say) made of the bed; where the bed has a layer on top, the fan copies that layer block. A river painted out over existing water does not reshape that water’s bed.

### Adding features

After carving, the exporter dresses the result in this order:

1. Tidy the water edge and surface steps (water surface 0 only).

2. Place waterfalls and replace bed materials with the Material rules.

3. Fit Conquest layer, stair and slab blocks to the bed, by comparing candidate shapes with the smoothed height of the surface.

4. Add layered banks, where a Bank layers layer is painted next to the river.

5. Square off the feet of walls, fill notches and gaps beside the shapes, and waterlog the shapes next to the water.

6. Cover bare wall faces, then add Conquest waterfall blocks where chosen.

7. Rebuild the dry cut walls from a height map eight times finer than the blocks, so the steps between columns become even slopes of Conquest shapes. With Staggered cut on, the ledges keep their edges. Within 8 blocks of a waterfall, patches of flat ground are raised a block so the flats are not dead level.

8. Close any gap between the side of a waterfall and the rock with wall material, where the rock carries on past the gap.

9. Keep a vertical quarter or corner only where both of its filled sides touch a whole block. Beside a waterfall it becomes a whole block; elsewhere it becomes a vertical slab against the side that does touch one, or is removed.

10. Where a vertical shape meets the water's surface, make it a whole block, so the water flows on without catching on it. Under the water it stays a waterlogged shape.

11. Turn a stair or vertical shape with a whole block on top, or with a whole block on its open side, into a whole block (under the water a waterlogged vertical shape keeps its shape).

12. Fill slots in the bed under the water: along the foot of the wall, and anywhere the bed is higher on two opposite sides of a one-block-wide slot. No column is raised more than a block.

13. Cover stone or soil left showing in the cut with the wall material, except on Bank layers columns and blocks of the material rules’ own materials.

14. Turn a whole block standing at the surface of still water into a waterlogged layer 7/8 high, flush with the water.

15. Once the water is final, carry each waterfall up through any water left lying on its top, and bring each bank edge to between the level of the water beside it and one layer above it.

16. In river columns, turn a block standing in the top row of the water into a waterlogged layer, so the water runs on to the wall.

17. Keep layers and slabs only on whole blocks, and vertical slabs only with their full face against a whole block; anything else is removed.

18. Finish the waterfalls: the block under each foot, the foot level with the pool, and whole blocks at the sides (see Waterfalls above). Steps 10, 11, 16 and 17 then run again.

19. Dry any waterlogged block whose water does not join real water (a waterfall block does not count as water).

20. Clean the water line: wall material in the water's top row becomes a waterlogged bed layer, or a dry bed layer no higher than shallow flowing water; thin layers of wall material just above the water are removed; a dry bed layer lower than the water beside it is waterlogged (or becomes that water where it is shallow); and no waterlogged block stands up out of shallow water. Wall material rising out of the water with more wall above it, where the river cuts into the terrain, stays.

21. At the very top of the river’s edge, just under the water’s surface, a whole block of wall material becomes the bed’s material for flat ground. In the river the slope for the material rules is measured on the smooth bed, layers included. Walls cut into the terrain and waterfall faces keep their rock.

22. Turn grass and mycelium layers under the water into dirt layers (WorldPainter turns grass under water into dirt only after the plugin has run).

23. Once the whole export is finished, raise any bank lower than the water beside it with dry layers of its own material, at least two layers thick, so Minecraft draws the water flat up to the bank. This runs after the neighbouring areas are exported, so banks on the edge of an area are raised too.

Two details are worth knowing. First, the exporter works on the exported area plus a 256-block margin (wide rivers need a long reach to work out their depth), and the far-field terrain cut samples much further out, so rivers crossing tile edges should join up. Second, on the riverbed the Conquest shapes follow a fixed rule: layers on gentle slopes, stairs in the middle range and vertical slabs, quarters and corners on steep ones. On the dry cut walls each block instead gets whichever layer, vertical slab, quarter or corner best fits a height map eight times finer than the blocks, with no stairs.

## Recipes and tips

| Look you want | Settings to start from |
|---|---|
| Gentle lowland stream | Depth 3–4, bank steepness 2–3, bend erosion 2–4, cut into terrain on with angle 5–10 |
| Meandering river with pools | Depth 8–12, bend erosion 8–10. The outside of each bend gets a deep channel and cliff |
| Canyon or gorge | Depth 12 or more, bank steepness 12–20, cut into terrain on, a steep max slope, Conquest vertical slabs on |
| Smooth stairs on steep banks | Tick Conquest layers on the riverbed and Use stairs. Add vertical slabs and corners for the steepest parts |
| Calm flat water | Water surface 2 for a continuous surface, or 0 with the tidy pass |
| Banks that blend into the ground | Paint a Bank layers layer along the river, touching its paint. Paint it 4–8 blocks wide, set one bank material and tick Slope gradient to the terrain |

Tips:

- Deep rivers with a low steepness are inherently steep near the bank. A 25-block-wide river 13 blocks deep needs a slope close to 1 block per block. Without Conquest layers and stairs, that slope is built from full blocks and looks stepped.
- Very wide rivers (about 100 blocks) have wide bends. Bend erosion is smoothed over a distance that grows with the river's half-width, up to 20 blocks, judged on the river's width where each block is, so neighbouring regions build the same bed.
- Set the cut angle low (about 2 degrees) for the gentlest cut walls.
- The bank fills its painted area, so paint it as wide as you want the bank. With several bank materials, the one with the highest distance carries on to the edge.
- Slabify or another layer can be painted over the sea at a river’s mouth: the mouth is cut after it and copies its layer blocks.
