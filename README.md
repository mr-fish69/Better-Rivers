# Better-Rivers
a worldpainter plugin that adds much more customisability to creating rivers. (requires Dude's plugin loader)
Better Rivers – WorldPainter Plugin Documentation
6 Dec 2026
Better Rivers is a WorldPainter layer plugin that turns painted river areas into shaped riverbeds when you export a Minecraft world. It deepens the bed, shapes the banks and bends, can cut channels into hillsides, and can use Conquest Reforged blocks to smooth slopes.
Overview
You paint the river with the Better Rivers layer. On export, the plugin carves the bed under the painted area, fills it with water, and optionally dresses the bed and banks with materials and Conquest Reforged layer, stair and slab blocks.
Item
Value
Plugin name
Better Rivers (org.riverlayers), version 1.0.0
WorldPainter
2.27.1 (the version the plugin is built against)
Java
17
Minecraft
1.20.1 (tested with Fabric)
Optional
Conquest Reforged, needed only for the Conquest options
The layer has one settings dialog ("Edit Layer Settings") with four groups of controls: Shape, Material, Terrain carving and Conquest.
Interface
The Edit Layer Settings dialog lists the Shape, Material, Terrain carving and Conquest controls from top to bottom, with a live preview of the river on the right.
 
Installing
You must use Dude's plugin loader to use this plugin.
Quick start
1.  Create a Better Rivers layer and open its settings. Choose a depth and a bank steepness.
2.  Paint the layer where you want rivers. The painted shape is the river's outline at the surface; draw it as wide as you want the water to be.
3.  Export the world. The plugin works on the exported area plus a 480-block margin, so rivers that cross tile or region edges stay consistent.
4.  Inspect the result in game. Water, banks and bed are produced at export time, not in the WorldPainter preview.
A good first setting is depth 6, bank steepness 5, bend erosion 2, smooth water off, and "River cuts into terrain" on.
Settings reference
Every control in the layer editor, with its range and default.
Shape controls
Control
Range (default)
What it does
Riverbed depth
 
 
1–32 blocks (4)
How deep the river is cut below the surface at its deepest.
 
 
Bank steepness
 
 
1–20 (5)
How quickly the bed drops from the bank. Low values give a gentle V from the bank to the centre. High values squeeze the slope towards the edge, so the bed drops steeply at the bank and stays flat further in. Above 10 the slope limit is lifted progressively.
 
 
Bend erosion
 
 
0–10 (2)
Makes bends asymmetric: a deep channel and cliff on the outside of a bend and a shallow bar on the inside. 0 turns it off. The effect follows how sharp the bend is.
 
 
Water surface
 
 
 
0–2 (0)
0 = off. 1 = stepped water, with partial water layers so the surface slopes between whole-block levels and never rises above the banks. 2 = smooth water, with each layer spread over several blocks so the surface is one continuous line.
 
 
 
With water surface 0, each column's water follows the ground it was cut from. The exporter then tidies the surface steps and the water's edge (see the next section). With Conquest layers on, where the water drops a level, the bed on the higher side starts level with the lower bed at the step and rises in layers, an eighth of a block for each block away from it, instead of ending in a wall or the block at the edge being turned into water.
Material controls
A list of rules replaces blocks on the riverbed and the cliffs. The first rule that fits a spot is used.
Control
What it does
Material list
 
 
The riverbed and cliff materials, in order. The first one that fits a spot is used. Remove deletes the selected entry; Up and Down change its order.
Block ID or custom material
 
 
Add a block such as minecraft:stone or a custom material from the project. can also edit existing materials.
 
Place on slope
 
 
 
Any slope, only slopes steeper than the angle, or only slopes gentler than it.
Slope angle
 
 
In degrees: 0 is flat, 45 is one block up per block, 90 is a vertical wall.
 
 
Centre out to (blocks from bank)
 
 
 
The material covers the river from the centre out to this distance from the bank. 0 covers everything, right to the bank and the cliffs. materials with higher values overwrite materials with lower values.
 
 
 
Terrain carving
Control
Range (default)
What it does
River cuts into terrain, max slope
 
 
angle in degrees (20)
Where the ground is steeper than the angle, the river keeps to the angle and cuts a steep, rough V-shaped channel into the ground instead of following it.
 
 
Waterfalls, carve at most
 
 
blocks (4)
Where the river would have to cut deeper below the surface than this, it stays shallow and drops in a sheer eroded wall with water falling down it. Needs "River cuts into terrain".
 
 
Conquest waterfall
 
on/off
Replaces the falling water with Conquest waterfall blocks, some of them thinner layers, so the falls look rougher. Needs "Waterfalls".
 
Conquest controls
These need Conquest Reforged in the game.
Control
Range (default)
What it does
Conquest layers on the riverbed
 
on/off
Puts a Conquest layer block on top of the bed so it curves smoothly. It matches the block underneath, for any Conquest material that has layers (for example conquest:smooth_pebbles).
Soil beds get layers too: grass and mycelium use their own layer blocks (for example conquest:grass_block_layer), dirt, podzol and rooted dirt use loamy dirt, and stone uses limestone.
 
Layers up to (degrees)
 
 
1–89 (30)
Slopes gentler than this get layer blocks. 
(no visual difference on my test world.)
Use vertical layers
on/off
Allows stairs on the middle range of slopes, and vertical slabs, quarters and corners on the steepest. Off keeps to layers and full blocks.
 
Vertical slabs from (degrees)
 
 
1–89 (60)
Slopes steeper than this get vertical slabs. Between the two angles the plugin uses stairs. 
(no visual difference in my test world.)
Layered banks
 
 
on/off
Puts Conquest layers on the banks, out from the river as far as the furthest bank material. The line meets the water's layers and fades into the ground.
 
 
Bank materials list
 
list
add, remove and update materials to place on the river bank. 
Out to (blocks from the water)
 
 
blocks (2)
How far from the water this bank material reaches. The furthest material sets the edge of the bank. With no bank materials in the list, this number sets how far the bank reaches. Changing it while a material is selected updates that material.
 
 
How the export works
The exporter runs in two phases, carving and then adding features, one WorldPainter tile or region at a time.
Carving
1.  Bed profile. The depth at each painted column comes from its distance to the bank and the Bank steepness setting.
2.  Bend erosion. Bends get a deep outside and a shallow inside, then the profile is smoothed along and across the river.
3.  Slope limits. The bed may not be steeper than a limit that rises with the steepness setting, and bumps are filled in.
4.  Terrain cut. With "River cuts into terrain", the surrounding ground is lowered to the cut angle (and waterfalls are made where the cut would be too deep). The cut looks well beyond the exported tile so neighbouring tiles agree.
5.  Water. The bed is carved and the river filled with water, following the water surface setting.
Adding features
After carving, the exporter dresses the result in this order:
1.  Tidy the water edge and surface steps (water surface 0 only).
2.  Place waterfalls and replace bed materials with the Material rules.
3.  Fit Conquest layer, stair and slab blocks to the bed, by comparing candidate shapes with the smoothed height of the surface.
4.  Add layered banks.
5.  Square off the feet of walls, fill notches and gaps beside the shapes, and waterlog the shapes next to the water.
6.  Cover bare wall faces, then add Conquest waterfall blocks where chosen.
Two details are worth knowing. First, the exporter works on the exported area plus a 480-block margin (wide rivers need a long reach to work out their depth), and the far-field terrain cut samples much further out, so rivers crossing tile edges should join up. Second, the Conquest shapes follow a fixed rule: layers on gentle slopes, stairs in the middle range and vertical slabs, quarters and corners on steep ones.
Recipes and tips
Look you want
Settings to start from
Gentle lowland stream
Depth 3–4, bank steepness 2–3, bend erosion 2–4, cut into terrain on with angle 5–10
Meandering river with pools
Depth 8–12, bend erosion 8–10. The outside of each bend gets a deep channel and cliff
Canyon or gorge
Depth 12 or more, bank steepness 12–20, cut into terrain on, a steep max slope, Conquest vertical slabs on
Smooth stairs on steep banks
Tick Conquest layers on the riverbed and Use stairs. Add vertical slabs and corners for the steepest parts
Calm flat water
Water surface 2 for a continuous surface, or 0 with the tidy pass
Tips:
• Deep rivers with a low steepness are inherently steep near the bank. A 25-block-wide river 13 blocks deep needs a slope close to 1 block per block. Without Conquest layers and stairs, that slope is built from full blocks and looks stepped.
• Very wide rivers (about 100 blocks) have wide bends. Bend erosion is smoothed over a distance that grows with the river's half-width, up to 20 blocks.
• Set the cut angle low (about 2 degrees) for the gentlest cut walls.
• Keep bank materials short. The furthest rule sets the edge of the bank.
