package org.riverlayers;

import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.Platform;
import org.pepsoft.worldpainter.exporting.*;
import org.pepsoft.worldpainter.layers.exporters.ExporterSettings;
import java.awt.Rectangle;
import java.util.EnumSet;
import org.pepsoft.worldpainter.exporting.MinecraftWorld;
import org.pepsoft.minecraft.Material;
import java.util.List;
import java.util.ArrayList;
import java.util.PriorityQueue;
import java.util.ArrayDeque;
import java.util.Set;
import java.util.BitSet;
import java.util.concurrent.ConcurrentHashMap;


import static org.pepsoft.worldpainter.exporting.SecondPassLayerExporter.Stage.ADD_FEATURES;
import static org.pepsoft.worldpainter.exporting.SecondPassLayerExporter.Stage.CARVE;

public class RiverLayersLayerExporter
        extends AbstractLayerExporter<RiverLayersLayer>
        implements SecondPassLayerExporter {

    private final int riverDepth;
    private final int riverSteepness;
    private final int bendErosion;
    private final int smoothWater;
    // The custom material for the riverbed and cliffs, and where it goes.
    private final List<MaterialRule> materialRules;
    // The riverbed rules, those that reach least far from the centre first,
    // so they replace the broader ones that overlap them.
    private final Integer[] bedOrder;

    // Conquest Reforged layer blocks on the riverbed.
    private final boolean conquestLayers;

    // With "river cuts into terrain": the river's maximum slope, and the
    // ground height after the channel is cut, for the columns it changes.
    private final boolean layeredBanks;
    private final int bankThickness;
    /** More bank materials, each out to a distance from the water. */
    private final List<MaterialRule> bankRules;
    private final boolean cutIntoTerrain;
    private final float cutSlope;
    private final boolean waterfalls;
    /**
     * The columns of each region that have had a thin vertical shape in
     * them, so the repeated passes that take wall feet out only look there.
     */
    private final ConcurrentHashMap<String, Set<Long>> thinColumns =
            new ConcurrentHashMap<>();
    /** Whether the falling water is Conquest waterfall blocks. */
    private final boolean conquestWaterfall;
    /** The cells of falling water of each region (x, y, z and the side the wall is on). */
    private final ConcurrentHashMap<String, java.util.List<int[]>> fallCells =
            new ConcurrentHashMap<>();
    private final int waterfallDepth;
    /** River columns held at the level of a waterfall's terrace. */
    private final ConcurrentHashMap<Long, Float> fallLevels =
            new ConcurrentHashMap<>();
    /** River columns within reach of a waterfall: the only ones the
     *  waterfall rules apply to. */
    private final java.util.Set<Long> fallZoneColumns =
            ConcurrentHashMap.newKeySet();
    /** The cross section of the river each of those columns is in. */
    private final ConcurrentHashMap<Long, Long> fallSections =
            new ConcurrentHashMap<>();
    /** Cells where a wall foot was taken out for the water: never refilled. */
    private final java.util.Set<String> keptOpen =
            ConcurrentHashMap.newKeySet();
    // The block of the bank at the top of each bank column: the bank's
    // own, so never covered as wall.
    private final ConcurrentHashMap<Long, Integer> bankTops =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Float> cutHeights =
            new ConcurrentHashMap<>();
    private final int layersUpToDegrees;
    private final int verticalSlabsFromDegrees;
    private final boolean useStairs;
    private final boolean useVerticalSlabs;
    // Vertical slabs, corners and quarters are turned half way round from
    // the uphill direction (the way Conquest's facing works in the game).
    private static final int verticalTurn = 2;
    private final java.util.Map<String, Material> layerMaterialCache =
            new ConcurrentHashMap<>();

    // What carving worked out for each region, for the material pass.
    private static final class CarveRecord {
        final Rectangle area;
        final int[][] bedZ;
        final float[][] bankDistances;
        // How far the smooth bed is above (+) or below (-) the level of the
        // bed block; NaN where the bed was moved by something else.
        final float[][] bedFrac;
        // The height of the top of the smooth bed (a block's top face is
        // its level plus one), where there is a carved bed.
        final float[][] surface;
        // The block the water's top is in, and whether it is a full block of
        // water there (set after the carve).
        int[][] waterTop;
        boolean[][] waterFull;
        // The height of the top of the water, in blocks.
        float[][] waterLevel;

        CarveRecord(Rectangle area, int[][] bedZ, float[][] bankDistances,
                float[][] bedFrac, float[][] surface) {
            this.surface = surface;
            this.area = area;
            this.bedZ = bedZ;
            this.bankDistances = bankDistances;
            this.bedFrac = bedFrac;
        }
    }

    private final ConcurrentHashMap<String, CarveRecord> carveRecords =
            new ConcurrentHashMap<>();

    // The columns each region's carve filled with water, remembered until
    // the same region's addFeatures runs. WorldPainter exports several
    // regions at the same time, hence the concurrent map.
    private final ConcurrentHashMap<String, BitSet> carvedColumns =
            new ConcurrentHashMap<>();

    // Bend strength is the river's half width divided by the radius of the
    // bend (so it doesn't depend on how wide the river is). Bend erosion
    // starts to apply at the first value and applies fully at the second;
    // 0.15 is a bend with a radius of about 3 river widths.
    private static final float BEND_START_CURVATURE = 0.03f;
    private static final float BEND_FULL_CURVATURE = 0.15f;

    // The cliff on the outside of a bend is roughened (see
    // staggerOuterBendCliffs): its top edge is set back by up to 1 block on
    // a narrow river, rising to 2 blocks on a wide one, leaving a shelf
    // CLIFF_SHELF_DEPTH blocks deep.
    private static final float CLIFF_SHELF_DEPTH = 1.0f;

    // A second step partway down the outer-bend wall on wider rivers: a ledge
    // 1 block wide (2 on the widest rivers) with the bed dropping away below
    // it. Rivers narrower than CLIFF_LEDGE_MIN_RIVER_WIDTH get none, and it is
    // fully there from CLIFF_LEDGE_FULL_RIVER_WIDTH. The ledge sits
    // CLIFF_LEDGE_FRACTION of the way down the wall (a fraction of the depth
    // of the bed there), and that much lower again on the widest rivers.
    private static final float CLIFF_LEDGE_MIN_RIVER_WIDTH = 10.0f;
    private static final float CLIFF_LEDGE_FULL_RIVER_WIDTH = 16.0f;
    private static final float CLIFF_LEDGE_FRACTION = 0.45f;
    private static final float CLIFF_LEDGE_FRACTION_WIDE_EXTRA = 0.2f;
    private static final float CLIFF_LEDGE_MIN_DEPTH = 5.0f;
    // Passes used to fill any slot between the old cliff and the new one.
    private static final int CLIFF_FILL_PASSES = 4;
    // Chance control for the extra step on flat terraces: 0 gives it
    // everywhere there is a flat terrace, 1 gives it nowhere.
    private static final float CLIFF_TERRACE_STEP_GATE = 0.2f;
    // How far, in blocks, the height of the ledge varies up and down.
    private static final float CLIFF_LEDGE_HEIGHT_VARIANCE = 2.0f;
    // How uneven the wall is, in blocks, either way.
    private static final float CLIFF_WALL_ROUGHNESS = 0.9f;

    // Smooth water. The water surface is worked out in eighths of a block
    // (a water block has 8 layers). It can never be higher than the terrain
    // at that column or beside it, and it can fall by no more than a limited
    // number of eighths per block along the river. That limit follows how
    // steep the ground is around there: SMOOTH_WATER_MIN_SLOPE on flat
    // ground (so a one block drop is spread over 8 blocks of river), up to
    // SMOOTH_WATER_MAX_SLOPE on steep ground (the water then drops a whole
    // block at a time, just like the terrain). The steepness is measured
    // over SMOOTH_WATER_WINDOW blocks each way.
    private static final float SMOOTH_WATER_MIN_SLOPE = 1.0f;
    private static final float SMOOTH_WATER_MAX_SLOPE = 8.0f;
    private static final int SMOOTH_WATER_WINDOW = 4;

    // The water surface is blurred this many times (each pass averages every
    // column with its neighbours in the river) so the lines where one layer
    // gives way to the next are smooth curves rather than following every
    // bump in the terrain. It is never raised above the terrain or the banks.
    private static final int SMOOTH_WATER_BLUR_PASSES = 6;
    // Before blurring, the surface is taken down to the lowest value this
    // many blocks around, which keeps the bumps in the terrain from leaving
    // ragged edges on the lines between layers.
    private static final int SMOOTH_WATER_ERODE = 1;
    // Smooth water 2 lets the water follow the height of the terrain along
    // the whole of each level, so every layer is used for several blocks and
    // the water falls steadily from one drop to the next. How level the
    // ground is around a column is measured over SMOOTH_WATER_FLAT_WINDOW
    // blocks each way: ground that varies by less than the first height (in
    // blocks) over that area is flat and keeps full blocks of water, and
    // ground that varies by more than the second follows the terrain.
    private static final int SMOOTH_WATER_FLAT_WINDOW = 12;
    private static final float SMOOTH_WATER_FLAT_RANGE = 0.03f;
    private static final float SMOOTH_WATER_SLOPING_RANGE = 0.25f;

    // Where the water has dropped below the top of the terrain (close to a
    // drop in y level), the shallow edge of the riverbed inside the river is
    // lowered so it stays under at least half a block of water instead of poking out
    // of it: by up to BED_MAX_LOWERING blocks. Nothing outside the river is
    // touched, and the cliffs on the outside of bends are left as they are.
    private static final int BED_MAX_LOWERING = 2;

    // Where the river runs into existing water (a lake or the sea, from the
    // dimension's water level), the river's water surface blends into the
    // level of that water over LAKE_WATER_BLEND blocks, and the riverbed
    // blends into the bed of the existing water over LAKE_BED_BLEND blocks.
    // River columns that are already under the existing water are left
    // untouched.
    private static final float LAKE_WATER_BLEND = 12.0f;
    private static final float LAKE_BED_BLEND = 12.0f;
    // How far out into existing water the river's bed is cut through, and
    // how many blocks it takes the cut to fall one more level, carrying
    // the bed on down towards the bed of the lake.
    private static final float LAKE_CUT_RANGE = 40.0f;
    private static final float LAKE_CUT_FALL = 4.0f;
    // How many blocks the fall takes to build up to its full rate, and how
    // many times the starting levels are smoothed.
    private static final float LAKE_CUT_EASE_IN = 12.0f;
    private static final int LAKE_CUT_SMOOTH_PASSES = 8;
    // The cut eases back to the lake's bed over this many blocks, the
    // ring of lake columns around the cut that is blended with it, and the
    // number of times the cut is smoothed.
    private static final float LAKE_CUT_EASE_OUT = 16.0f;
    private static final float LAKE_CUT_RING = 6.0f;
    private static final int LAKE_CUT_BLEND_PASSES = 6;
    // The cut reaches this many times the river's half width into the water.
    private static final float LAKE_CUT_WIDTH_FACTOR = 6.0f;
    private static final float NO_LAKE = 1.0e9f;

    // The river's water is never lower than the existing water's surface
    // for this many blocks from it, so on gentle ground it comes down to
    // the existing water instead of dipping below it and rising back up.
    // The last LAKE_FLOOR_EASE blocks of that range fade the floor out.
    private static final float LAKE_FLOOR_RANGE = 48.0f;
    private static final float LAKE_FLOOR_EASE = 8.0f;
    private static final float CLIFF_NARROW_RIVER_WIDTH = 14.0f;
    private static final float CLIFF_WIDE_RIVER_WIDTH = 26.0f;

    // Bend strength (half width / bend radius) at which cliffs start to form
    // and at which they are fully formed.
    private static final float CLIFF_BEND_START = 0.04f;
    private static final float CLIFF_BEND_FULL = 0.09f;

    // Where the top of the water is, relative to the surface of the terrain
    // it was carved out of (the top of the blocks that were removed): 0 fills
    // the river right up to the surface, -1 leaves the water one block below
    // it, and so on.
    private static final int WATER_SURFACE_OFFSET = 0;

    // How far around each exported tile (in blocks) the river is analysed.
    // Must be larger than the distance over which one part of the river
    // affects the bed of another; if you see a straight step across the
    // river at a tile edge (multiples of 128), raise it. Every tile works on
    // (128 + 2 x margin) squared columns, so the time and memory of an
    // export grow quickly with it: 64 is fastest, 480 matches tile edges
    // best. It can be set with -Driverlayers.workMargin=N in the
    // .vmoptions file.
    private static final int WORK_MARGIN = Math.max(32, Math.min(1024,
            Integer.getInteger("riverlayers.workMargin", 256)));
    /** How far, and how coarsely, the river's level is worked out beyond a tile. */
    private static final int CUT_FAR_MARGIN = 1024;
    private static final int CUT_FAR_STRIDE = 4;

    // The slope of the sides of a channel the river cuts (about 70 degrees)
    // and how much the face can stick out of it, in blocks.
    private static final float CUT_WALL_SLOPE = 2.75f;
    private static final float CUT_ROUGHNESS = 2.0f;
    /** The walls of a channel with waterfalls: nearly sheer. */
    private static final float WATERFALL_WALL_SLOPE = 5.0f;
    /** How far from a waterfall, in blocks, the waterfall rules reach. */
    private static final int FALL_ZONE_REACH = 12;

    // The steepest the riverbed may be between neighbouring blocks, in blocks
    // of height per block of distance. 1.0 means no step is higher than one
    // block; lower values give a gentler bed (and a shallower one in places).
    private static final float MAXIMUM_BED_SLOPE = 1.0f;

    // Away from the banks the bed may not be steeper than this (at the lowest
    // steepness settings). Bend erosion can leave a wall across the middle of
    // a wide river where two stretches of different bend direction meet;
    // this turns such a wall into a long, gentle slope. Blocks closer to the
    // bank than MID_RIVER_DISTANCE keep the normal limit.
    private static final float MID_RIVER_SLOPE = 0.3f;
    private static final float MID_RIVER_DISTANCE = 6.0f;
    // A high Bank Steepness setting raises this: the slope allowed is the
    // larger of this and steepness / 4 (so 20 allows about 79 degrees).

    // How many times the bed is averaged along the river's flow (without
    // smoothing across its width). Higher is smoother; 0 turns it off.
    private static final int ALONG_RIVER_SMOOTHING_PASSES = 24;

    // The connecting trenches between outer-bend channels are experimental
    // and cut a 5 block wide groove through the bed, which distorts the
    // cross-section. Switch on to experiment with them.
    private static final boolean ENABLE_CONNECTING_TRENCHES = false;

    public RiverLayersLayerExporter(
            Dimension dimension,
            Platform platform,
            ExporterSettings settings,
            RiverLayersLayer layer) {

        super(dimension, platform, settings, layer);

        RiverLayersSettings riverSettings;

        if (settings instanceof RiverLayersSettings) {
            riverSettings = (RiverLayersSettings) settings;
        } else {
            riverSettings = new RiverLayersSettings(layer);
        }

        riverDepth = riverSettings.getRiverDepth();
        riverSteepness = riverSettings.getRiverSteepness();
        bendErosion = riverSettings.getBendErosion();
        smoothWater = riverSettings.getSmoothWater();

        materialRules = riverSettings.getMaterialRules();
        bedOrder = new Integer[materialRules.size()];
        for (int i = 0; i < bedOrder.length; i++) {
            bedOrder[i] = i;
        }
        final List<MaterialRule> bedRules = materialRules;
        java.util.Arrays.sort(bedOrder, (a, b) -> Integer.compare(
                bedRules.get(b).getBankDistance(),
                bedRules.get(a).getBankDistance()));
        conquestLayers = riverSettings.isConquestLayers();
        layeredBanks = riverSettings.isLayeredBanks();
        List<MaterialRule> sortedBankRules =
                new ArrayList<>(riverSettings.getLayeredBankRules());
        sortedBankRules.sort(java.util.Comparator.comparingInt(
                MaterialRule::getBankDistance));
        bankRules = sortedBankRules;
        // The material that reaches furthest sets the edge of the bank.
        bankThickness = sortedBankRules.isEmpty()
                ? riverSettings.getLayeredBankThickness()
                : Math.max(1, sortedBankRules.get(
                sortedBankRules.size() - 1).getBankDistance());
        cutIntoTerrain = riverSettings.isCutIntoTerrain();
        waterfalls = cutIntoTerrain && riverSettings.isWaterfalls();
        conquestWaterfall = waterfalls && riverSettings.isConquestWaterfall();
        waterfallDepth = riverSettings.getWaterfallDepth();
        cutSlope = (float) Math.tan(Math.toRadians(
                riverSettings.getCutAngleDegrees()));
        layersUpToDegrees = riverSettings.getLayersUpToDegrees();
        verticalSlabsFromDegrees =
                Math.max(layersUpToDegrees,
                        riverSettings.getVerticalSlabsFromDegrees());
        useStairs = riverSettings.isUseStairs();
        useVerticalSlabs = riverSettings.isUseVerticalSlabs();

    }

    public int getRiverDepth() {
        return riverDepth;
    }

    public int getRiverSteepness() {
        return riverSteepness;
    }

    public int getBendErosion() {
        return bendErosion;
    }

    @Override
    public Set<Stage> getStages() {
        return EnumSet.of(CARVE, ADD_FEATURES);
    }

    /**
     * The height of the ground in a column, as it is once the river has cut
     * its channel (the same as the dimension's height everywhere else).
     */
    private float heightAt(int x, int y) {

        if (cutIntoTerrain) {
            Float cut = cutHeights.get(columnKey(x, y));

            if (cut != null) {
                return cut;
            }
        }

        return dimension.getHeightAt(x, y);
    }

    private static long columnKey(int x, int y) {
        return ((long) x << 32) ^ (y & 0xffffffffL);
    }

    /** Smooth value noise between 0 and 1, the same for the same place. */
    private static float cutNoise(float x, float y) {

        int ix = (int) Math.floor(x);
        int iy = (int) Math.floor(y);
        float fx = x - ix;
        float fy = y - iy;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);

        float a = cutHash(ix, iy);
        float b = cutHash(ix + 1, iy);
        float c = cutHash(ix, iy + 1);
        float d = cutHash(ix + 1, iy + 1);

        return (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy;
    }

    private static float cutHash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xffff) / 65535.0f;
    }

    /**
     * Works out where the river has to cut into the ground so that it never
     * runs steeper than the maximum slope. The river's own level is the
     * highest surface that stays under the ground and is never steeper than
     * that slope in any direction; the ground beside it is cut away in a
     * steep, roughened V up to where it meets the original ground. The new
     * heights are kept in cutHeights, and the blocks above them in the
     * exported area are cleared.
     */
    private void cutChannel(Rectangle area, Rectangle exportedArea,
            MinecraftWorld minecraftWorld) {

        int width = area.width;
        int height = area.height;

        float[][] ground = new float[width][height];
        boolean[][] river = new boolean[width][height];
        // Columns with real ground. Off the edge of the map there is none,
        // and those columns must never pull the ground down beside them.
        boolean[][] isValid = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                float h = dimension.getHeightAt(area.x + x, area.y + y);
                boolean valid = Float.isFinite(h)
                        && h != -Float.MAX_VALUE;

                ground[x][y] = valid ? h : 0.0f;
                isValid[x][y] = valid;
                river[x][y] = valid && isRiverPainted(area.x + x, area.y + y);
            }
        }

        // The river's level: lowered wherever the ground rises faster than
        // the maximum slope away from any other part of the river.
        float[][] level = new float[width][height];
        for (int x = 0; x < width; x++) {
            level[x] = ground[x].clone();
        }

        sweepSlope(level, river, cutSlope);

        // The level of a stretch of river depends on the lowest part of the
        // river that it runs into, which can be far outside this area. With
        // only the area and its margin to go on, two neighbouring tiles
        // find different lowest points, so their levels differ at the edge
        // between them and leave a sheer drop across the river. So the river
        // is also worked out on a coarse grid that reaches much further
        // (the grid lines up between tiles, so neighbours get the same
        // answer), and a column never sits higher than that gives.
        {
            final int stride = CUT_FAR_STRIDE;
            int gx0 = Math.floorDiv(exportedArea.x - CUT_FAR_MARGIN, stride)
                    * stride;
            int gy0 = Math.floorDiv(exportedArea.y - CUT_FAR_MARGIN, stride)
                    * stride;
            int gw = (exportedArea.width + 2 * CUT_FAR_MARGIN) / stride + 3;
            int gh = (exportedArea.height + 2 * CUT_FAR_MARGIN) / stride + 3;
            float[][] farLevel = new float[gw][gh];
            boolean[][] farRiver = new boolean[gw][gh];
            boolean anyFar = false;

            for (int i = 0; i < gw; i++) {
                for (int j = 0; j < gh; j++) {
                    int wx = gx0 + i * stride;
                    int wy = gy0 + j * stride;
                    float h = dimension.getHeightAt(wx, wy);
                    if (Float.isFinite(h) && h != -Float.MAX_VALUE) {
                        farLevel[i][j] = h;
                        if (isRiverPainted(wx, wy)) {
                            farRiver[i][j] = true;
                            anyFar = true;
                        }
                    }
                }
            }

            if (anyFar) {
                sweepSlope(farLevel, farRiver, cutSlope * stride);

                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
                        if (!river[x][y]) {
                            continue;
                        }
                        int i = Math.round((float) (area.x + x - gx0) / stride);
                        int j = Math.round((float) (area.y + y - gy0) / stride);
                        if (i >= 0 && j >= 0 && i < gw && j < gh
                                && farRiver[i][j]
                                && farLevel[i][j] < level[x][y]) {
                            level[x][y] = farLevel[i][j];
                        }
                    }
                }

                sweepSlope(level, river, cutSlope);
            }
        }

        // Waterfalls: where the river would have to cut deeper under the
        // ground than the limit to keep to the slope, it stays at a terrace
        // no deeper than the limit instead, and drops from one terrace to
        // the next in a sheer step.
        boolean[][] fall = new boolean[width][height];
        long[][] sectionOf = new long[width][height];
        float[][] naturalLevel = new float[width][height];

        // The part of the river the waterfall rules apply to: within reach
        // of a column that really falls. The rest of the river, where it
        // doesn't step down, is cut exactly as if waterfalls were off.
        boolean[][] fallZone = new boolean[width][height];

        if (waterfalls) {

            float step = waterfallDepth;
            int count = width * height;

            // How far each river column is from the bank.
            float[][] bank = new float[width][height];
            java.util.PriorityQueue<float[]> queue =
                    new java.util.PriorityQueue<>(
                    (u, v) -> Float.compare(u[0], v[0]));

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    bank[x][y] = river[x][y] ? Float.POSITIVE_INFINITY : 0;
                    if (!river[x][y]) {
                        queue.add(new float[] {0, x, y});
                    }
                }
            }

            while (!queue.isEmpty()) {

                float[] node = queue.poll();
                int x = (int) node[1];
                int y = (int) node[2];

                if (node[0] > bank[x][y] + 0.001f) {
                    continue;
                }

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                                || nx >= width || ny >= height
                                || !river[nx][ny]) {
                            continue;
                        }

                        float next = node[0]
                                + (dx == 0 || dy == 0 ? 1.0f : 1.41421356f);

                        if (next < bank[nx][ny]) {
                            bank[nx][ny] = next;
                            queue.add(new float[] {next, nx, ny});
                        }
                    }
                }
            }

            // Cross sections of the river: every river column belongs to
            // its nearest point on the middle, so a section runs across the
            // river and the steps between them run along it.
            int[] source = new int[count];
            float[] reach = new float[count];
            java.util.Arrays.fill(source, -1);
            java.util.Arrays.fill(reach, Float.POSITIVE_INFINITY);

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    if (!river[x][y] || !(bank[x][y] > 0)) {
                        continue;
                    }

                    boolean middle = true;

                    for (int dx = -1; dx <= 1 && middle; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if ((dx != 0 || dy != 0) && nx >= 0 && ny >= 0
                                    && nx < width && ny < height
                                    && river[nx][ny]
                                    && bank[nx][ny] > bank[x][y] + 0.01f) {
                                middle = false;
                                break;
                            }
                        }
                    }

                    if (middle) {
                        source[x * height + y] = x * height + y;
                        reach[x * height + y] = 0;
                        queue.add(new float[] {0, x, y});
                    }
                }
            }

            while (!queue.isEmpty()) {

                float[] node = queue.poll();
                int x = (int) node[1];
                int y = (int) node[2];
                int id = x * height + y;

                if (node[0] > reach[id] + 0.001f) {
                    continue;
                }

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                                || nx >= width || ny >= height
                                || !river[nx][ny]) {
                            continue;
                        }

                        float next = node[0]
                                + (dx == 0 || dy == 0 ? 1.0f : 1.41421356f);
                        int nid = nx * height + ny;

                        if (next < reach[nid]) {
                            reach[nid] = next;
                            source[nid] = source[id];
                            queue.add(new float[] {next, nx, ny});
                        }
                    }
                }
            }

            // Per section: the average ground and river level.
            float[] groundSum = new float[count];
            float[] levelSum = new float[count];
            float[] levelMax = new float[count];
            java.util.Arrays.fill(levelMax, -Float.MAX_VALUE);
            int[] members = new int[count];
            float[] lowGround = new float[count];
            java.util.Arrays.fill(lowGround, Float.POSITIVE_INFINITY);

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    int sid = source[x * height + y];

                    if (river[x][y] && sid >= 0) {
                        groundSum[sid] += ground[x][y];
                        levelSum[sid] += level[x][y];
                        levelMax[sid] = Math.max(levelMax[sid], level[x][y]);
                        members[sid]++;

                        // The lowest ground in and around the section: the
                        // water must not stand higher than the ground
                        // beside it, or it sticks out of the terrain.
                        for (int dx = -3; dx <= 3; dx++) {
                            for (int dy = -3; dy <= 3; dy++) {

                                int nx = x + dx;
                                int ny = y + dy;

                                if (nx >= 0 && ny >= 0 && nx < width
                                        && ny < height && isValid[nx][ny]) {
                                    lowGround[sid] = Math.min(
                                            lowGround[sid], ground[nx][ny]);
                                }
                            }
                        }
                    }
                }
            }

            // Each section picks its terrace from its own lowest ground,
            // and that jumps about from one section to the next, so
            // neighbouring sections land on different terraces and the
            // edge of a step comes out as stripes along the river. The
            // figures are smoothed over the sections around each one (the
            // lowest ground is the lowest of them), so the terrace changes
            // once, between two sections, and the step is a straight line
            // across the river.
            float[] smoothGround = new float[count];
            float[] smoothLevel = new float[count];
            float[] smoothLow = new float[count];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    int sid = x * height + y;

                    if (members[sid] == 0) {
                        continue;
                    }

                    float groundTotal = 0;
                    float levelTotal = 0;
                    float lowest = Float.POSITIVE_INFINITY;
                    int near = 0;

                    for (int dx = -SECTION_SMOOTHING; dx <= SECTION_SMOOTHING;
                            dx++) {
                        for (int dy = -SECTION_SMOOTHING;
                                dy <= SECTION_SMOOTHING; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height) {
                                continue;
                            }

                            int other = nx * height + ny;

                            if (members[other] == 0) {
                                continue;
                            }

                            groundTotal += groundSum[other] / members[other];
                            levelTotal += levelSum[other] / members[other];
                            lowest = Math.min(lowest, lowGround[other]);
                            near++;
                        }
                    }

                    smoothGround[sid] = groundTotal / near;
                    smoothLevel[sid] = levelTotal / near;
                    smoothLow[sid] = lowest;
                }
            }

            // The sections' edges follow the middle of the river and
            // wander by a block, which put a zigzag in the edge of a step.
            // The step is decided per column from these figures blurred
            // across the columns, so its edge is a smooth line.
            float[][][] field = new float[4][width][height];
            boolean[][] inField = new boolean[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    int sid = source[x * height + y];

                    if (river[x][y] && sid >= 0 && members[sid] > 0) {
                        inField[x][y] = true;
                        field[0][x][y] = smoothGround[sid];
                        field[1][x][y] = smoothLevel[sid];
                        field[2][x][y] = smoothLow[sid];
                        field[3][x][y] = levelMax[sid];
                    }
                }
            }

            for (int pass = 0; pass < 4; pass++) {
                for (int f = 0; f < 4; f++) {

                    float[][] blurred = new float[width][height];

                    for (int x = 0; x < width; x++) {
                        for (int y = 0; y < height; y++) {

                            if (!inField[x][y]) {
                                continue;
                            }

                            float sum = 0.0f;
                            int near = 0;

                            for (int dx = -2; dx <= 2; dx++) {
                                for (int dy = -2; dy <= 2; dy++) {

                                    int nx = x + dx;
                                    int ny = y + dy;

                                    if (nx >= 0 && ny >= 0 && nx < width
                                            && ny < height
                                            && inField[nx][ny]) {
                                        sum += field[f][nx][ny];
                                        near++;
                                    }
                                }
                            }

                            blurred[x][y] = sum / near;
                        }
                    }

                    field[f] = blurred;
                }
            }

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    int sid = source[x * height + y];

                    if (!river[x][y] || sid < 0 || !inField[x][y]) {
                        continue;
                    }

                    float meanGround = field[0][x][y];
                    float meanLevel = field[1][x][y];
                    float blurLow = field[2][x][y];
                    float blurMax = field[3][x][y];

                    if (meanLevel >= meanGround - step) {
                        continue;
                    }

                    // The terrace is a multiple of the step at or under the
                    // lowest ground in and around the section, so the
                    // water never stands higher than the ground beside it,
                    // and it stays the same until the ground has fallen by
                    // a whole step.
                    float terrace = step * (float) Math.floor(
                            blurLow / step);

                    // On steep ground the lowest ground around the section
                    // can be many steps below the section's own, and the
                    // terrace would cut far deeper than the limit. It is
                    // never deeper than one step under the section's own
                    // ground.
                    terrace = Math.max(terrace, step * (float) Math.ceil(
                            (meanGround - step) / step));

                    // Every column of the section takes one level (the terrace,
                    // or the section's highest natural level if that is
                    // higher), so the water of a fall is one flat sheet and the edge of the step
                    // is one line, with no raised columns in it.
                    // Never lower than a column's own natural level: the
                    // bed under it was cut for that level and would be
                    // left dry.
                    if (terrace > meanLevel) {
                        naturalLevel[x][y] = level[x][y];
                        level[x][y] = Math.max(terrace, blurMax);
                        fall[x][y] = true;
                        // A step is the columns at one level, however the
                        // river's sections happen to cut across it.
                        sectionOf[x][y] = 1000000L
                                + Math.round(level[x][y] * 8.0f);
                    }
                }
            }

            // A terrace that stands only a little above the natural water
            // beside it (a section that just missed the limit) would make
            // a small raised patch of water, not a waterfall: those
            // columns keep the natural level.
            for (int pass = 0; pass < 8; pass++) {

                // Columns at one level that touch make one patch. A patch
                // is given back its natural level whole or not at all, so
                // the edge of a fall never has single columns sticking out
                // of it, and a small patch somewhere along the river can
                // never take the terrace away from a long stretch of the
                // river elsewhere that happens to share its level.
                int[][] patch = new int[width][height];
                int patches = 0;
                java.util.ArrayDeque<int[]> flood = new java.util.ArrayDeque<>();

                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {

                        if (!fall[x][y] || patch[x][y] != 0) {
                            continue;
                        }

                        patches++;
                        patch[x][y] = patches;
                        flood.add(new int[] {x, y});

                        while (!flood.isEmpty()) {

                            int[] at = flood.poll();

                            for (int dx = -1; dx <= 1; dx++) {
                                for (int dy = -1; dy <= 1; dy++) {

                                    int nx = at[0] + dx;
                                    int ny = at[1] + dy;

                                    if (nx >= 0 && ny >= 0 && nx < width
                                            && ny < height && fall[nx][ny]
                                            && patch[nx][ny] == 0
                                            && sectionOf[nx][ny]
                                            == sectionOf[x][y]) {
                                        patch[nx][ny] = patches;
                                        flood.add(new int[] {nx, ny});
                                    }
                                }
                            }
                        }
                    }
                }

                java.util.HashSet<Long> give = new java.util.HashSet<>();

                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {

                        if (!fall[x][y]) {
                            continue;
                        }

                        for (int dx = -1; dx <= 1; dx++) {
                            for (int dy = -1; dy <= 1; dy++) {

                                int nx = x + dx;
                                int ny = y + dy;

                                if ((dx == 0 && dy == 0) || nx < 0
                                        || ny < 0 || nx >= width
                                        || ny >= height || !river[nx][ny]
                                        || fall[nx][ny]) {
                                    continue;
                                }

                                float drop = level[x][y] - level[nx][ny];

                                if (drop > 0.0f && drop < 2.0f) {
                                    give.add((long) patch[x][y]);
                                }
                            }
                        }
                    }
                }

                if (give.isEmpty()) {
                    break;
                }

                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
                        if (fall[x][y] && give.contains((long) patch[x][y])) {
                            level[x][y] = naturalLevel[x][y];
                            fall[x][y] = false;
                            sectionOf[x][y] = 0L;
                        }
                    }
                }
            }
        }

        // A terrace never stands above the ground at the edge of the river
        // beside it: a flat sheet of water would stick out of the lower
        // bank, or pour out where the terrain curves away. A patch that
        // does is taken down to its lowest bank (never below its own
        // natural water).
        if (waterfalls) {
            for (int pass = 0; pass < 4; pass++) {

                int[][] patch = new int[width][height];
                java.util.ArrayList<int[]> cells = new java.util.ArrayList<>();
                java.util.ArrayList<Integer> starts = new java.util.ArrayList<>();
                java.util.ArrayDeque<int[]> flood = new java.util.ArrayDeque<>();

                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {

                        if (!fall[x][y] || patch[x][y] != 0) {
                            continue;
                        }

                        starts.add(cells.size());
                        int id = starts.size();
                        patch[x][y] = id;
                        flood.add(new int[] {x, y});

                        while (!flood.isEmpty()) {

                            int[] at = flood.poll();
                            cells.add(at);

                            for (int dx = -1; dx <= 1; dx++) {
                                for (int dy = -1; dy <= 1; dy++) {

                                    int nx = at[0] + dx;
                                    int ny = at[1] + dy;

                                    if (nx >= 0 && ny >= 0 && nx < width
                                            && ny < height && fall[nx][ny]
                                            && patch[nx][ny] == 0
                                            && sectionOf[nx][ny]
                                            == sectionOf[x][y]) {
                                        patch[nx][ny] = id;
                                        flood.add(new int[] {nx, ny});
                                    }
                                }
                            }
                        }
                    }
                }

                starts.add(cells.size());
                boolean lowered = false;

                for (int k = 0; k + 1 < starts.size(); k++) {

                    float top = level[cells.get(starts.get(k))[0]]
                            [cells.get(starts.get(k))[1]];
                    float natural = -Float.MAX_VALUE;
                    float lowestBank = Float.POSITIVE_INFINITY;

                    for (int i = starts.get(k); i < starts.get(k + 1); i++) {

                        int x = cells.get(i)[0];
                        int y = cells.get(i)[1];
                        natural = Math.max(natural, naturalLevel[x][y]);

                        for (int dx = -1; dx <= 1; dx++) {
                            for (int dy = -1; dy <= 1; dy++) {

                                int nx = x + dx;
                                int ny = y + dy;

                                if (nx >= 0 && ny >= 0 && nx < width
                                        && ny < height && isValid[nx][ny]
                                        && !river[nx][ny]) {
                                    lowestBank = Math.min(lowestBank,
                                            ground[nx][ny]);
                                }
                            }
                        }
                    }

                    // One flat sheet of water can't stand higher than the
                    // lowest ground along its edge: the water would pour
                    // out where the terrain curves away from it.
                    float lower = Math.max(
                            (float) Math.floor(lowestBank), natural);

                    if (lowestBank < top - 1.0f && lower < top - 0.5f) {
                        for (int i = starts.get(k); i < starts.get(k + 1);
                                i++) {

                            int x = cells.get(i)[0];
                            int y = cells.get(i)[1];
                            level[x][y] = lower;
                            sectionOf[x][y] = 1000000L
                                    + Math.round(lower * 8.0f);
                        }

                        lowered = true;
                    }
                }

                if (!lowered) {
                    break;
                }
            }
        }

        if (waterfalls) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    if (!fall[x][y]) {
                        continue;
                    }

                    for (int dx = -FALL_ZONE_REACH; dx <= FALL_ZONE_REACH;
                            dx++) {
                        for (int dy = -FALL_ZONE_REACH;
                                dy <= FALL_ZONE_REACH; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx >= 0 && ny >= 0 && nx < width
                                    && ny < height && river[nx][ny]) {
                                fallZone[nx][ny] = true;
                            }
                        }
                    }
                }
            }
        }

        boolean[][] frozenRiver = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                frozenRiver[x][y] = river[x][y] && fallZone[x][y];
            }
        }

        // The ground beside the river: a steep V rising from the river's
        // level, cut only where the ground is higher than that.
        float[][] wall = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                wall[x][y] = river[x][y] ? level[x][y] : ground[x][y];
            }
        }

        sweepSlope(wall, isValid, CUT_WALL_SLOPE, waterfalls ? frozenRiver : null);

        // Where the water falls, the ground beside the fall is held up to
        // the level of the water it falls from, so the fall is flush with
        // the terrain and doesn't stand out of the channel.
        float[][] dropTop = new float[width][height];

        for (int x = 0; x < width; x++) {
            java.util.Arrays.fill(dropTop[x], -Float.MAX_VALUE);
        }

        if (waterfalls) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    if (!river[x][y]) {
                        continue;
                    }

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if ((dx != 0 || dy != 0) && nx >= 0 && ny >= 0
                                    && nx < width && ny < height
                                    && river[nx][ny] && fall[nx][ny]
                                    && sectionOf[nx][ny] != sectionOf[x][y]
                                    && level[nx][ny] - level[x][y] >= 1.0f) {
                                dropTop[x][y] = Math.max(dropTop[x][y],
                                        level[nx][ny]);
                            }
                        }
                    }
                }
            }
        }

        // The level of the nearest part of the river to every column, and
        // how far away it is. The walls are cut by it, so at a waterfall
        // each side of the channel rises from its own level of the river,
        // and where the two meet there is a straight wall level with the
        // fall. It also says how much of a rise the wall has, for roughening.
        float[][] nearLevel = new float[width][height];
        float[][] nearDistance = new float[width][height];
        boolean[][] nearZone = new boolean[width][height];

        // With waterfalls the walls are one continuous surface: the level
        // they rise from is the highest level of the river within a few
        // blocks along it, smoothed, so it follows the steps of the water
        // from above without stepping at each one. It is never lower than
        // the water beside it.
        float[][] envelope = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                envelope[x][y] = river[x][y]
                        ? Math.max(level[x][y], dropTop[x][y]) : ground[x][y];
            }
        }

        if (waterfalls) {

            final int reachBlocks = 5;
            float[][] raised = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    raised[x][y] = envelope[x][y];

                    if (!river[x][y] || !fallZone[x][y]) {
                        continue;
                    }

                    for (int dx = -reachBlocks; dx <= reachBlocks; dx++) {
                        for (int dy = -reachBlocks; dy <= reachBlocks; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx >= 0 && ny >= 0 && nx < width
                                    && ny < height && river[nx][ny]) {
                                raised[x][y] = Math.max(raised[x][y],
                                        envelope[nx][ny]);
                            }
                        }
                    }
                }
            }

            envelope = raised;

            for (int pass = 0; pass < 4; pass++) {

                float[][] blurred = new float[width][height];

                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {

                        blurred[x][y] = envelope[x][y];

                        if (!river[x][y] || !fallZone[x][y]) {
                            continue;
                        }

                        float sum = 0.0f;
                        int count = 0;

                        for (int dx = -1; dx <= 1; dx++) {
                            for (int dy = -1; dy <= 1; dy++) {

                                int nx = x + dx;
                                int ny = y + dy;

                                if (nx >= 0 && ny >= 0 && nx < width
                                        && ny < height && river[nx][ny]) {
                                    sum += envelope[nx][ny];
                                    count++;
                                }
                            }
                        }

                        blurred[x][y] = sum / count;
                    }
                }

                envelope = blurred;
            }
        }
        {
            java.util.PriorityQueue<float[]> nearQueue =
                    new java.util.PriorityQueue<>(
                    (u, v) -> Float.compare(u[0], v[0]));

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    nearLevel[x][y] = ground[x][y];
                    nearDistance[x][y] = Float.POSITIVE_INFINITY;

                    if (river[x][y]) {
                        // The column the water falls through counts as
                        // the level it falls from, so the face of the
                        // channel meets the water's front face.
                        nearLevel[x][y] = waterfalls ? envelope[x][y]
                                : level[x][y];
                        nearZone[x][y] = fallZone[x][y];
                        nearDistance[x][y] = 0;
                        nearQueue.add(new float[] {0, x, y});
                    }
                }
            }

            while (!nearQueue.isEmpty()) {

                float[] node = nearQueue.poll();
                int x = (int) node[1];
                int y = (int) node[2];

                if (node[0] > nearDistance[x][y] + 0.001f) {
                    continue;
                }

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                                || nx >= width || ny >= height
                                || !isValid[nx][ny] || river[nx][ny]) {
                            continue;
                        }

                        float next = node[0]
                                + (dx == 0 || dy == 0 ? 1.0f : 1.41421356f);

                        if (next < nearDistance[nx][ny] && next < 80.0f) {
                            nearDistance[nx][ny] = next;
                            nearLevel[nx][ny] = nearLevel[x][y];
                            nearZone[nx][ny] = nearZone[x][y];
                            nearQueue.add(new float[] {next, nx, ny});
                        }
                    }
                }
            }

            if (waterfalls) {
                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
                        if (isValid[x][y] && !river[x][y]
                                && nearZone[x][y]
                                && nearDistance[x][y] < 80.0f) {
                            wall[x][y] = Math.min(ground[x][y],
                                    nearLevel[x][y] + WATERFALL_WALL_SLOPE
                                    * nearDistance[x][y]);
                        }
                    }
                }
            }
        }

        if (waterfalls) {
            // The ground right beside the river is never lower than the
            // river's level there, so the water can't spill out at a step.
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    if (river[x][y] || !isValid[x][y]) {
                        continue;
                    }

                    float most = -Float.MAX_VALUE;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx >= 0 && ny >= 0 && nx < width
                                    && ny < height && river[nx][ny]
                                    && fallZone[nx][ny]) {
                                most = Math.max(most,
                                        Math.max(level[nx][ny],
                                        dropTop[nx][ny]));
                            }
                        }
                    }

                    if (most > wall[x][y]) {
                        wall[x][y] = Math.min(most, ground[x][y]);
                    }
                }
            }
        }

        float[][] resultHeight = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                int worldX = area.x + x;
                int worldY = area.y + y;
                float result;

                if (!isValid[x][y]) {
                    resultHeight[x][y] = Float.NaN;
                    continue;
                }

                if (river[x][y]) {
                    result = level[x][y];


                    if (fallZone[x][y]) {
                        fallZoneColumns.add(columnKey(worldX, worldY));
                    }

                    if (fall[x][y]) {
                        fallLevels.put(columnKey(worldX, worldY), result);
                        fallSections.put(columnKey(worldX, worldY),
                                sectionOf[x][y]);
                    }
                } else {
                    // Roughen the face: the further up the wall, the more
                    // it can stick out, so it reads as eroded rock and not a
                    // ramp. Never below the V.
                    float rise = Math.max(0.0f, wall[x][y] - nearLevel[x][y]);
                    float amount = Math.min(CUT_ROUGHNESS, rise * 0.3f);
                    float noise = 0.65f * cutNoise(worldX / 2.5f,
                            worldY / 2.5f)
                            + 0.35f * cutNoise(worldX / 1.0f + 31.0f,
                            worldY / 1.0f + 17.0f);

                    result = Math.min(ground[x][y],
                            wall[x][y] + noise * amount);
                }

                resultHeight[x][y] = result;
            }
        }

        // No overhangs: going away from the river, a column is never lower
        // than a column nearer the river, so every face leans back.
        java.util.List<int[]> byDistance = new java.util.ArrayList<>();

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (isValid[x][y] && !river[x][y]
                        && nearDistance[x][y] < 80.0f) {
                    byDistance.add(new int[] {x, y});
                }
            }
        }

        byDistance.sort((a, b) -> Float.compare(
                nearDistance[a[0]][a[1]], nearDistance[b[0]][b[1]]));

        for (int[] c : byDistance) {
            float most = resultHeight[c[0]][c[1]];

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {

                    int nx = c[0] + dx;
                    int ny = c[1] + dy;

                    if ((dx != 0 || dy != 0) && nx >= 0 && ny >= 0
                            && nx < width && ny < height && isValid[nx][ny]
                            && nearDistance[nx][ny] < nearDistance[c[0]][c[1]]
                            && !Float.isNaN(resultHeight[nx][ny])) {
                        most = Math.max(most, resultHeight[nx][ny]);
                    }
                }
            }

            resultHeight[c[0]][c[1]] = Math.min(ground[c[0]][c[1]], most);
        }

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (isValid[x][y]
                        && resultHeight[x][y] < ground[x][y] - 0.01f) {
                    cutHeights.put(columnKey(area.x + x, area.y + y),
                            resultHeight[x][y]);
                }
            }
        }

        // Clear the blocks above the new ground, and turn the soil the
        // channel leaves exposed into rock.
        Material air = Material.get("minecraft:air");
        Material stone = Material.get("minecraft:stone");

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX++) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                Float cut = cutHeights.get(columnKey(worldX, worldY));

                if (cut == null) {
                    continue;
                }

                int x = worldX - area.x;
                int y = worldY - area.y;
                int oldTop = blockLevel(ground[x][y]);
                int newTop = blockLevel(cut);

                for (int z = Math.max(newTop + 1,
                        minecraftWorld.getMinHeight());
                        z <= Math.min(oldTop + 4,
                        minecraftWorld.getMaxHeight() - 1); z++) {
                    minecraftWorld.setMaterialAt(worldX, worldY, z, air);
                }

                if (!river[x][y]) {
                    for (int z = newTop; z >= newTop - 2
                            && z >= minecraftWorld.getMinHeight(); z--) {

                        Material block = minecraftWorld.getMaterialAt(
                                worldX, worldY, z);

                        if (block != null && block.isNamedOneOf(
                                "minecraft:grass_block", "minecraft:dirt",
                                "minecraft:coarse_dirt", "minecraft:podzol",
                                "minecraft:mycelium", "minecraft:dirt_path",
                                "minecraft:rooted_dirt", "minecraft:farmland",
                                "minecraft:mud", "minecraft:moss_block")) {
                            minecraftWorld.setMaterialAt(
                                    worldX, worldY, z, stone);
                        }
                    }
                }
            }
        }

    }

    /**
     * Lowers heights so that no column is higher than a neighbour plus the
     * slope times the distance. It only runs through the columns that are
     * active (the river's own level, or every column that has ground).
     */
    private static void sweepSlope(float[][] values, boolean[][] active,
            float slope) {
        sweepSlope(values, active, slope, null);
    }

    /** As above, but columns that are frozen are never lowered. */
    private static void sweepSlope(float[][] values, boolean[][] active,
            float slope, boolean[][] frozen) {

        int width = values.length;
        int height = values[0].length;
        int[][] forward = {{-1, 0}, {0, -1}, {-1, -1}, {1, -1}};
        int[][] backward = {{1, 0}, {0, 1}, {1, 1}, {-1, 1}};

        for (int iteration = 0; iteration < 60; iteration++) {

            boolean changed = false;

            for (int pass = 0; pass < 2; pass++) {

                int[][] offsets = pass == 0 ? forward : backward;

                for (int i = 0; i < width; i++) {
                    for (int j = 0; j < height; j++) {

                        int x = pass == 0 ? i : width - 1 - i;
                        int y = pass == 0 ? j : height - 1 - j;

                        if (!active[x][y]
                                || (frozen != null && frozen[x][y])) {
                            continue;
                        }

                        for (int[] offset : offsets) {

                            int nx = x + offset[0];
                            int ny = y + offset[1];

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height || !active[nx][ny]) {
                                continue;
                            }

                            float distance = offset[0] != 0 && offset[1] != 0
                                    ? 1.41421356f : 1.0f;
                            float allowed = values[nx][ny]
                                    + slope * distance;

                            if (allowed < values[x][y] - 0.001f) {
                                values[x][y] = allowed;
                                changed = true;
                            }
                        }
                    }
                }
            }

            if (!changed) {
                break;
            }
        }
    }

    @Override
    public List<Fixup> carve(
            Rectangle area,
            Rectangle exportedArea,
            MinecraftWorld minecraftWorld) {

        long start = System.nanoTime();

        try {
            return carveTiming(area, exportedArea, minecraftWorld);
        } finally {
            logTiming("carve", exportedArea, start);
        }
    }

    @Override
    public List<Fixup> addFeatures(
            Rectangle area,
            Rectangle exportedArea,
            MinecraftWorld minecraftWorld) {

        long start = System.nanoTime();

        try {
            return addFeaturesTiming(area, exportedArea, minecraftWorld);
        } finally {
            logTiming("addFeatures", exportedArea, start);
        }
    }

    private static final boolean TIMING_LOG =
            !Boolean.getBoolean("riverlayers.noTiming");

    /** One line for each tile with the time it took, in riverlayers-timing.txt in the user's home folder. */
    private static synchronized void logTiming(String what,
            Rectangle exportedArea, long start) {

        if (!TIMING_LOG) {
            return;
        }

        try (java.io.FileWriter out = new java.io.FileWriter(
                new java.io.File(System.getProperty("user.home"),
                        "riverlayers-timing.txt"), true)) {
            out.write(java.time.LocalTime.now() + " " + what + " "
                    + exportedArea.x + "," + exportedArea.y + " "
                    + exportedArea.width + "x" + exportedArea.height + " "
                    + (System.nanoTime() - start) / 1000000 + " ms thread "
                    + Thread.currentThread().getName() + System.lineSeparator());
        } catch (java.io.IOException | RuntimeException e) {
            // Timing is only a help; never stops an export.
        }
    }

    private List<Fixup> carveTiming(
            Rectangle area,
            Rectangle exportedArea,
            MinecraftWorld minecraftWorld) {

        // WorldPainter exports the map one tile at a time, and only gives us
        // a small margin around each tile. The riverbed depends on the shape
        // of the river a long way around each block (bank distances,
        // smoothing along the river, bend detection), so with a small margin
        // each tile sees a slightly different river than its neighbour and
        // the bed doesn't line up at the tile edges, leaving a straight
        // cliff across the river. So we work on our own, much larger area
        // around the tile and only write the blocks inside the tile. The
        // dimension can be read anywhere, so both sides of a tile edge now
        // see (almost) the same river and end up with the same bed.
        area = new Rectangle(
                exportedArea.x - WORK_MARGIN,
                exportedArea.y - WORK_MARGIN,
                exportedArea.width + 2 * WORK_MARGIN,
                exportedArea.height + 2 * WORK_MARGIN);

        if (cutIntoTerrain) {
            cutChannel(area, exportedArea, minecraftWorld);
        }

        BitSet filledColumns = new BitSet(
                exportedArea.width * exportedArea.height);
        carvedColumns.put(regionKey(exportedArea), filledColumns);

        int paintedInArea = 0;
        int paintedInExportedArea = 0;

        for (int x = area.x; x < area.x + area.width; x++) {
            for (int y = area.y; y < area.y + area.height; y++) {

                if (isRiverPainted(x, y)) {
                    paintedInArea++;

                    if (exportedArea.contains(x, y)) {
                        paintedInExportedArea++;
                    }
                }
            }
        }


        float[][] distances = calculateDistanceField(area);

        float[][] centreDistances =
                smoothCentreDistanceField(
                        area,
                        distances,
                        calculateCentreDistanceField(area, distances));
        int[][] connectedRiverIds = calculateConnectedRiverIds(area);

        float[][][] bendInfoField = bendErosion > 0
                ? calculateSmoothRiverBendInfo(
                area, distances, connectedRiverIds)
                : null;

        float minimumDistance = Float.POSITIVE_INFINITY;
        float maximumDistance = 0;

        for (int x = 0; x < area.width; x++) {
            for (int y = 0; y < area.height; y++) {

                if (isRiverPainted(area.x + x, area.y + y)
                        && distances[x][y] > 0
                        && distances[x][y] < Float.POSITIVE_INFINITY) {

                    minimumDistance = Math.min(
                            minimumDistance, distances[x][y]);

                    maximumDistance = Math.max(
                            maximumDistance, distances[x][y]);
                }
            }
        }

        int unassignedBlocks = 0;
        float minimumCentreDistance = Float.POSITIVE_INFINITY;
        float maximumCentreDistance = 0;

        for (int x = 0; x < area.width; x++) {
            for (int y = 0; y < area.height; y++) {

                if (isRiverPainted(area.x + x, area.y + y)) {

                    float distance = centreDistances[x][y];

                    if (distance < 0) {
                        unassignedBlocks++;
                    } else {
                        minimumCentreDistance = Math.min(
                                minimumCentreDistance, distance);

                        maximumCentreDistance = Math.max(
                                maximumCentreDistance, distance);
                    }
                }
            }
        }



        float[][] baseBedDepths = new float[area.width][area.height];
        float[][] bendDepthAdjustments = new float[area.width][area.height];
        // Calculate the original riverbed and the additional
// depth created by bend erosion separately.
        for (int x = 0; x < area.width; x++) {
            for (int y = 0; y < area.height; y++) {

                int worldX = area.x + x;
                int worldY = area.y + y;

                if (!isRiverPainted(worldX, worldY)) {
                    continue;
                }

                float distanceToBank = distances[x][y];
                float distanceToCentre = centreDistances[x][y];

                if (distanceToCentre < 0) {
                    continue;
                }

                float originalDepth = calculateRiverbedDepth(
                        distanceToBank,
                        distanceToCentre);

                float modifiedDepth = originalDepth;

                if (bendErosion > 0) {
                    modifiedDepth = applyBendErosion(
                            originalDepth,
                            distanceToBank,
                            distanceToCentre,
                            bendInfoField[0][x][y],
                            bendInfoField[1][x][y]);
                }

                baseBedDepths[x][y] = originalDepth;
                bendDepthAdjustments[x][y] =
                        modifiedDepth - originalDepth;
            }
        }

        // Smooth only the additional bend erosion along the river.
// Preserve the original U-shaped riverbed profile.
        // Combine the original bed and bend erosion, then gently
// smooth the complete riverbed across and along the channel.
        float[][] finalBedDepths = new float[area.width][area.height];

        for (int x = 0; x < area.width; x++) {
            for (int y = 0; y < area.height; y++) {
                finalBedDepths[x][y] = baseBedDepths[x][y]
                        + bendDepthAdjustments[x][y];
            }
        }

        // Even out the bed along the river first (this removes pockets and
        // ridges without flattening the shape across the channel), then
        // give the whole bed a final light smoothing.
        finalBedDepths = smoothBedDepthAlongRiver(
                area,
                finalBedDepths,
                distances,
                connectedRiverIds);

        finalBedDepths = smoothWholeRiverbed(
                area,
                finalBedDepths,
                connectedRiverIds);

        // Finally, make sure no steep edges are left in the bed itself,
        // for example where the deep side swaps from one bank to the other
        // between two bends.
        finalBedDepths = limitBedSlopes(
                area,
                finalBedDepths,
                connectedRiverIds,
                distances);

        // Round off the steep ends of the inner bends and lower the bumps
        // between the deep part of one bend and the next.
        finalBedDepths = fillBedBumps(area, finalBedDepths, connectedRiverIds);

        // The bed rises to the ground at the edge of the river (where the
        // layer block next to the bank's block is 7/8 high) and deepens
        // gradually from there, whatever the smoothing above did. The
        // outside of bends keeps its cliffs.
        for (int x = 0; x < area.width; x++) {
            for (int y = 0; y < area.height; y++) {

                if (!isRiverPainted(area.x + x, area.y + y)) {
                    continue;
                }

                float bankDistance = distances[x][y];
                float centreDistance = centreDistances[x][y];

                if (bankDistance <= 0.0f || centreDistance <= 1.5f) {
                    continue;
                }

                // High steepness squeezes the ramp up from the bank, so the
                // bed drops steeply near the edge and is flat further in.
                float ramp = Math.max(1.5f, (centreDistance - 1.0f)
                        / steepnessSqueeze());
                float weight = smoothStep(0.0f, 1.0f,
                        clamp01((bankDistance - 1.0f) / ramp));

                if (bendInfoField != null) {
                    float cliff = smoothStep(CLIFF_BEND_START,
                            CLIFF_BEND_FULL, bendInfoField[0][x][y])
                            * smoothStep(0.15f, 0.6f,
                            -bendInfoField[1][x][y])
                            * (bendErosion / 10.0f);
                    weight = weight + (1.0f - weight) * clamp01(cliff);
                }

                finalBedDepths[x][y] *= weight;
            }
        }

        // Break the tall cliff on the outside of each bend into ledges. This
        // runs after the slope limit on purpose: the ledges are meant to be
        // steeper than the rest of the bed.
        if (bendErosion > 0) {
            finalBedDepths = staggerOuterBendCliffs(
                    area,
                    finalBedDepths,
                    distances,
                    centreDistances,
                    bendInfoField,
                    connectedRiverIds);
        }

// Find and pair the endpoints of the outer-bend channels.
        List<BendEndpoint[]> bendEndpointPairs = new ArrayList<>();
        if (bendErosion > 0 && ENABLE_CONNECTING_TRENCHES) {
            List<BendEndpoint> bendEndpoints = findBendEndpoints(
                    area,
                    distances,
                    connectedRiverIds,
                    bendInfoField,
                    baseBedDepths,
                    bendDepthAdjustments,
                    finalBedDepths
            );

            bendEndpointPairs = pairBendEndpoints(bendEndpoints);
        }

        float[][] connectingTrenchFloorY =
                new float[area.width][area.height];

        for (int x = 0; x < area.width; x++) {
            java.util.Arrays.fill(
                    connectingTrenchFloorY[x],
                    Float.NaN);
        }

        for (BendEndpoint[] pair : bendEndpointPairs) {

            List<int[]> path = traceCentrelinePath(
                    pair[0],
                    pair[1],
                    area,
                    distances,
                    centreDistances,
                    connectedRiverIds);
            path = smoothCentrelinePath(path, area, connectedRiverIds);

            if (path.size() < 2) {
                continue;
            }

            float startFloorY = pair[0].floorY;
            float endFloorY = pair[1].floorY;

            for (int i = 0; i < path.size(); i++) {

                int[] point = path.get(i);

                int localX = point[0] - area.x;
                int localY = point[1] - area.y;

                if (localX < 0 || localX >= area.width
                        || localY < 0 || localY >= area.height) {
                    continue;
                }

                float progress = (float) i / (path.size() - 1);

                float floorY = startFloorY
                        + (endFloorY - startFloorY) * progress;

// Widen the connecting trench to five blocks.
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {

                        int trenchX = localX + dx;
                        int trenchY = localY + dy;

                        if (trenchX < 0 || trenchX >= area.width
                                || trenchY < 0 || trenchY >= area.height) {
                            continue;
                        }

                        if (!isRiverPainted(
                                area.x + trenchX,
                                area.y + trenchY)) {
                            continue;
                        }

                        connectingTrenchFloorY[trenchX][trenchY] = floorY;
                    }
                }
            }
        }

        // With smooth water on, the height of the water surface in every
        // river column, in eighths of a block.
        float[][][] lake = calculateExistingWater(area,
                detectWaterTopOffset(exportedArea, minecraftWorld));

        float[][] waterSurface = smoothWater > 0
                ? calculateWaterSurface(area, smoothWater, lake, distances) : null;

        float minimumBedDepth = Float.POSITIVE_INFINITY;
        float maximumBedDepth = 0;
        int columnsWithNoBlocksRemoved = 0;

        Material air = Material.get("minecraft:air");
        Material water = Material.WATER;

        // The final level of the bed in each river column that was carved.
        final int NO_CUT = Integer.MIN_VALUE;
        int[][] carvedBedZ = new int[area.width][area.height];
        float[][] bedFrac = new float[area.width][area.height];
        float[][] bedSurface = new float[area.width][area.height];
        int[][] waterTopArray = new int[area.width][area.height];
        boolean[][] waterFullArray = new boolean[area.width][area.height];
        float[][] waterLevelArray = new float[area.width][area.height];

        for (int[] column : carvedBedZ) {
            java.util.Arrays.fill(column, NO_CUT);
        }

        // Now carve using the smoothed depths.
        for (int x = 0; x < area.width; x++) {
            for (int y = 0; y < area.height; y++) {

                int worldX = area.x + x;
                int worldY = area.y + y;

                if (!isRiverPainted(worldX, worldY)) {
                    continue;
                }

                // Columns in the margin around the exported area are worked
                // out too (so the lake cut can see rivers just across the
                // edge) but nothing is written to them.
                boolean inside = exportedArea.contains(worldX, worldY);

                // Already under existing water (a lake or the sea): leave it
                // exactly as it is.
                if (lake[0][x][y] <= 0.0f) {
                    continue;
                }

                float bedDepth = finalBedDepths[x][y];

                bedDepth = Math.max(0.0f, Math.min(riverDepth, bedDepth));

                minimumBedDepth = Math.min(minimumBedDepth, bedDepth);
                maximumBedDepth = Math.max(maximumBedDepth, bedDepth);

                float terrainHeight = heightAt(worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                // The level of the top block of the terrain, rounded the same
                // way WorldPainter rounds it when it builds the terrain, so
                // the water steps up and down in exactly the same places
                // as the ground does.
                int surfaceZ = blockLevel(terrainHeight);

                // Beside the sheer walls of a waterfall the bed goes down
                // to the wall, with no shelf of bed at the level of the
                // water along its foot.
                if (waterfalls && bedDepth < 2.0f
                        && fallZoneColumns.contains(
                        columnKey(worldX, worldY))) {

                    boolean wall = false;

                    for (int dx = -1; dx <= 1 && !wall; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = worldX + dx;
                            int ny = worldY + dy;

                            if ((dx != 0 || dy != 0)
                                    && !isRiverPainted(nx, ny)
                                    && heightAt(nx, ny) >= terrainHeight
                                    + 1.5f) {
                                wall = true;
                                break;
                            }
                        }
                    }

                    if (wall) {
                        bedDepth = Math.min((float) riverDepth, 2.0f);
                    }
                }

                // The top of the smooth bed. At the edge of the river it is
                // 7/8 up the ground block's level (a layer block with 7
                // layers beside the bank's block), and the depth takes it
                // down from there; further in it follows the terrain's own
                // height so it stays smooth on sloping ground.
                float edgeTop = surfaceZ + 0.875f;
                float edgeWeight = 1.0f - smoothStep(0.0f, 2.0f, bedDepth);
                float smoothTop = (terrainHeight + 1.0f - bedDepth)
                        + (edgeTop - (terrainHeight + 1.0f)) * edgeWeight;
                smoothTop = Math.min(smoothTop, edgeTop);

                // The solid bed is the whole blocks under that, and layer
                // blocks go on top of it.
                int bedZ = (int) Math.floor(smoothTop) - 1;
                final int firstBedZ = bedZ;

// Blend the connecting trench into the existing riverbed.
                if (Float.isFinite(connectingTrenchFloorY[x][y])) {

                    int trenchBedZ = (int) Math.floor(
                            connectingTrenchFloorY[x][y]);

                    float blend = 0.5f;

                    bedZ = (int) Math.floor(
                            bedZ + (trenchBedZ - bedZ) * blend);
                }
                if (bedZ >= surfaceZ) {
                    columnsWithNoBlocksRemoved++;
                }

                // Next to existing water, the riverbed blends into the bed of
                // that water: at the edge of it, it is at the level of the
                // existing bed (just under the existing surface).
                if (lake[0][x][y] < LAKE_BED_BLEND) {

                    // The bed cuts through to the level of the existing
                    // water's own bed (never above just under its
                    // surface), and blends into the river's bed from there.
                    int lakeTopZ = Math.round(lake[1][x][y] / 8.0f) - 1;
                    int shoreBedZ = Math.min(Math.round(lake[2][x][y]),
                            Math.min(lakeTopZ - 1, surfaceZ - 1));
                    float taper = smoothStep(0.0f, LAKE_BED_BLEND,
                            lake[0][x][y]);

                    // Only ever lower the bed here: raising it to meet the
                    // lake's edge left a mound at the end of the river.
                    // The bed carries on at its own level and the bank of
                    // the lake is cut through to it instead.
                    bedZ = Math.min(bedZ, (int) Math.floor(
                            shoreBedZ + (bedZ - shoreBedZ) * taper));
                }

                // Everything between the riverbed and the surface of the
                // terrain becomes water; above that is clear air (this also
                // clears trees, tall grass and the like over the river).
                int waterTopZ = surfaceZ + WATER_SURFACE_OFFSET;

                // The bed before the water lowers it by whole blocks.
                final int bedBeforeWater = bedZ;

                // How many of the 8 layers the top block of water has.
                int topLayers = 8;

                if (waterSurface != null
                        && Float.isFinite(waterSurface[x][y])) {

                    int units = Math.round(waterSurface[x][y]);

                    // On a waterfall's terrace the water is level with the
                    // top of the terrace, so it drops in one step.
                    if (waterfalls && fallLevels.containsKey(
                            columnKey(worldX, worldY))) {
                        units = 8 * (surfaceZ + 1);
                    }


                    if (!conquestLayers) {
                        units = Math.min(units, 8 * (surfaceZ + 1));
                    }

                    // Where the water has dropped, lower the shallow edge of
                    // the bed so there is at least a block of water over it
                    // (up to BED_MAX_LOWERING blocks lower), rather than the
                    // bed poking out or the water being held up above its
                    // smooth line. The outside of bends keeps its cliffs.
                    boolean cliff = false;

                    if (bendInfoField != null) {
                        cliff = smoothStep(CLIFF_BEND_START, CLIFF_BEND_FULL,
                                bendInfoField[0][x][y])
                                * smoothStep(0.15f, 0.6f,
                                -bendInfoField[1][x][y])
                                * (bendErosion / 10.0f) > 0.3f;
                    }

                    // The bed may be at most this high: at least half a
                    // block of water over it. A cliff keeps its height only
                    // where it is below the water: it is never left poking
                    // up out of it.
                    int deepestBed = Math.floorDiv(units - 4, 8) - 1;

                    // On a waterfall's terrace the water is held level, so the
                    // bed always goes down to it however far that is: a bed
                    // cut for a higher water level is never left dry.
                    boolean onFall = waterfalls && fallLevels.containsKey(
                            columnKey(worldX, worldY));

                    if (bedZ > deepestBed) {
                        bedZ = cliff || onFall ? deepestBed : Math.max(
                                deepestBed, bedZ - BED_MAX_LOWERING);
                    }

                    // With Conquest layers, the layer blocks on the bed sit
                    // in the block above the solid bed and are waterlogged.
                    // They need to be under the water's top block (or in it
                    // when that is a full block), so the sloping surface is
                    // never cut by a layer: lower the bed, keeping its
                    // shape, until the layers fit with the water on top.
                    if (conquestLayers) {

                        int wTop = Math.floorDiv(units - 1, 8);
                        boolean wFull = units - 8 * wTop >= 8;
                        int layerCell = bedZ + 1;

                        if (layerCell > wTop || (layerCell == wTop
                                && !wFull)) {
                            int wanted = wFull ? wTop - 1 : wTop - 2;
                            bedZ = Math.min(bedZ, cliff || onFall ? wanted
                                    : Math.max(wanted, bedBeforeWater
                                    - CONQUEST_BED_LOWERING));
                        }
                    }

                    // Whatever is left of the bed under the water: at least
                    // one layer of water above it.
                    if (!conquestLayers) {
                        units = Math.max(units, 8 * (bedZ + 1) + 1);
                    }

                    waterTopZ = Math.floorDiv(units - 1, 8);
                    topLayers = units - 8 * waterTopZ;
                }

                carvedBedZ[x][y] = bedZ;
                waterTopArray[x][y] = waterTopZ;
                waterLevelArray[x][y] = waterTopZ + topLayers / 8.0f;
                // A column the water doesn't cover is dry, and its layers
                // are not held back by the surface.
                waterFullArray[x][y] = topLayers >= 8 || waterTopZ <= bedZ;

                // Where the smooth bed really is, for the layer blocks.
                // Lowering the bed by whole blocks keeps the shape of its
                // top (the same layers, just lower), so the layers stay and
                // the bed steps down to meet the drop in the water. Only
                // other changes to the bed take the layers away.
                bedFrac[x][y] = firstBedZ == bedBeforeWater
                        ? smoothTop - (firstBedZ + 1) : Float.NaN;
                bedSurface[x][y] = Float.isNaN(bedFrac[x][y])
                        ? bedZ + 1 : bedZ + 1 + bedFrac[x][y];

                if (!inside) {
                    continue;
                }

                filledColumns.set((worldX - exportedArea.x)
                        * exportedArea.height + (worldY - exportedArea.y));

                for (int z = bedZ + 1; z <= surfaceZ + 3; z++) {
                    if (z >= minecraftWorld.getMinHeight()
                            && z < minecraftWorld.getMaxHeight()) {
                        minecraftWorld.setMaterialAt(
                                worldX, worldY, z,
                                z < waterTopZ ? water
                                        : z == waterTopZ
                                        ? waterWithLayers(topLayers)
                                        : air);
                    }
                }
            }
        }

        cutThroughToExistingWater(area, exportedArea, minecraftWorld, lake,
                carvedBedZ, distances);

        if (!materialRules.isEmpty() || conquestLayers || layeredBanks
                || waterfalls) {
            CarveRecord record = new CarveRecord(area, carvedBedZ,
                    distances, bedFrac, bedSurface);
            record.waterTop = waterTopArray;
            record.waterFull = waterFullArray;
            record.waterLevel = waterLevelArray;
            carveRecords.put(regionKey(exportedArea), record);
        }


        return null;
    }

    /**
     * Where the river runs into existing water, cuts the bed of that water
     * (not its water) down to the level of the river's bed, so the river's
     * bottom carries on through the bank into the lake instead of ending at
     * a wall. Going out from the river the cut keeps falling, one level for
     * every LAKE_CUT_FALL blocks, until it meets the lake's own bed, which
     * is left alone wherever it is already that low. Only the bed of the water next
     * to the river is touched, never the land or the river's water.
     */
    private static float cutReach(float riverHalfWidth) {
        return Math.min(LAKE_CUT_RANGE,
                LAKE_CUT_WIDTH_FACTOR * riverHalfWidth);
    }

    private void cutThroughToExistingWater(
            Rectangle area, Rectangle exportedArea,
            MinecraftWorld world, float[][][] lake, int[][] carvedBedZ,
            float[][] bankDistances) {

        final int NO_CUT = Integer.MIN_VALUE;
        int width = area.width;
        int height = area.height;

        float[][] distance = new float[width][height];
        int[][] riverBed = new int[width][height];
        // How far the river's own column was from its banks: wide in the
        // middle of the river, small at its edges. It keeps the cut to
        // about the width of the river instead of spreading sideways.
        float[][] sourceHalfWidth = new float[width][height];
        boolean any = false;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                distance[x][y] = NO_LAKE;
                riverBed[x][y] = NO_CUT;

                if (carvedBedZ[x][y] != NO_CUT) {
                    distance[x][y] = 0.0f;
                    riverBed[x][y] = carvedBedZ[x][y];
                    sourceHalfWidth[x][y] = Float.isFinite(bankDistances[x][y])
                            ? bankDistances[x][y] : 1.0f;
                    any = true;
                }
            }
        }

        if (!any) {
            return;
        }

        int[][] forward = {{-1, 0}, {0, -1}, {-1, -1}, {1, -1}};
        int[][] backward = {{1, 0}, {0, 1}, {1, 1}, {-1, 1}};

        for (int iteration = 0; iteration < 2; iteration++) {
            for (int pass = 0; pass < 2; pass++) {

                int[][] offsets = pass == 0 ? forward : backward;

                for (int i = 0; i < width; i++) {
                    for (int j = 0; j < height; j++) {

                        int x = pass == 0 ? i : width - 1 - i;
                        int y = pass == 0 ? j : height - 1 - j;

                        for (int[] offset : offsets) {

                            int nx = x + offset[0];
                            int ny = y + offset[1];

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height
                                    || distance[nx][ny] >= NO_LAKE) {
                                continue;
                            }

                            float step = distance[nx][ny]
                                    + (offset[0] != 0 && offset[1] != 0
                                    ? 1.41421356f : 1.0f);

                            if (step < distance[x][y]
                                    && step <= LAKE_CUT_RANGE) {
                                distance[x][y] = step;
                                riverBed[x][y] = riverBed[nx][ny];
                                sourceHalfWidth[x][y] =
                                        sourceHalfWidth[nx][ny];
                            }
                        }
                    }
                }
            }
        }

        // The bed level each cut column starts from, smoothed so that
        // the small steps between neighbouring river columns don't show
        // up in the cut.
        float[][] startBed = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                startBed[x][y] = riverBed[x][y] == NO_CUT
                        ? 0.0f : riverBed[x][y];
            }
        }

        for (int pass = 0; pass < LAKE_CUT_SMOOTH_PASSES; pass++) {

            float[][] blurred = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    blurred[x][y] = startBed[x][y];

                    if (riverBed[x][y] == NO_CUT || distance[x][y] <= 0.0f) {
                        continue;
                    }

                    float sum = 0.0f;
                    int count = 0;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height
                                    || riverBed[nx][ny] == NO_CUT) {
                                continue;
                            }

                            sum += startBed[nx][ny];
                            count++;
                        }
                    }

                    blurred[x][y] = sum / count;
                }
            }

            startBed = blurred;
        }

        Material water = Material.WATER;
        int minZ = world.getMinHeight();
        long cut = 0;
        int cutMinX = Integer.MAX_VALUE;
        int cutMaxX = Integer.MIN_VALUE;
        int cutMinY = Integer.MAX_VALUE;
        int cutMaxY = Integer.MIN_VALUE;
        long floodedNearRiver = 0;
        long alreadyLowEnough = 0;
        long riverColumnsSeen = 0;
        long nearRiverNotFlooded = 0;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (carvedBedZ[x][y] != NO_CUT) {
                    riverColumnsSeen++;
                }
            }
        }

        // First work out the level the bed should be cut to in every column
        // in reach (and a ring of columns around them, so the edges of the
        // cut can blend into the lake's own bed), then smooth it, then cut.
        float[][] target = new float[width][height];
        int[][] natural = new int[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                target[x][y] = Float.NaN;

                int worldX = area.x + x;
                int worldY = area.y + y;

                if (!exportedArea.contains(worldX, worldY)
                        || distance[x][y] <= 0.0f
                        || riverBed[x][y] == NO_CUT
                        || lake[0][x][y] > 0.0f) {
                    // (River columns that are already under existing water
                    // are cut too: they were left as they were, and they
                    // are what leaves a wall at the end of the carved bed.)
                    continue;
                }

                float reach = cutReach(sourceHalfWidth[x][y]);

                if (distance[x][y] > reach + LAKE_CUT_RING) {
                    continue;
                }

                float terrainHeight = heightAt(worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                int lakeBedZ = blockLevel(terrainHeight);
                natural[x][y] = lakeBedZ;
                floodedNearRiver++;

                // The bed starts to fall away from the river's own level
                // gradually (so there is no kink where the cut meets the
                // uncut riverbed) and settles to one level per
                // LAKE_CUT_FALL blocks.
                float along = distance[x][y];
                float fallen = along * along / (along + LAKE_CUT_EASE_IN)
                        / LAKE_CUT_FALL;
                float cutLevel = startBed[x][y] - fallen;

                // Towards the end of its reach the cut eases back up to
                // the lake's own bed, so it doesn't stop at a wall.
                float ease = smoothStep(reach - Math.min(reach,
                        LAKE_CUT_EASE_OUT), reach, along);

                target[x][y] = Math.min(lakeBedZ,
                        cutLevel + (lakeBedZ - cutLevel) * ease);
            }
        }

        // Smooth the cut and its edges. The bed is only ever lowered, never
        // raised above what the lake had.
        for (int pass = 0; pass < LAKE_CUT_BLEND_PASSES; pass++) {

            float[][] blurred = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    blurred[x][y] = target[x][y];

                    if (Float.isNaN(target[x][y])) {
                        continue;
                    }

                    float sum = 0.0f;
                    int count = 0;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height
                                    || Float.isNaN(target[nx][ny])) {
                                continue;
                            }

                            sum += target[nx][ny];
                            count++;
                        }
                    }

                    blurred[x][y] = Math.min(natural[x][y], sum / count);
                }
            }

            target = blurred;
        }

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (Float.isNaN(target[x][y])) {
                    continue;
                }

                int worldX = area.x + x;
                int worldY = area.y + y;
                int lakeBedZ = natural[x][y];
                int cutBedZ = Math.round(target[x][y]);

                if (lakeBedZ <= cutBedZ) {
                    alreadyLowEnough++;
                    continue;
                }

                // The material of the lake bed is kept: whatever the top
                // block of the bed was becomes the new top of the bed.
                Material bedTop = world.getMaterialAt(worldX, worldY,
                        lakeBedZ);

                int lakeTopZ = Math.round(lake[1][x][y] / 8.0f) - 1;

                // Every solid block above the cut, up to the surface of the
                // water, becomes water (this includes anything sitting on
                // the lake bed, such as plants).
                for (int z = Math.max(minZ, cutBedZ + 1);
                        z <= lakeTopZ; z++) {

                    if (!isWaterBlock(world.getMaterialAt(worldX, worldY, z))) {
                        world.setMaterialAt(worldX, worldY, z, water);
                    }
                }

                if (bedTop != null && isSolidBlock(bedTop)
                        && cutBedZ >= minZ) {
                    world.setMaterialAt(worldX, worldY, cutBedZ, bedTop);
                }

                cut++;
                cutMinX = Math.min(cutMinX, worldX);
                cutMaxX = Math.max(cutMaxX, worldX);
                cutMinY = Math.min(cutMinY, worldY);
                cutMaxY = Math.max(cutMaxY, worldY);
            }
        }

    }

    /**
     * A safety net for the water. Carving puts water into every river column,
     * but WorldPainter runs other layers after it, and anything that clears
     * or replaces blocks in the river in the meantime would leave a dry
     * patch. This goes over the river once everything has run and puts the
     * water back wherever the air between the bed and the surface has been
     * left empty, and reports how much it had to put back.
     *
     * It only ever turns air into water, below the same surface level the
     * water was filled to, and only in columns that carving filled (it
     * remembers which), so it can't flood land.
     */
    private List<Fixup> addFeaturesTiming(
            Rectangle area,
            Rectangle exportedArea,
            MinecraftWorld minecraftWorld) {

        Material air = Material.get("minecraft:air");
        Material water = Material.WATER;

        int riverColumns = 0;
        int repairedColumns = 0;
        int repairedBlocks = 0;

        int minZ = minecraftWorld.getMinHeight();
        int maxZ = minecraftWorld.getMaxHeight();

        // The columns that carving put water into. If there is no record
        // (it should always be there), only columns with a gap of at least
        // two blocks are touched, so land is never flooded by mistake.
        BitSet filledColumns = carvedColumns.remove(regionKey(exportedArea));
        int shortestGap = filledColumns != null ? 1 : 2;
        CarveRecord carved = carveRecords.get(regionKey(exportedArea));
        long keptDry = 0;

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width;
                worldX++) {

            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                if (filledColumns != null
                        && !filledColumns.get((worldX - exportedArea.x)
                        * exportedArea.height + (worldY - exportedArea.y))) {
                    continue;
                }

                if (!isRiverPainted(worldX, worldY)) {
                    continue;
                }

                float terrainHeight = heightAt(worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                riverColumns++;

                // A column the carve left dry on purpose (the bed there is
                // above the smooth water line, like the outside of a bend)
                // is not refilled up to the ground: that would raise a
                // patch of water above the rest of the river.
                if (smoothWater > 0 && carved != null
                        && carved.waterTop != null) {
                    int cx = worldX - carved.area.x;
                    int cy = worldY - carved.area.y;

                    if (cx >= 0 && cy >= 0 && cx < carved.area.width
                            && cy < carved.area.height
                            && carved.bedZ[cx][cy] != Integer.MIN_VALUE
                            && carved.waterTop[cx][cy]
                            <= carved.bedZ[cx][cy]) {
                        keptDry++;
                        continue;
                    }
                }

                int topZ = Math.min(
                        blockLevel(terrainHeight) + WATER_SURFACE_OFFSET,
                        maxZ - 1);

                // With smooth water the surface can be below the terrain, so
                // the water must only be put back below the highest water
                // that is still in the column. Find it (if there is none,
                // the whole column was emptied and is refilled up to the
                // terrain).
                int fillTopZ = topZ;

                if (smoothWater > 0) {
                    for (int z = topZ; z >= minZ; z--) {
                        Material current = minecraftWorld.getMaterialAt(
                                worldX, worldY, z);

                        if (isWater(current, water)) {
                            fillTopZ = z;
                            break;
                        }

                        if (current == null || !current.equals(air)) {
                            break;
                        }
                    }
                }

                // Find the stretch of air and water running down from the
                // surface until the first solid block (the riverbed).
                int bottomZ = topZ + 1;

                for (int z = topZ; z >= minZ; z--) {

                    Material current = minecraftWorld.getMaterialAt(
                            worldX, worldY, z);

                    if (current == null
                            || !(current.equals(air)
                            || isWater(current, water))) {
                        break;
                    }

                    bottomZ = z;
                }

                if (fillTopZ - bottomZ + 1 < shortestGap) {
                    continue;
                }

                boolean repaired = false;

                for (int z = bottomZ; z <= fillTopZ; z++) {
                    if (minecraftWorld.getMaterialAt(worldX, worldY, z)
                            .equals(air)) {
                        minecraftWorld.setMaterialAt(
                                worldX, worldY, z, water);
                        repairedBlocks++;
                        repaired = true;
                    }
                }

                if (repaired) {
                    repairedColumns++;
                }
            }
        }

        if (riverColumns > 0) {
        }

        removeSpikes(exportedArea, minecraftWorld);
        tidyWaterEdge(exportedArea, minecraftWorld);
        placeWaterfalls(exportedArea, minecraftWorld);
        replaceBedMaterials(area, exportedArea, minecraftWorld);
        placeBedLayers(exportedArea, minecraftWorld);
        smoothWaterDrops(exportedArea, minecraftWorld);
        placeLayeredBanks(exportedArea, minecraftWorld);
        pushBackProtrusions(exportedArea, minecraftWorld);
        squareWallFeet(exportedArea, minecraftWorld, false);
        squareUnderOverhangs(exportedArea, minecraftWorld);
        fillBesideWallShapes(exportedArea, minecraftWorld);
        fillWallNotches(exportedArea, minecraftWorld);
        openWaterfallFeet(exportedArea, minecraftWorld);
        waterlogWallShapes(exportedArea, minecraftWorld);
        alignWallWater(exportedArea, minecraftWorld);

        // The water at the wall only reaches some cells in the step above,
        // so the layers that stand in it are taken out again, until none
        // is left in the way.
        for (int pass = 0; pass < 4; pass++) {
            if (squareWallFeet(exportedArea, minecraftWorld, true) == 0) {
                break;
            }
            alignWallWater(exportedArea, minecraftWorld);
        }

        coverBareWall(area, exportedArea, minecraftWorld);
        for (int bx = exportedArea.x; bx < exportedArea.x
                + exportedArea.width; bx++) {
            for (int by = exportedArea.y; by < exportedArea.y
                    + exportedArea.height; by++) {
                bankTops.remove(columnKey(bx, by));
            }
        }
        conquestWaterfalls(exportedArea, minecraftWorld);
        carveRecords.remove(regionKey(exportedArea));
        thinColumns.remove(regionKey(exportedArea));

        return null;
    }

    /**
     * Where the river drops a block or more from one column to the next at
     * a waterfall, fills the air beside the drop with falling water, so the
     * water pours down the face of the step. The face itself is the solid
     * ground of the higher column, left flat; it counts
     * as a wall facing the water, so it gets the river's materials and the
     * Conquest shapes like any other.
     */
    private void placeWaterfalls(Rectangle exportedArea,
            MinecraftWorld world) {

        if (!waterfalls) {
            return;
        }

        CarveRecord record = carveRecords.get(regionKey(exportedArea));

        if (record == null || record.waterLevel == null
                || record.waterTop == null) {
            return;
        }

        Material falling;

        try {
            falling = Material.WATER.withProperty(Material.LEVEL, 8);
        } catch (RuntimeException e) {
            falling = Material.WATER;
        }

        int width = record.area.width;
        int height = record.area.height;
        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        long placed = 0;
        java.util.List<int[]> cells = new ArrayList<>();
        // The highest water at each column of a fall (the top of the water
        // that falls there), for building the ground up beside it.
        int[][] fallTop = new int[width][height];

        for (int[] column : fallTop) {
            java.util.Arrays.fill(column, Integer.MIN_VALUE);
        }

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX++) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                int ax = worldX - record.area.x;
                int ay = worldY - record.area.y;

                if (ax < 0 || ay < 0 || ax >= width || ay >= height
                        || record.bedZ[ax][ay] == Integer.MIN_VALUE
                        || !fallLevels.containsKey(
                        columnKey(worldX, worldY))) {
                    continue;
                }

                for (int[] side : sides) {

                    int bx = ax + side[0];
                    int by = ay + side[1];

                    if (bx < 0 || by < 0 || bx >= width || by >= height
                            || record.bedZ[bx][by] == Integer.MIN_VALUE
                            || record.waterLevel[ax][ay]
                            - record.waterLevel[bx][by] < 1.0f) {
                        continue;
                    }

                    // Only down the river: columns in the same cross
                    // section of it are side by side, not one above the
                    // other.
                    Long here = fallSections.get(columnKey(worldX, worldY));
                    Long there = fallSections.get(columnKey(
                            worldX + side[0], worldY + side[1]));

                    if (here != null && here.equals(there)) {
                        continue;
                    }

                    int lowX = worldX + side[0];
                    int lowY = worldY + side[1];
                    int fromZ = record.waterTop[bx][by];
                    int toZ = record.waterTop[ax][ay];

                    fallTop[ax][ay] = Math.max(fallTop[ax][ay], toZ);
                    fallTop[bx][by] = Math.max(fallTop[bx][by], toZ);

                    if (fromZ < minZ || toZ >= maxZ) {
                        continue;
                    }

                    // The lower water's top block is made full so the fall
                    // lands on a full block of water.
                    world.setMaterialAt(lowX, lowY, fromZ, Material.WATER);

                    for (int z = fromZ + 1; z <= toZ; z++) {

                        Material current = world.getMaterialAt(
                                lowX, lowY, z);

                        if (current == null || isAirBlock(current)
                                || isWaterBlock(current)) {
                            world.setMaterialAt(lowX, lowY, z, falling);
                            cells.add(new int[] {lowX, lowY, z, side[0],
                                    side[1]});
                            placed++;
                        }
                    }
                }
            }
        }

        if (conquestWaterfall) {
            fallCells.put(regionKey(exportedArea), cells);
        }

    }

    /** The layer value of the thin waterfall pieces by how far they stand out (1/8, 2/8, 4/8, 6/8: 2/8 to 6/8 are used). */
    private static final int[] WATERFALL_LAYER = {0, 2, 3, 4};

    /**
     * How far the stripe at a place along the wall stands out in front of
     * the sheet: 0 (not at all) to 3 (6/8 of a block). The levels change
     * from one column to the next by averaging, so the stripes ripple
     * instead of jumping.
     */
    private static int stripeLevel(int along, int across, int sx, int sy) {

        float v = 0.5f * stripeNoise(along, across, sx, sy)
                + 0.25f * stripeNoise(along - 1, across, sx, sy)
                + 0.25f * stripeNoise(along + 1, across, sx, sy);

        return Math.max(0, Math.min(3, Math.round((v - 0.25f) * 4.5f)));
    }

    private static float stripeNoise(int along, int across, int sx, int sy) {

        int h = along * 73856093 ^ across * 19349663 ^ sx * 83492791
                ^ sy * 2654435;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;

        return (h & 0xffff) / 65536.0f;
    }

    /**
     * Replaces the water falling down a waterfall with Conquest waterfall
     * blocks. Every cell of the sheet is a full block, so nothing of the
     * wall shows through, and the sheet is taken down to the surface of the
     * pool. To roughen it, thin vertical waterfall layers of different
     * thicknesses stand in front of some of the columns, in stripes.
     */
    private void conquestWaterfalls(Rectangle exportedArea,
            MinecraftWorld world) {

        java.util.List<int[]> cells = fallCells.remove(
                regionKey(exportedArea));

        if (!conquestWaterfall || cells == null) {
            return;
        }

        Material full = shapeMaterial(false, "conquest:waterfall");

        if (full == null) {
            return;
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long fullCount = 0;
        long layerCount = 0;
        // The lowest cell of the sheet in each column.
        java.util.HashMap<Long, int[]> lowest = new java.util.HashMap<>();

        for (int[] cell : cells) {

            int x = cell[0];
            int y = cell[1];
            int z = cell[2];
            Material current = world.getMaterialAt(x, y, z);

            // Whatever water or air is left in the sheet becomes the fall.
            if (current != null && !isAirBlock(current)
                    && !isWaterBlock(current)) {
                continue;
            }

            world.setMaterialAt(x, y, z, full);
            fullCount++;

            long key = columnKey(x, y);
            int[] low = lowest.get(key);

            if (low == null || z < low[2]) {
                lowest.put(key, cell);
            }

            // The stripe in front of the block: how far it stands out
            // depends only on the column's place along the wall, so it runs
            // the full height of the fall.
            int sx = cell[3];
            int sy = cell[4];
            int along = sx != 0 ? y : x;
            int across = sx != 0 ? x : y;
            int level = stripeLevel(along, across, sx, sy);
            int lower = stripeLevel(along - 1, across, sx, sy);
            int upper = stripeLevel(along + 1, across, sx, sy);
            int fx = x + sx;
            int fy = y + sy;
            Material front = world.getMaterialAt(fx, fy, z);

            if (front != null && !isAirBlock(front)) {
                continue;
            }

            String facing = sx > 0 ? "east" : sx < 0 ? "west"
                    : sy > 0 ? "south" : "north";
            Material piece = null;

            // Between a thick stripe and a thin one, the thin one steps up
            // with a vertical quarter at its edge beside the thick one.
            int taller = Math.max(lower, upper);

            if (taller - level >= 2) {

                int step = (level + taller + 1) / 2;
                int dAlong = upper >= lower ? 1 : -1;
                // The corner of the cell: against the block, and on the
                // side of the thick stripe.
                int cornerX = sx != 0 ? -sx : dAlong;
                int cornerZ = sx != 0 ? dAlong : -sy;
                String quarterFacing = cornerX > 0
                        ? (cornerZ > 0 ? "north" : "west")
                        : (cornerZ > 0 ? "east" : "south");

                piece = shapeMaterial(false,
                        "conquest:waterfall_vertical_quarter", "facing",
                        quarterFacing, "layer",
                        String.valueOf(WATERFALL_LAYER[step]));
            } else if (level > 0) {
                piece = shapeMaterial(false,
                        "conquest:waterfall_vertical_slab", "facing", facing,
                        "layer", String.valueOf(WATERFALL_LAYER[level]));
            }

            if (piece != null) {
                world.setMaterialAt(fx, fy, z, piece);
                layerCount++;
            }
        }

        // Down to the pool where the sheet stops short of the water.
        long extended = 0;

        for (int[] cell : lowest.values()) {

            for (int z = cell[2] - 1; z >= minZ; z--) {

                Material below = world.getMaterialAt(cell[0], cell[1], z);

                if (below == null || !(isAirBlock(below)
                        || (isWaterBlock(below)
                        && !below.equals(Material.WATER)))) {
                    break;
                }

                world.setMaterialAt(cell[0], cell[1], z, full);
                extended++;
            }
        }

        tidyFallSides(exportedArea, world, cells);

    }

    /**
     * The ground around a waterfall is wall. Water, or water held in a
     * waterlogged shape, left in the cells around the sheet (up to three
     * blocks away, in columns that are not the river's own) is a pocket of
     * water in the wall: it is turned back into the wall's own block. The
     * top of the fall is left alone, since the pool at its lip can reach
     * beyond the river's columns, and so is everything below the fall.
     */
    private void tidyFallSides(Rectangle exportedArea,
            MinecraftWorld world, java.util.List<int[]> cells) {

        final int reach = 3;
        // The highest cell of the fall in every column of it.
        java.util.HashMap<Long, Integer> fallTop = new java.util.HashMap<>();

        for (int[] cell : cells) {

            long key = columnKey(cell[0], cell[1]);
            Integer known = fallTop.get(key);

            if (known == null || cell[2] > known) {
                fallTop.put(key, cell[2]);
            }
        }

        java.util.HashSet<String> done = new java.util.HashSet<>();

        for (int[] cell : cells) {
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dy = -reach; dy <= reach; dy++) {

                    int px = cell[0] + dx;
                    int py = cell[1] + dy;
                    int pz = cell[2];

                    if ((dx == 0 && dy == 0)
                            || px < exportedArea.x || py < exportedArea.y
                            || px >= exportedArea.x + exportedArea.width
                            || py >= exportedArea.y + exportedArea.height
                            || isRiverPainted(px, py)) {
                        continue;
                    }

                    // Not the top of the fall.
                    int top = Integer.MIN_VALUE;

                    for (int ex = -reach; ex <= reach; ex++) {
                        for (int ey = -reach; ey <= reach; ey++) {

                            Integer t = fallTop.get(
                                    columnKey(px + ex, py + ey));

                            if (t != null && t > top) {
                                top = t;
                            }
                        }
                    }

                    if (pz >= top) {
                        continue;
                    }

                    if (!done.add(px + "," + py + "," + pz)) {
                        continue;
                    }

                    Material here = world.getMaterialAt(px, py, pz);

                    if (here == null || isAirBlock(here)) {
                        continue;
                    }

                    if (isWaterBlock(here)) {

                        Material filler = wallBlockBeside(world, px, py,
                                pz);

                        world.setMaterialAt(px, py, pz, filler != null
                                ? filler : Material.get("minecraft:air"));
                    } else if (isWaterlogged(here)) {
                        world.setMaterialAt(px, py, pz,
                                here.withProperty("waterlogged", "false"));
                    }
                }
            }
        }
    }

    /** The full block of the wall around a cell, or null. */
    private Material wallBlockBeside(MinecraftWorld world, int x, int y,
            int z) {

        int[][] sides = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0},
                {0, 0, -1}, {0, 0, 1}, {2, 0, 0}, {-2, 0, 0}, {0, 2, 0},
                {0, -2, 0}};

        for (int[] side : sides) {

            Material beside = world.getMaterialAt(x + side[0], y + side[1],
                    z + side[2]);

            if (beside == null || !isSolidBlock(beside)
                    || isWaterBlock(beside) || isAirBlock(beside)
                    || beside.name.startsWith("conquest:waterfall")) {
                continue;
            }

            if (isShapeBlock(beside)) {
                Material full = fullBlockOfStem(shapeStem(beside.name));

                if (full != null) {
                    return full;
                }

                continue;
            }

            return beside;
        }

        return null;
    }

    /** Blocks that can simply be overwritten: air and small plants. */
    private static boolean isReplaceable(Material material) {

        if (material == null || isAirBlock(material)
                || isWaterBlock(material)) {
            return true;
        }

        Boolean known = REPLACEABLE.get(material);

        if (known == null) {
            known = isPlantLike(material);
            REPLACEABLE.put(material, known);
        }

        return known;
    }

    /** Whether a block is a small plant, worked out once for each block. */
    private static final ConcurrentHashMap<Material, Boolean> REPLACEABLE =
            new ConcurrentHashMap<>();

    private static boolean isPlantLike(Material material) {

        String id = blockId(material);

        if (id == null) {
            return false;
        }

        String path = id.substring(id.indexOf(':') + 1);

        return !path.equals("grass_block") && (path.contains("grass")
                || path.contains("fern") || path.contains("flower")
                || path.contains("poppy") || path.contains("dandelion")
                || path.contains("tulip") || path.contains("orchid")
                || path.contains("allium") || path.contains("cornflower")
                || path.contains("rose") || path.contains("peony")
                || path.contains("bluet") || path.contains("daisy")
                || path.contains("lily") || path.contains("sapling")
                || path.contains("mushroom") || path.equals("vine")
                || path.equals("snow") || path.contains("bush"));
    }

    /**
     * Dry Conquest layers on the banks beside the river, out to the
     * thickness. The bank is raised to one layer above the water beside it
     * (within a block of the ground), so its layers match the water's, and
     * follows the water where its level changes. It is never smoothed along
     * a stretch that is at one level.
     */
    /** Whether a column beside the channel has a cut column next to it. */
    private boolean isNextToCut(int x, int y) {
        return cutIntoTerrain
                && (cutHeights.containsKey(columnKey(x + 1, y))
                || cutHeights.containsKey(columnKey(x - 1, y))
                || cutHeights.containsKey(columnKey(x, y + 1))
                || cutHeights.containsKey(columnKey(x, y - 1)));
    }

    /**
     * Whether a river column is in a stretch cut into the terrain: it or any
     * column next to it has been cut.
     */
    private boolean isCutColumn(int x, int y) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (cutHeights.containsKey(columnKey(x + dx, y + dy))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** How far the ground beside the river is cut down for bank layers. */
    private static final int BANK_MAX_CUT = 4;
    // How many times the water level of the bank is averaged with its
    // neighbours.
    private static final int BANK_LEVEL_SMOOTHING = 6;
    /** How many blocks under the bank layers are made the bank material: only the one directly under. */
    private static final int BANK_FILL_DEPTH = 1;

    /** Over how many blocks the bank layers taper off towards a cut stretch. */
    /** Sections within this many blocks share one terrace. */
    private static final int SECTION_SMOOTHING = 4;

    private static final float BANK_TAPER_LENGTH = 8.0f;

    /**
     * Last of all: a wall shape (vertical slab, quarter, corner or stairs)
     * is waterlogged if there is water or a waterlogged block above it, and
     * dry otherwise, whatever placed it. Flat layers and bank blocks stay as
     * they are.
     */
    private void waterlogWallShapes(Rectangle exportedArea,
            MinecraftWorld world) {

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long changed = 0;

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                boolean near = false;

                for (int dx = -2; dx <= 2 && !near; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (isRiverPainted(worldX + dx, worldY + dy)) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near && !(cutIntoTerrain && (cutHeights.containsKey(
                        columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY)))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 2, top + 3);
                        z >= Math.max(minZ + 1, top - 80); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (block == null || !(isThinVerticalShape(block)
                            || block.name.endsWith("_stairs"))) {
                        continue;
                    }

                    // With water, or a waterlogged block, above it; or with
                    // a full block of river water (a source, not the
                    // sloping top of smooth water, which is lower than a
                    // waterlogged block) right beside it at the same
                    // height, which fills the open part of the block (the
                    // top row of a wall has solid ground or nothing above
                    // it, and would otherwise leave a hole in the water).
                    Material above = world.getMaterialAt(worldX, worldY,
                            z + 1);
                    boolean wanted = isWaterBlock(above);

                    if (!wanted && above != null && !isAirBlock(above)) {
                        Material wetAbove = above.withProperty(
                                "waterlogged", "true");
                        wanted = wetAbove != null && wetAbove.equals(above);
                    }

                    if (!wanted) {

                        int[][] beside = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

                        for (int[] side : beside) {
                            if (waterCanEnter(block, side[0], side[1])
                                    && isFullWater(world.getMaterialAt(
                                    worldX + side[0], worldY + side[1], z))) {
                                wanted = true;
                                break;
                            }
                        }
                    }

                    Material fixed = block.withProperty("waterlogged",
                            wanted ? "true" : "false");

                    if (fixed != null && !fixed.equals(block)) {
                        world.setMaterialAt(worldX, worldY, z, fixed);
                        changed++;
                    }
                }
            }
        }

    }

    /** The material a vertical shape is made of, without its shape. */
    private static String shapeStem(String name) {
        String id = name.substring(name.indexOf(':') + 1);

        for (String suffix : new String[] {"_vertical_slab",
                "_vertical_quarter", "_vertical_corner"}) {
            if (id.endsWith(suffix)) {
                return id.substring(0, id.length() - suffix.length());
            }
        }

        return id;
    }

    /**
     * Where the bottom vertical layer of a wall meets the bed, the half
     * block it leaves open is filled: it becomes a full block of the wall
     * material.
     */
    private long squareWallFeet(Rectangle exportedArea,
            MinecraftWorld world, boolean again) {

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long changed = 0;
        String region = regionKey(exportedArea);
        // The first time every column is looked at and the ones with thin
        // shapes are noted; later only those are.
        Set<Long> known = again ? thinColumns.get(region) : null;
        Set<Long> noted = known != null ? known
                : ConcurrentHashMap.newKeySet();

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                if (known != null
                        && !known.contains(columnKey(worldX, worldY))) {
                    continue;
                }

                boolean near = false;

                for (int dx = -2; dx <= 2 && !near; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (isRiverPainted(worldX + dx, worldY + dy)) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near && !(cutIntoTerrain && (cutHeights.containsKey(
                        columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY)))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 2, top + 3);
                        z >= Math.max(minZ + 2, top - 80); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (block == null || !isThinVerticalShape(block)) {
                        continue;
                    }

                    noted.add(columnKey(worldX, worldY));
                    String stem = shapeStem(block.name);

                    // Where it meets the bed: resting on a block of another
                    // material, or with one beside it.
                    boolean meetsBed = isBedBlock(world.getMaterialAt(
                            worldX, worldY, z - 1), stem);
                    int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

                    for (int[] side : sides) {
                        meetsBed |= isBedBlock(world.getMaterialAt(
                                worldX + side[0], worldY + side[1], z), stem);
                    }

                    // The bottom piece of a wall also stands at the foot when
                    // it rests on water or on nothing.
                    Material below = world.getMaterialAt(worldX, worldY,
                            z - 1);

                    meetsBed |= isWaterBlock(below)
                            || below == null || isAirBlock(below);

                    if (!meetsBed) {
                        continue;
                    }

                    // The vertical layer at the foot of the wall stands in
                    // the way of the water, so it is taken out and the water
                    // takes its place, where there is water beside it or
                    // over it.
                    Material wet = null;

                    for (int[] side : sides) {

                        Material beside = world.getMaterialAt(
                                worldX + side[0], worldY + side[1], z);

                        // Falling water is never copied: the wall would be
                        // left with water in it beside the waterfall.
                        if (isWaterBlock(beside) && wet == null
                                && !isFallingWater(beside)) {
                            wet = beside;
                        }
                    }

                    // Only water beside it at the same height gives it water,
                    // and it takes that water's own level, so the surface
                    // keeps following the flow. Water under it never lifts
                    // water further up the wall. Under falling or standing
                    // water it takes that water's state.
                    Material over = world.getMaterialAt(worldX, worldY,
                            z + 1);

                    if (wet == null && isWaterBlock(over)
                            && !isFallingWater(over)) {
                        wet = over;
                    }

                    if (wet != null) {
                        world.setMaterialAt(worldX, worldY, z, wet);
                        keptOpen.add(worldX + "," + worldY + "," + z);
                        changed++;
                    }
                }
            }
        }


        if (known == null) {
            thinColumns.put(region, noted);
        }

        return changed;
    }

    /**
     * The thin vertical layers of a wall leave part of their block open, so
     * natural ground (stone, dirt) beside or behind them shows through the
     * gaps and breaks up the wall. The ground right beside a vertical layer
     * becomes the layer's material, except the top of the ground, which
     * keeps its soil and grass.
     */
    private void fillBesideWallShapes(Rectangle exportedArea,
            MinecraftWorld world) {

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long changed = 0;
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                boolean near = false;

                for (int dx = -2; dx <= 2 && !near; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (isRiverPainted(worldX + dx, worldY + dy)) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near && !(cutIntoTerrain && (cutHeights.containsKey(
                        columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY)))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 2, top + 3);
                        z >= Math.max(minZ + 2, top - 80); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (block == null || !isThinVerticalShape(block)) {
                        continue;
                    }

                    String stem = shapeStem(block.name);
                    Material full = fullBlockOfStem(stem);

                    if (full == null) {
                        continue;
                    }

                    for (int[] side : sides) {

                        int nx = worldX + side[0];
                        int ny = worldY + side[1];
                        Material beside = world.getMaterialAt(nx, ny, z);

                        if (beside == null || !isSolidBlock(beside)
                                || isShapeBlock(beside)
                                || beside.name.startsWith("conquest:")
                                || beside.name.equals(full.name)
                                || isRiverMaterial(beside)) {
                            continue;
                        }

                        // Not the top of the ground (the surface block keeps
                        // its grass, whatever grows on it).
                        if (isGroundSurface(nx, ny, z)) {
                            continue;
                        }

                        Material over = world.getMaterialAt(nx, ny, z + 1);

                        if (over == null || !isSolidBlock(over)) {
                            continue;
                        }

                        world.setMaterialAt(nx, ny, z, full);
                        changed++;
                    }
                }
            }
        }

    }

    /**
     * Where an overhang was pushed back, or a block was never placed, a
     * single block can be missing between two identical vertical layers
     * of a wall, a cubic hole with solid ground behind it. It is filled
     * with the same layer as the two beside it, so the wall is flush.
     */
    private void fillWallNotches(Rectangle exportedArea,
            MinecraftWorld world) {

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long changed = 0;
        int[][] axes = {{1, 0}, {0, 1}};
        Set<Long> thin = thinColumns.get(regionKey(exportedArea));

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                // The river itself is never filled: a narrow channel, or
                // the column a waterfall drops through, between two ends
                // of the wall looks just like a notch in it.
                if (isRiverPainted(worldX, worldY)
                        || fallLevels.containsKey(
                        columnKey(worldX, worldY))) {
                    continue;
                }

                boolean near = false;

                for (int dx = -2; dx <= 2 && !near; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (isRiverPainted(worldX + dx, worldY + dy)) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near && !(cutIntoTerrain && (cutHeights.containsKey(
                        columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY)))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 2, top + 3);
                        z >= Math.max(minZ + 2, top - 80); z--) {

                    Material cell = world.getMaterialAt(worldX, worldY, z);

                    if (cell != null && !isAirBlock(cell)
                            && !isWaterBlock(cell)) {
                        continue;
                    }

                    if (keptOpen.contains(worldX + "," + worldY + "," + z)) {
                        continue;
                    }

                    for (int[] axis : axes) {

                        Material filler = notchFiller(world, worldX, worldY,
                                z, axis);

                        if (filler == null) {
                            continue;
                        }

                        world.setMaterialAt(worldX, worldY, z, filler);
                        changed++;

                        if (thin != null) {
                            thin.add(columnKey(worldX, worldY));
                        }

                        break;
                    }
                }
            }
        }

    }

    /**
     * A waterfall that lands on a full block of the wall, level with the
     * water of the pool beside it, never reaches the pool: the block is in
     * the way. The blocks under the foot of the falling water become water
     * for as long as there is pool water level with them beside.
     */
    private void openWaterfallFeet(Rectangle exportedArea,
            MinecraftWorld world) {

        Material falling;

        try {
            falling = Material.WATER.withProperty(Material.LEVEL, 8);
        } catch (RuntimeException e) {
            return;
        }

        if (falling == null || falling.equals(Material.WATER)) {
            return;
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long changed = 0;
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                boolean near = false;

                for (int dx = -2; dx <= 2 && !near; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (isRiverPainted(worldX + dx, worldY + dy)) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near && !(cutIntoTerrain && (cutHeights.containsKey(
                        columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY)))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 2, top + 40);
                        z >= Math.max(minZ + 3, top - 80); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (block == null || !block.equals(falling)) {
                        continue;
                    }

                    // Only the foot of the falling water.
                    Material under = world.getMaterialAt(worldX, worldY,
                            z - 1);

                    if (under != null && under.equals(falling)) {
                        continue;
                    }

                    for (int step = 1; step <= 4; step++) {

                        int below = z - step;
                        Material here = world.getMaterialAt(worldX, worldY,
                                below);

                        if (here == null || !isSolidBlock(here)
                                || isShapeBlock(here)
                                || isThinVerticalShape(here)) {
                            break;
                        }

                        boolean pool = false;

                        for (int[] side : sides) {

                            Material beside = world.getMaterialAt(
                                    worldX + side[0], worldY + side[1], below);

                            if (isFullWater(beside) || isWaterlogged(beside)) {
                                pool = true;
                                break;
                            }
                        }

                        if (!pool) {
                            break;
                        }

                        world.setMaterialAt(worldX, worldY, below,
                                Material.WATER);
                        changed++;
                    }
                }
            }
        }

    }

    /** Whether a block is falling water (level 8), as the waterfalls place it. */
    private static boolean isFallingWater(Material material) {

        if (material == null || material.equals(Material.WATER)) {
            return false;
        }

        try {
            return material.equals(Material.WATER.withProperty(
                    Material.LEVEL, 8));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isWaterlogged(Material material) {

        if (material == null || isAirBlock(material)
                || isWaterBlock(material)) {
            return false;
        }

        Material wet = material.withProperty("waterlogged", "true");
        Material dry = material.withProperty("waterlogged", "false");

        return wet != null && wet.equals(material)
                && (dry == null || !dry.equals(material));
    }

    /**
     * The layer that would make a gap in a wall flush, or null. The gap is
     * a run of up to four open blocks along the wall, each with solid
     * ground behind and open air or water in front, between two walls of
     * vertical layers (or one, and plain ground on the other side). It is
     * filled with the thicker of the two layers.
     */
    private Material notchFiller(MinecraftWorld world, int x, int y, int z,
            int[] axis) {

        Material[] ends = new Material[2];
        int[] length = new int[2];

        for (int e = 0; e < 2; e++) {

            int sign = e == 0 ? -1 : 1;
            int steps = 1;
            Material found = null;

            for (; steps <= 4; steps++) {

                Material m = world.getMaterialAt(x + sign * axis[0] * steps,
                        y + sign * axis[1] * steps, z);

                if (m == null || isAirBlock(m) || isWaterBlock(m)) {
                    continue;
                }

                found = m;
                break;
            }

            if (found == null) {
                return null;
            }

            ends[e] = found;
            length[e] = steps;
        }

        if (length[0] + length[1] - 1 > 4) {
            return null;
        }

        Material best = null;
        int bestLayer = -1;
        String facing = null;

        for (Material end : ends) {

            if (end == null || !isThinVerticalShape(end)
                    || !end.name.endsWith("_vertical_slab")) {
                continue;
            }

            String f = facingOf(end);
            Material dry = end.withProperty("waterlogged", "false");

            if (f == null || dry == null) {
                continue;
            }

            if (facing != null && (!facing.equals(f)
                    || !best.name.equals(end.name))) {
                return null;
            }

            int layer = 0;

            for (int l = 1; l <= 4; l++) {
                Material tried = end.withProperty("layer",
                        Integer.toString(l));

                if (tried != null && tried.equals(end)) {
                    layer = l;
                    break;
                }
            }

            facing = f;

            if (best == null || layer > bestLayer) {
                best = dry;
                bestLayer = layer;
            }
        }

        if (best == null) {
            return null;
        }

        // The other end must be the same kind of layer or plain ground.
        for (Material end : ends) {

            boolean layer = isThinVerticalShape(end)
                    && end.name.equals(best.name);
            boolean ground = isSolidBlock(end) && !isShapeBlock(end)
                    && !isThinVerticalShape(end);

            if (!layer && !ground) {
                return null;
            }
        }

        int[] ahead = direction(facing);

        // The layers face across the gap, not along it.
        if (ahead[0] * axis[0] + ahead[1] * axis[1] != 0) {
            return null;
        }

        // Every block of the gap has solid ground behind and is open in
        // front.
        for (int e = 0; e < 2; e++) {

            int sign = e == 0 ? -1 : 1;

            for (int steps = 0; steps < length[e]; steps++) {

                int gx = x + sign * axis[0] * steps;
                int gy = y + sign * axis[1] * steps;
                Material behind = world.getMaterialAt(gx - ahead[0],
                        gy - ahead[1], z);
                Material open = world.getMaterialAt(gx + ahead[0],
                        gy + ahead[1], z);

                if (behind == null || !isSolidBlock(behind)
                        || isShapeBlock(behind)
                        || (open != null && !isAirBlock(open)
                        && !isWaterBlock(open))) {
                    return null;
                }
            }
        }

        return best;
    }

    /**
     * A full block sitting on a thin vertical layer (the grass and soil at
     * the top of a cut wall, or a block of the wall itself) sticks out
     * over the open part of the layer: an overhang. The layer becomes a
     * full block of the wall material, so the wall is flush up to it.
     */
    private void squareUnderOverhangs(Rectangle exportedArea,
            MinecraftWorld world) {

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long changed = 0;

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                boolean near = false;

                for (int dx = -2; dx <= 2 && !near; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (isRiverPainted(worldX + dx, worldY + dy)) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near && !(cutIntoTerrain && (cutHeights.containsKey(
                        columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY)))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 3, top + 3);
                        z >= Math.max(minZ + 2, top - 80); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (block == null || !isThinVerticalShape(block)
                            || !block.name.endsWith("_vertical_slab")) {
                        continue;
                    }

                    Material over = world.getMaterialAt(worldX, worldY,
                            z + 1);

                    if (over == null || !isSolidBlock(over)
                            || isShapeBlock(over)
                            || isThinVerticalShape(over)) {
                        continue;
                    }

                    String facing = facingOf(block);

                    if (facing == null) {
                        continue;
                    }

                    int[] ahead = direction(facing);
                    int fx = worldX + ahead[0];
                    int fy = worldY + ahead[1];
                    Material front = world.getMaterialAt(fx, fy, z);
                    Material frontAbove = world.getMaterialAt(fx, fy, z + 1);

                    // The block above must stick out over open space.
                    if ((front != null && !isAirBlock(front)
                            && !isWaterBlock(front))
                            || (frontAbove != null && !isAirBlock(frontAbove)
                            && !isWaterBlock(frontAbove))) {
                        continue;
                    }

                    String stem = shapeStem(block.name);
                    Material full = null;
                    int[][] around = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0},
                            {0, -1, 0}, {0, 0, -1}};

                    for (int[] a : around) {
                        Material m = world.getMaterialAt(worldX + a[0],
                                worldY + a[1], z + a[2]);

                        if (m != null && !isShapeBlock(m)
                                && m.name.substring(m.name.indexOf(':') + 1)
                                .equals(stem)) {
                            full = m;
                            break;
                        }
                    }

                    if (full == null) {
                        full = fullBlockOfStem(stem);
                    }

                    if (full != null && !full.equals(block)) {
                        world.setMaterialAt(worldX, worldY, z, full);
                        changed++;
                    }
                }
            }
        }

    }

    /** A solid block of a different material from the wall (the bed). */
    private boolean isBedBlock(Material block, String wallStem) {
        if (block == null || !isSolidBlock(block)
                || isThinVerticalShape(block)) {
            return false;
        }

        if (!block.name.startsWith("conquest:") && !isRiverMaterial(block)) {
            return false;
        }

        String id = block.name.substring(block.name.indexOf(':') + 1);

        for (String suffix : new String[] {"_layer", "_stairs", "_slab"}) {
            if (id.endsWith(suffix)) {
                id = id.substring(0, id.length() - suffix.length());
            }
        }

        return !id.equals(wallStem);
    }

    private static boolean isThinVerticalShape(Material material) {
        return material != null && material.name.startsWith("conquest:")
                && (material.name.endsWith("_vertical_slab")
                || material.name.endsWith("_vertical_quarter")
                || material.name.endsWith("_vertical_corner"));
    }

    /**
     * A full block of a cut wall that sticks out between thinner vertical
     * layers (or gaps) would be an overhang on an otherwise smooth wall: it
     * is pushed back into the cliff by one block, so the block behind it
     * becomes the wall.
     */
    private void pushBackProtrusions(Rectangle exportedArea,
            MinecraftWorld world) {

        if (!cutIntoTerrain) {
            return;
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        java.util.List<int[]> moves = new java.util.ArrayList<>();
        java.util.List<Material> materials = new java.util.ArrayList<>();

        for (int worldX = exportedArea.x + 1;
                worldX < exportedArea.x + exportedArea.width - 1; worldX++) {
            for (int worldY = exportedArea.y + 1;
                    worldY < exportedArea.y + exportedArea.height - 1;
                    worldY++) {

                if (isRiverPainted(worldX, worldY)
                        || isExistingWater(worldX, worldY)
                        || !(cutHeights.containsKey(columnKey(worldX, worldY))
                        || isNextToCut(worldX, worldY))) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                for (int z = Math.min(maxZ - 2, top + 1);
                        z >= Math.max(minZ + 1, top - 60); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (block == null || !isSolidBlock(block)
                            || isShapeBlock(block)
                            || !isRiverMaterial(block)) {
                        continue;
                    }

                    for (int[] d : dirs) {

                        Material front = world.getMaterialAt(
                                worldX + d[0], worldY + d[1], z);
                        Material behind = world.getMaterialAt(
                                worldX - d[0], worldY - d[1], z);

                        // Open to air in front, solid rock behind.
                        if (!isAirBlock(front) || behind == null
                                || !isSolidBlock(behind)
                                || isShapeBlock(behind)) {
                            continue;
                        }

                        // The two blocks along the wall: no full block on
                        // either side, and at least one thinner vertical
                        // layer.
                        int sx = d[1];
                        int sy = d[0];
                        Material a = world.getMaterialAt(
                                worldX + sx, worldY + sy, z);
                        Material b = world.getMaterialAt(
                                worldX - sx, worldY - sy, z);
                        boolean aFull = a != null && isSolidBlock(a)
                                && !isShapeBlock(a);
                        boolean bFull = b != null && isSolidBlock(b)
                                && !isShapeBlock(b);

                        if (!aFull && !bFull && (isThinVerticalShape(a)
                                || isThinVerticalShape(b))) {
                            int first = moves.size();
                            moves.add(new int[] {worldX, worldY, z,
                                    worldX - d[0], worldY - d[1]});
                            materials.add(block);
                            int zz = z + 1;

                            // Whatever stands on it is pushed back too, so
                            // nothing is left hanging.
                            for (; zz < maxZ - 1; zz++) {

                                Material up = world.getMaterialAt(
                                        worldX, worldY, zz);
                                Material upBehind = world.getMaterialAt(
                                        worldX - d[0], worldY - d[1], zz);

                                Material upFront = world.getMaterialAt(
                                        worldX + d[0], worldY + d[1], zz);

                                if (up == null || !isSolidBlock(up)
                                        || !isAirBlock(upFront)
                                        || upBehind == null
                                        || !isSolidBlock(upBehind)) {
                                    break;
                                }

                                moves.add(new int[] {worldX, worldY, zz,
                                        worldX - d[0], worldY - d[1]});
                                materials.add(up);
                            }

                            // Something else solid is resting on it (not
                            // plants): leave the whole stack where it is.
                            Material cap = world.getMaterialAt(
                                    worldX, worldY, zz);

                            if (cap != null && isSolidBlock(cap)) {
                                while (moves.size() > first) {
                                    moves.remove(moves.size() - 1);
                                    materials.remove(materials.size() - 1);
                                }
                            }

                            break;
                        }
                    }
                }
            }
        }

        for (int i = 0; i < moves.size(); i++) {
            int[] m = moves.get(i);
            world.setMaterialAt(m[0], m[1], m[2],
                    Material.get("minecraft:air"));
            world.setMaterialAt(m[3], m[4], m[2], materials.get(i));
        }

    }

    /**
     * Takes out single columns of ground that stick out of the cut beside
     * the river: a column that stands three blocks or more above three of
     * its four neighbours is a spike left by the cut, not a wall, and is
     * lowered to the highest of its neighbours.
     */
    private void removeSpikes(Rectangle exportedArea, MinecraftWorld world) {

        if (!cutIntoTerrain) {
            return;
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        int w = exportedArea.width;
        int h = exportedArea.height;
        int[][] top = new int[w][h];
        boolean[][] inCut = new boolean[w][h];
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {

                int wx = exportedArea.x + x;
                int wy = exportedArea.y + y;
                top[x][y] = Integer.MIN_VALUE;

                if (isRiverPainted(wx, wy) || isExistingWater(wx, wy)
                        || !(cutHeights.containsKey(columnKey(wx, wy))
                        || isNextToCut(wx, wy))) {
                    continue;
                }

                float terrain = heightAt(wx, wy);

                if (!Float.isFinite(terrain) || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                inCut[x][y] = true;
            }
        }

        // The top of the ground in every column of the cut and the columns
        // around it.
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {

                int wx = exportedArea.x + x;
                int wy = exportedArea.y + y;
                float terrain = heightAt(wx, wy);

                if (!Float.isFinite(terrain) || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                boolean wanted = inCut[x][y];

                for (int[] d : dirs) {
                    int nx = x + d[0];
                    int ny = y + d[1];
                    wanted = wanted || (nx >= 0 && ny >= 0 && nx < w
                            && ny < h && inCut[nx][ny]);
                }

                if (!wanted) {
                    continue;
                }

                for (int z = Math.min(maxZ - 2, blockLevel(terrain) + 3);
                        z >= Math.max(minZ + 1, blockLevel(terrain) - 90);
                        z--) {

                    Material block = world.getMaterialAt(wx, wy, z);

                    if (block != null && !isReplaceable(block)) {
                        top[x][y] = z;
                        break;
                    }
                }
            }
        }

        for (int pass = 0; pass < 3; pass++) {

            java.util.List<int[]> lower = new java.util.ArrayList<>();

            for (int x = 1; x < w - 1; x++) {
                for (int y = 1; y < h - 1; y++) {

                    if (!inCut[x][y] || top[x][y] == Integer.MIN_VALUE) {
                        continue;
                    }

                    int below = 0;
                    int highest = Integer.MIN_VALUE;

                    for (int[] d : dirs) {

                        int t = top[x + d[0]][y + d[1]];

                        if (t == Integer.MIN_VALUE) {
                            below = -10;
                            break;
                        }

                        // Only the neighbours it stands out above count: a
                        // fin standing out of the wall has the wall behind
                        // it, which is higher, and is lowered to the
                        // ground in front of it.
                        if (t <= top[x][y] - 3) {
                            below++;
                            highest = Math.max(highest, t);
                        }
                    }

                    if (below >= 3) {
                        lower.add(new int[] {x, y, highest});
                    }
                }
            }

            if (lower.isEmpty()) {
                break;
            }

            for (int[] c : lower) {

                int wx = exportedArea.x + c[0];
                int wy = exportedArea.y + c[1];
                Material air = Material.get("minecraft:air");

                for (int z = top[c[0]][c[1]]; z > c[2]; z--) {

                    // Where the water of the river is beside it, the place
                    // it stood is water, level with the river.
                    Material fill = air;

                    for (int[] d : dirs) {

                        int nx = c[0] + d[0];
                        int ny = c[1] + d[1];

                        if (top[nx][ny] > c[2]) {
                            continue;
                        }

                        Material beside = world.getMaterialAt(
                                wx + d[0], wy + d[1], z);

                        if (isWaterBlock(beside)
                                && !isFallingWater(beside)) {
                            fill = beside;
                            break;
                        }
                    }

                    world.setMaterialAt(wx, wy, z, fill);
                }

                top[c[0]][c[1]] = c[2];
            }
        }
    }

    /** One of the river's own materials, not the natural ground. */
    private boolean isRiverMaterial(Material block) {
        for (MaterialRule rule : materialRules) {
            if (rule.getMaterial() == null) {
                continue;
            }

            for (int i = 0; i < 8; i++) {
                Material m = rule.getMaterial().getMaterial(
                        MATERIAL_SEED, i * 7, i * 13, i * 3);

                if (m != null && m.name.equals(block.name)) {
                    return true;
                }
            }
        }

        return false;
    }

    private void placeLayeredBanks(Rectangle exportedArea,
            MinecraftWorld world) {

        if (!layeredBanks) {
            return;
        }

        CarveRecord record = carveRecords.get(regionKey(exportedArea));

        if (record == null || record.waterLevel == null) {
            return;
        }

        int width = record.area.width;
        int height = record.area.height;
        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();

        // How far each bank column is from the river, and the water level
        // at the nearest part of it.
        float[][] distance = new float[width][height];
        float[][] level = new float[width][height];
        // Whether the nearest part of the river is cut into the terrain.
        boolean[][] fromCut = new boolean[width][height];
        PriorityQueue<float[]> queue = new PriorityQueue<>(
                (a, b) -> Float.compare(a[0], b[0]));

        for (int x = 0; x < width; x++) {
            java.util.Arrays.fill(distance[x], Float.POSITIVE_INFINITY);
        }

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (record.bedZ[x][y] != Integer.MIN_VALUE) {
                    distance[x][y] = 0;
                    level[x][y] = record.waterLevel[x][y];
                    fromCut[x][y] = cutIntoTerrain
                            && isCutColumn(record.area.x + x,
                            record.area.y + y);
                    queue.add(new float[] {0, x, y});
                }
            }
        }

        float reach = bankThickness + 1.0f;

        while (!queue.isEmpty()) {

            float[] node = queue.poll();
            int x = (int) node[1];
            int y = (int) node[2];

            if (node[0] > distance[x][y] + 0.001f) {
                continue;
            }

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {

                    int nx = x + dx;
                    int ny = y + dy;

                    if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                            || nx >= width || ny >= height
                            || isRiverPainted(record.area.x + nx,
                            record.area.y + ny)) {
                        continue;
                    }

                    float next = node[0]
                            + (dx == 0 || dy == 0 ? 1.0f : 1.41421356f);

                    if (next < distance[nx][ny] && next <= reach) {
                        distance[nx][ny] = next;
                        level[nx][ny] = level[x][y];
                        fromCut[nx][ny] = fromCut[x][y];
                        queue.add(new float[] {next, nx, ny});
                    }
                }
            }
        }

        // The level of the bank is the water level of the nearest part of the
        // river, which jumps from one column to the next where the nearest
        // part changes. Smoothing it across the bank only (the columns right
        // beside the water keep the level of the water beside them) makes
        // the tops of the layers grade evenly between the water levels, and
        // never above or below the highest and lowest of them.
        for (int pass = 0; pass < BANK_LEVEL_SMOOTHING; pass++) {

            float[][] smoothed = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    smoothed[x][y] = level[x][y];

                    if (!(distance[x][y] > 1.5f)
                            || distance[x][y] > bankThickness
                            || fromCut[x][y]) {
                        continue;
                    }

                    float sum = 0;
                    int count = 0;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height
                                    || Float.isInfinite(distance[nx][ny])
                                    || fromCut[nx][ny]) {
                                continue;
                            }

                            sum += level[nx][ny];
                            count++;
                        }
                    }

                    if (count > 0) {
                        smoothed[x][y] = sum / count;
                    }
                }
            }

            level = smoothed;
        }

        // How far each bank column is from a stretch cut into the terrain,
        // so the layers can taper off towards it.
        float[][] cutDistance = new float[width][height];
        PriorityQueue<float[]> cutQueue = new PriorityQueue<>(
                (a, b) -> Float.compare(a[0], b[0]));

        for (int x = 0; x < width; x++) {
            java.util.Arrays.fill(cutDistance[x], Float.POSITIVE_INFINITY);
        }

        if (cutIntoTerrain) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    if (!isRiverPainted(record.area.x + x, record.area.y + y)
                            && (fromCut[x][y] || cutHeights.containsKey(
                            columnKey(record.area.x + x,
                            record.area.y + y)))) {
                        cutDistance[x][y] = 0;
                        cutQueue.add(new float[] {0, x, y});
                    }
                }
            }
        }

        while (!cutQueue.isEmpty()) {

            float[] node = cutQueue.poll();
            int x = (int) node[1];
            int y = (int) node[2];

            if (node[0] > cutDistance[x][y] + 0.001f) {
                continue;
            }

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {

                    int nx = x + dx;
                    int ny = y + dy;

                    if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                            || nx >= width || ny >= height
                            || isRiverPainted(record.area.x + nx,
                            record.area.y + ny)) {
                        continue;
                    }

                    float next = node[0]
                            + (dx == 0 || dy == 0 ? 1.0f : 1.41421356f);

                    if (next < cutDistance[nx][ny]
                            && next <= BANK_TAPER_LENGTH) {
                        cutDistance[nx][ny] = next;
                        cutQueue.add(new float[] {next, nx, ny});
                    }
                }
            }
        }

        long placed = 0;
        boolean[][] banked = new boolean[width][height];

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX++) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                int lx = worldX - record.area.x;
                int ly = worldY - record.area.y;

                // Near a cut stretch the band of layers narrows to nothing.
                if (lx >= 0 && ly >= 0 && lx < width && ly < height
                        && cutDistance[lx][ly] < BANK_TAPER_LENGTH
                        && distance[lx][ly] > bankThickness
                        * cutDistance[lx][ly] / BANK_TAPER_LENGTH) {
                    continue;
                }

                if (lx < 0 || ly < 0 || lx >= width || ly >= height
                        || isRiverPainted(worldX, worldY)
                        || isExistingWater(worldX, worldY)
                        || !(distance[lx][ly] > 0)
                        || distance[lx][ly] > bankThickness
                        || fromCut[lx][ly]
                        || (cutIntoTerrain && cutHeights.containsKey(
                        columnKey(worldX, worldY)))) {
                    continue;
                }

                float ground = heightAt(worldX, worldY);

                if (!Float.isFinite(ground) || ground == -Float.MAX_VALUE) {
                    continue;
                }

                int g = blockLevel(ground) + 1;

                // The bank is a dry shelf of layers one layer (an eighth of
                // a block) above the water beside it, the same all the way
                // out along a stretch at one level, following the water
                // where its level changes. Where the water is lower than
                // that the ground is cut down to it (by at most
                // BANK_MAX_CUT blocks).
                float top = Math.max(g - BANK_MAX_CUT,
                        Math.min(g + 1.125f, level[lx][ly] + 0.125f));

                int zc = (int) Math.floor(top);
                int eighths = Math.round((top - zc) * 8.0f);

                if (eighths >= 8) {
                    zc++;
                    eighths = 0;
                }

                if (zc - 1 < minZ || zc + 1 >= maxZ || g + 2 >= maxZ) {
                    continue;
                }

                banked[lx][ly] = true;
                bankTops.put(columnKey(worldX, worldY), zc - 1);

                // The block the bank is built of.
                Material under = bankMaterialAt(worldX, worldY, zc - 1,
                        distance[lx][ly]);

                if (under == null) {
                    under = world.getMaterialAt(worldX, worldY, g - 1);

                    if (under == null || !isSolidBlock(under)
                            || isReplaceable(under)) {
                        continue;
                    }

                    String id = blockId(under);

                    if (id != null && id.endsWith("grass_block")) {
                        under = Material.get("minecraft:dirt");
                    }
                }

                // Remove what is above the new top: the ground that is cut
                // down, and small plants on a raised bank.
                for (int z = zc + (eighths > 0 ? 1 : 0); z <= g + 1
                        && z < maxZ; z++) {
                    Material current = world.getMaterialAt(worldX, worldY, z);

                    if (z <= g - 1 || isReplaceable(current)) {
                        world.setMaterialAt(worldX, worldY, z,
                                Material.get("minecraft:air"));
                    }
                }

                // The blocks under the layers are the bank's material. If
                // the water is only one layer below the bank, the bank
                // block itself is changed and no layer is placed.
                for (int z = zc - 1; z >= zc - BANK_FILL_DEPTH
                        && z >= minZ; z--) {

                    Material below = world.getMaterialAt(worldX, worldY, z);

                    if (z == zc - 1 ? (isSolidBlock(below)
                            || isReplaceable(below)) : isSolidBlock(below)
                            && !isReplaceable(below)) {
                        Material fill = bankMaterialAt(worldX, worldY, z,
                                distance[lx][ly]);

                        world.setMaterialAt(worldX, worldY, z,
                                fill != null ? fill : under);
                    }
                }

                if (eighths > 0) {

                    // Dry, unless there is water over it.
                    Material layer = layerMaterial(under, eighths,
                            isWaterBlock(world.getMaterialAt(
                            worldX, worldY, zc + 1)));
                    Material current = world.getMaterialAt(worldX, worldY, zc);

                    if (layer != null) {
                        if (isReplaceable(current) || zc <= g - 1) {
                            world.setMaterialAt(worldX, worldY, zc, layer);
                            placed++;
                        }
                    } else if (eighths >= 4 && (isReplaceable(current)
                            || zc <= g - 1)) {
                        // No layer block for this material: the nearest
                        // whole block.
                        world.setMaterialAt(worldX, worldY, zc, under);
                        placed++;
                    }
                }
            }
        }

        // Where the bank narrows to nothing beside a cut stretch, the wall's
        // material covers the ground that is no higher than the bank would
        // be. That is bank, not wall, so its top block is the bank material.
        if (bankRules.isEmpty()) {
            return;
        }

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX++) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                int lx = worldX - record.area.x;
                int ly = worldY - record.area.y;

                // The wall's own columns are included: the top of the
                // ground beside the water that is no higher than the bank
                // is bank, even where the painted river reaches it.
                if (lx < 0 || ly < 0 || lx >= width || ly >= height
                        || banked[lx][ly]
                        || !(distance[lx][ly] <= bankThickness)
                        || isExistingWater(worldX, worldY)) {
                    continue;
                }

                float ground = heightAt(worldX, worldY);

                if (!Float.isFinite(ground) || ground == -Float.MAX_VALUE) {
                    continue;
                }

                int z = Math.min(maxZ - 2, blockLevel(ground) + 2);

                while (z > minZ) {
                    Material block = world.getMaterialAt(worldX, worldY, z);
                    if (isSolidBlock(block) && !isReplaceable(block)) {
                        break;
                    }
                    if (isWaterBlock(block)) {
                        z = minZ;
                        break;
                    }
                    z--;
                }

                if (z <= minZ || z + 1 > level[lx][ly] + 1.125f) {
                    continue;
                }

                if (isRiverMaterial(world.getMaterialAt(worldX, worldY, z))) {
                    Material fill = bankMaterialAt(worldX, worldY, z,
                            Math.max(distance[lx][ly], 0.5f));

                    if (fill != null) {
                        world.setMaterialAt(worldX, worldY, z, fill);
                        bankTops.put(columnKey(worldX, worldY), z);
                    }
                }
            }
        }

    }

    /**
     * Replaces the solid blocks that face the river water (the bed, the
     * ledges and the walls of the cliffs) with WorldPainter's custom
     * material chosen in the settings. It can be limited to slopes above or
     * below an angle, and to within a number of blocks of the bank. Does
     * nothing if no material was chosen. Only blocks in the river columns
     * and the columns right beside them are touched, never the bed of
     * existing water, and the top block of the bank is left alone.
     */
    private void replaceBedMaterials(Rectangle area,
            Rectangle exportedArea, MinecraftWorld world) {

        if (materialRules.isEmpty()) {
            return;
        }

        CarveRecord record = carveRecords.get(regionKey(exportedArea));

        if (record == null) {
            return;
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long replaced = 0;
        ArrayList<int[]> pending = new ArrayList<>();

        // The height of the ground in every column (the bed in the river,
        // the terrain beside it), from which the slope is worked out.
        int width = record.area.width;
        int height = record.area.height;
        final int NO_HEIGHT = Integer.MIN_VALUE;
        int[][] ground = new int[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                ground[x][y] = NO_HEIGHT;

                if (record.bedZ[x][y] != Integer.MIN_VALUE) {
                    ground[x][y] = record.bedZ[x][y];
                    continue;
                }

                float terrain = heightAt(
                        record.area.x + x, record.area.y + y);

                if (Float.isFinite(terrain)
                        && terrain != -Float.MAX_VALUE) {
                    ground[x][y] = blockLevel(terrain);
                }
            }
        }

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX++) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                // The bed of existing water (a lake or the sea) keeps the
                // material it has.
                if (isExistingWater(worldX, worldY)) {
                    continue;
                }

                boolean river = isRiverPainted(worldX, worldY);

                // The walls of a channel the river cuts into the ground are
                // covered with the river's materials too, all the way up.
                boolean cutWall = cutIntoTerrain && !river
                        && cutHeights.containsKey(
                        columnKey(worldX, worldY));

                // The ground right beside a cut wall (the steps up the
                // hillside): its faces that look into the channel are part
                // of the wall.
                boolean cutEdge = !river && !cutWall
                        && isNextToCut(worldX, worldY);

                if (!river && !cutWall && !cutEdge
                        && !(isRiverPainted(worldX + 1, worldY)
                        || isRiverPainted(worldX - 1, worldY)
                        || isRiverPainted(worldX, worldY + 1)
                        || isRiverPainted(worldX, worldY - 1))) {
                    continue;
                }

                int lx = worldX - record.area.x;
                int ly = worldY - record.area.y;

                if (lx < 1 || ly < 1 || lx >= width - 1
                        || ly >= height - 1
                        || ground[lx][ly] == NO_HEIGHT) {
                    continue;
                }

                // The slope here in degrees.
                int east = ground[lx + 1][ly] == NO_HEIGHT
                        ? ground[lx][ly] : ground[lx + 1][ly];
                int west = ground[lx - 1][ly] == NO_HEIGHT
                        ? ground[lx][ly] : ground[lx - 1][ly];
                int south = ground[lx][ly + 1] == NO_HEIGHT
                        ? ground[lx][ly] : ground[lx][ly + 1];
                int north = ground[lx][ly - 1] == NO_HEIGHT
                        ? ground[lx][ly] : ground[lx][ly - 1];

                double slopeX = (east - west) / 2.0;
                double slopeY = (south - north) / 2.0;
                double degrees = Math.toDegrees(Math.atan(
                        Math.sqrt(slopeX * slopeX + slopeY * slopeY)));

                // The material whose slope and distance fit, the one that
                // covers the least of the river first.
                int ruleIndex = -1;

                for (int r : bedOrder) {
                    if (materialRules.get(r).matches(degrees,
                            record.bankDistances[lx][ly], river)) {
                        ruleIndex = r;
                        break;
                    }
                }

                if (ruleIndex < 0 && (cutWall || cutEdge)) {
                    // A cut wall is always covered: the first material that
                    // reaches the banks, whatever the slope.
                    // Rules that only reach part of the way out from the
                    // centre of the river can't match ground off the river,
                    // so the wall takes the first rule whose slope fits,
                    // then simply the first rule.
                    for (int r = 0; r < materialRules.size(); r++) {
                        if (materialRules.get(r).matches(degrees,
                                Float.MAX_VALUE, true)) {
                            ruleIndex = r;
                            break;
                        }
                    }

                    if (ruleIndex < 0 && !materialRules.isEmpty()) {
                        ruleIndex = 0;
                    }
                }

                if (ruleIndex < 0) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);

                // Never the surface block or anything above it (grass,
                // flowers, trees): only what is below the ground. On a cut
                // wall the surface block is bare rock, so it is included.
                // The rule for a face that stands under other blocks: a
                // wall, whatever the slope of the ground on top of it, so
                // the top of a cliff never gets the flat bed's material.
                int wallRule = ruleIndex;

                for (int r = 0; r < materialRules.size(); r++) {
                    if (materialRules.get(r).matches(90.0,
                            record.bankDistances[lx][ly], river)) {
                        wallRule = r;
                        break;
                    }
                }

                if (wallRule == ruleIndex) {
                    for (int r = 0; r < materialRules.size(); r++) {
                        if (materialRules.get(r).matches(90.0,
                                Float.MAX_VALUE, true)) {
                            wallRule = r;
                            break;
                        }
                    }
                }

                for (int z = Math.min(maxZ - 2, cutWall ? top : top - 1);
                        z >= Math.max(minZ + 1, top - 40); z--) {

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    if (!isSolidBlock(block)) {
                        continue;
                    }

                    Material above = world.getMaterialAt(worldX, worldY, z + 1);
                    boolean exposed = isWaterBlock(above);

                    if (cutEdge) {
                        // Only the faces that look into the channel.
                        exposed = false;

                        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

                        for (int i = 0; i < sides.length && !exposed; i++) {
                            int nx = worldX + sides[i][0];
                            int ny = worldY + sides[i][1];

                            if (exportedArea.contains(nx, ny)
                                    && (isRiverPainted(nx, ny)
                                    || cutHeights.containsKey(
                                    columnKey(nx, ny)))) {
                                exposed = !isSolidBlock(
                                        world.getMaterialAt(nx, ny, z));
                            }
                        }
                    } else if (cutWall) {
                        // Any block of the face that is open to air or
                        // water above or at the side.
                        exposed = !isSolidBlock(above);

                        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

                        for (int i = 0; i < sides.length && !exposed; i++) {
                            int nx = worldX + sides[i][0];
                            int ny = worldY + sides[i][1];

                            if (exportedArea.contains(nx, ny)) {
                                exposed = !isSolidBlock(
                                        world.getMaterialAt(nx, ny, z));
                            }
                        }
                    } else if (!exposed) {
                        // A wall: open to water or air towards the river.
                        // Not the top of a bank, which is under open sky.
                        boolean bankTop = !river && !isSolidBlock(above);

                        if (!bankTop) {
                            exposed = wallFacesRiver(
                                    world, exportedArea, worldX, worldY, z);
                        }
                    }

                    if (exposed) {
                        // Open above (water or sky): the floor, by the
                        // slope of the column. Under another block it is
                        // only a wall face.
                        boolean floor = isWaterBlock(above)
                                || !isSolidBlock(above);
                        pending.add(new int[] {worldX, worldY, z,
                                floor ? ruleIndex : wallRule});
                    }
                }
            }
        }

        // Decide everything first and write afterwards, so the blocks that
        // have been replaced don't change what counts as exposed.
        for (int[] p : pending) {

            Material material = materialRules.get(p[3]).getMaterial()
                    .getMaterial(MATERIAL_SEED, p[0], p[1], p[2]);

            if (material != null) {
                world.setMaterialAt(p[0], p[1], p[2], material);
                replaced++;
            }
        }

    }

    private static final long MATERIAL_SEED = 0x5249564552L;

    /** Whether a column, or one of the eight around it, is a waterfall's. */
    private boolean besideFall(int worldX, int worldY) {

        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (fallLevels.containsKey(
                        columnKey(worldX + dx, worldY + dy))) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * With Smooth Water off, each river column's water is as high as the
     * ground it was cut from, so the water steps up and down with the
     * terrain. This tidies the result in four ways (nothing is done with
     * Smooth Water on):
     *
     * 1. Where the water is a single block deep and the surface drops by
     *    one block, the solid block under the water at the edge of the drop
     *    becomes water, so the shallow water joins the lower water instead
     *    of being split by a solid block.
     * 2. Water is never higher than the ground beside it: water above the
     *    level of the neighbouring land is removed.
     * 3. Single-block spurs of water poking into the land, and single-block
     *    spurs of land poking into the water, are removed, so the water's
     *    edge is one continuous line.
     * 4. Step 2 is repeated at the end, as step 3 can change the neighbours.
     */
    private void tidyWaterEdge(Rectangle area, MinecraftWorld world) {

        if (smoothWater != 0) {
            return;
        }

        final int NONE = Integer.MIN_VALUE;
        final int width = area.width;
        final int height = area.height;
        final int minZ = world.getMinHeight();
        final Material water = Material.WATER;
        final Material air = Material.get("minecraft:air");

        // Per column: the highest water block (NONE if there is none) and
        // the highest solid block under it (or at the surface of the land).
        final int[][] waterTop = new int[width][height];
        final int[][] solidTop = new int[width][height];
        final boolean[][] known = new boolean[width][height];
        final boolean[][] painted = new boolean[width][height];

        boolean any = false;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                painted[x][y] = isRiverPainted(area.x + x, area.y + y);
                any |= painted[x][y];
            }
        }

        if (!any) {
            return;
        }

        long steps = 0;
        long cut = 0;
        long spurs = 0;

        for (int pass = 0; pass < 3; pass++) {

            for (boolean[] row : known) {
                java.util.Arrays.fill(row, false);
            }

            // Work out every column near the river.
            for (int x = 1; x < width - 1; x++) {
                for (int y = 1; y < height - 1; y++) {

                    boolean near = false;
                    for (int dx = -1; dx <= 1 && !near; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            if (painted[x + dx][y + dy]) {
                                near = true;
                                break;
                            }
                        }
                    }

                    if (!near) {
                        continue;
                    }

                    float terrain = heightAt(area.x + x, area.y + y);

                    if (!Float.isFinite(terrain)
                            || terrain == -Float.MAX_VALUE) {
                        continue;
                    }

                    int start = blockLevel(terrain) + 3;
                    int wTop = NONE;
                    int sTop = NONE;

                    for (int z = start; z >= Math.max(minZ, start - 48);
                            z--) {

                        Material m = world.getMaterialAt(
                                area.x + x, area.y + y, z);

                        if (m == null || m.equals(air)) {
                            continue;
                        }

                        if (isWater(m, water)) {
                            if (wTop == NONE) {
                                wTop = z;
                            }
                            continue;
                        }

                        if (isSolidBlock(m)) {
                            sTop = z;
                            break;
                        }
                    }

                    waterTop[x][y] = sTop == NONE ? NONE : wTop;
                    solidTop[x][y] = sTop;
                    known[x][y] = sTop != NONE;
                }
            }

            int[] dxs = {1, -1, 0, 0};
            int[] dys = {0, 0, 1, -1};
            int changed = 0;

            // 0. Straighten the lines where the water surface steps up or
            // down. The surface of each column follows the ground it was cut
            // from, so a step wanders by a block here and there and has
            // single blocks of the wrong level along it. Blurring the level
            // over a few blocks and rounding it again turns the step into a
            // smooth line (the contour of the blurred level).
            if (pass == 0) {
                final int reach = 4;
                int[][] newTop = new int[width][height];

                for (int x = reach; x < width - reach; x++) {
                    for (int y = reach; y < height - reach; y++) {

                        newTop[x][y] = NONE;

                        if (!known[x][y] || waterTop[x][y] == NONE) {
                            continue;
                        }

                        // The water at and beside a waterfall keeps its
                        // level: the fall is built for it.
                        if (waterfalls && besideFall(area.x + x,
                                area.y + y)) {
                            continue;
                        }

                        long total = 0;
                        int count = 0;

                        for (int dx = -reach; dx <= reach; dx++) {
                            for (int dy = -reach; dy <= reach; dy++) {
                                int nx = x + dx;
                                int ny = y + dy;

                                // Only the columns within a block of this
                                // one's level: a bigger step is a real
                                // step (a fall, a steep slope), not a
                                // wobble in a line, and is left alone.
                                if (known[nx][ny]
                                        && waterTop[nx][ny] != NONE
                                        && Math.abs(waterTop[nx][ny]
                                        - waterTop[x][y]) <= 1) {
                                    total += waterTop[nx][ny];
                                    count++;
                                }
                            }
                        }

                        int blurred = (int) Math.floor(
                                (double) total / count + 0.5);

                        // Never more than a block from where it was.
                        newTop[x][y] = Math.max(waterTop[x][y] - 1,
                                Math.min(waterTop[x][y] + 1, blurred));
                    }
                }

                for (int x = reach; x < width - reach; x++) {
                    for (int y = reach; y < height - reach; y++) {

                        if (newTop[x][y] == NONE
                                || newTop[x][y] == waterTop[x][y]) {
                            continue;
                        }

                        int wx = area.x + x;
                        int wy = area.y + y;
                        int top = waterTop[x][y];
                        int wanted = Math.max(newTop[x][y],
                                solidTop[x][y] + 1);

                        if (wanted > top) {
                            for (int z = top + 1; z <= wanted; z++) {
                                Material m = world.getMaterialAt(wx, wy, z);
                                if (m != null && !m.equals(air)) {
                                    break;
                                }
                                world.setMaterialAt(wx, wy, z, water);
                                top = z;
                            }
                        } else if (wanted < top) {
                            for (int z = wanted + 1; z <= top; z++) {
                                world.setMaterialAt(wx, wy, z, air);
                            }
                            top = wanted;
                        }

                        if (top != waterTop[x][y]) {
                            waterTop[x][y] = top;
                            changed++;
                        }
                    }
                }
            }

            // 1. Shallow water beside a drop in the surface.
            for (int x = 2; x < width - 2; x++) {
                for (int y = 2; y < height - 2; y++) {

                    if (!known[x][y] || waterTop[x][y] == NONE
                            || solidTop[x][y] != waterTop[x][y] - 1) {
                        continue;
                    }

                    boolean drop = false;

                    for (int d = 0; d < 4 && !drop; d++) {
                        int nx = x + dxs[d];
                        int ny = y + dys[d];

                        drop = known[nx][ny]
                                && waterTop[nx][ny] == waterTop[x][y] - 1
                                && solidTop[nx][ny] < waterTop[nx][ny];
                    }

                    int z = solidTop[x][y];
                    Material below = world.getMaterialAt(
                            area.x + x, area.y + y, z - 1);

                    // With Conquest layers the drop is eased with layers
                    // afterwards (see smoothWaterDrops).
                    if (drop && !conquestLayers && below != null
                            && isSolidBlock(below)
                            && !isWater(below, water)) {
                        world.setMaterialAt(area.x + x, area.y + y, z, water);
                        solidTop[x][y] = z - 1;
                        steps++;
                        changed++;
                    }
                }
            }

            // 3. Single-block spurs, in either direction.
            for (int x = 2; x < width - 2; x++) {
                for (int y = 2; y < height - 2; y++) {

                    if (!known[x][y]) {
                        continue;
                    }

                    boolean isWaterColumn = waterTop[x][y] != NONE;
                    int waterNeighbours = 0;
                    int landNeighbours = 0;
                    int level = NONE;

                    for (int d = 0; d < 4; d++) {
                        int nx = x + dxs[d];
                        int ny = y + dys[d];

                        if (!known[nx][ny]) {
                            waterNeighbours = -100;
                            break;
                        }

                        if (waterTop[nx][ny] != NONE) {
                            waterNeighbours++;
                            level = Math.max(level, waterTop[nx][ny]);
                        } else {
                            landNeighbours++;
                        }
                    }

                    if (waterNeighbours < 0) {
                        continue;
                    }

                    int wx = area.x + x;
                    int wy = area.y + y;

                    if (isWaterColumn && landNeighbours >= 3
                            && painted[x][y]) {

                        // A spur of water: turn it back into land at the
                        // height of the bed.
                        Material bed = world.getMaterialAt(wx, wy,
                                solidTop[x][y]);

                        for (int z = solidTop[x][y] + 1;
                                z <= waterTop[x][y]; z++) {
                            world.setMaterialAt(wx, wy, z, bed);
                        }

                        solidTop[x][y] = waterTop[x][y];
                        waterTop[x][y] = NONE;
                        spurs++;
                        changed++;

                    } else if (!isWaterColumn && waterNeighbours >= 3
                            && level != NONE
                            && solidTop[x][y] >= level) {

                        // A spur of land: trim it down to the water, so
                        // the water continues straight across.
                        boolean ok = true;
                        for (int z = level + 1; z <= solidTop[x][y]; z++) {
                            Material m = world.getMaterialAt(wx, wy, z);
                            if (m != null && !m.equals(air)
                                    && !isSolidBlock(m)) {
                                ok = false;
                            }
                        }

                        if (ok && solidTop[x][y] - level <= 3) {
                            for (int z = level + 1; z <= solidTop[x][y]; z++) {
                                world.setMaterialAt(wx, wy, z, air);
                            }
                            world.setMaterialAt(wx, wy, level, water);
                            waterTop[x][y] = level;
                            solidTop[x][y] = level - 1;
                            spurs++;
                            changed++;
                        }
                    }
                }
            }

            // 2. Water higher than the land beside it.
            for (int x = 2; x < width - 2; x++) {
                for (int y = 2; y < height - 2; y++) {

                    if (!known[x][y] || waterTop[x][y] == NONE) {
                        continue;
                    }

                    int allowed = waterTop[x][y];

                    for (int d = 0; d < 4; d++) {
                        int nx = x + dxs[d];
                        int ny = y + dys[d];

                        if (known[nx][ny] && waterTop[nx][ny] == NONE) {
                            allowed = Math.min(allowed, solidTop[nx][ny]);
                        }
                    }

                    allowed = Math.max(allowed, solidTop[x][y] + 1);

                    if (allowed < waterTop[x][y]) {
                        for (int z = allowed + 1; z <= waterTop[x][y]; z++) {
                            world.setMaterialAt(area.x + x, area.y + y, z, air);
                        }
                        waterTop[x][y] = allowed;
                        cut++;
                        changed++;
                    }
                }
            }

            if (changed == 0) {
                break;
            }
        }
    }

    /**
     * The water right up against the wall: a cell beside the wall (air or
     * water) takes the water of the cell on its other side, so the water
     * along the wall is level with the water beside it and carries on in
     * the same direction as the river. It never slopes towards the wall or
     * stops short of it. The water of a fall is left as it is.
     */
    private void alignWallWater(Rectangle exportedArea,
            MinecraftWorld world) {

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        long changed = 0;

        Material falling;

        try {
            falling = Material.WATER.withProperty(Material.LEVEL, 8);
        } catch (RuntimeException e) {
            falling = null;
        }

        for (int pass = 0; pass < 3; pass++) {
            for (int worldX = exportedArea.x + 1;
                    worldX < exportedArea.x + exportedArea.width - 1;
                    worldX++) {
                for (int worldY = exportedArea.y + 1;
                        worldY < exportedArea.y + exportedArea.height - 1;
                        worldY++) {

                    boolean near = false;

                    for (int dx = -2; dx <= 2 && !near; dx++) {
                        for (int dy = -2; dy <= 2; dy++) {
                            if (isRiverPainted(worldX + dx, worldY + dy)) {
                                near = true;
                                break;
                            }
                        }
                    }

                    if (!near || fallLevels.containsKey(
                            columnKey(worldX, worldY))) {
                        continue;
                    }

                    float terrain = heightAt(worldX, worldY);

                    if (!Float.isFinite(terrain)
                            || terrain == -Float.MAX_VALUE) {
                        continue;
                    }

                    int top = blockLevel(terrain);

                    for (int z = Math.min(maxZ - 2, top + 3);
                            z >= Math.max(minZ + 2, top - 80); z--) {

                        Material cell = world.getMaterialAt(worldX, worldY,
                                z);

                        boolean air = cell == null || isAirBlock(cell);

                        if (!air && !isWaterBlock(cell)) {
                            continue;
                        }

                        for (int[] side : sides) {

                            Material wall = world.getMaterialAt(
                                    worldX + side[0], worldY + side[1], z);
                            Material other = world.getMaterialAt(
                                    worldX - side[0], worldY - side[1], z);

                            if (wall == null || isAirBlock(wall)
                                    || isWaterBlock(wall)
                                    || !isSolidBlock(wall)
                                    || isReplaceable(wall)
                                    || !isWaterBlock(other)
                                    || other.equals(cell)
                                    || (falling != null
                                    && (other.equals(falling)
                                    || (cell != null
                                    && cell.equals(falling))))) {
                                continue;
                            }

                            // Only at the surface: where the water beside
                            // it is the top of the water, not deep in it.
                            Material overOther = world.getMaterialAt(
                                    worldX - side[0], worldY - side[1],
                                    z + 1);
                            Material over = world.getMaterialAt(worldX,
                                    worldY, z + 1);

                            if (isWaterBlock(overOther)
                                    || (over != null && !isAirBlock(over)
                                    && !isWaterBlock(over))) {
                                continue;
                            }

                            // Something to hold it: water or ground below.
                            Material under = world.getMaterialAt(worldX,
                                    worldY, z - 1);

                            if (under == null || isAirBlock(under)) {
                                continue;
                            }

                            world.setMaterialAt(worldX, worldY, z, other);
                            changed++;
                            break;
                        }
                    }
                }
            }
        }

    }

    /** A block's name without the shape it is cut to. */
    private static String stemOf(Material material) {

        if (material == null) {
            return stemWorkedOut(null);
        }

        String known = STEMS.get(material);

        if (known == null) {
            String stem = stemWorkedOut(material);
            known = stem == null ? NO_STEM : stem;
            STEMS.put(material, known);
        }

        return known == NO_STEM ? null : known;
    }

    /** The stem of each block already worked out. */
    private static final ConcurrentHashMap<Material, String> STEMS =
            new ConcurrentHashMap<>();
    private static final String NO_STEM = new String("none");

    private static String stemWorkedOut(Material material) {

        String id = blockId(material);

        if (id == null) {
            return null;
        }

        String path = id.substring(id.indexOf(':') + 1);

        for (String suffix : new String[] {"_vertical_slab",
                "_vertical_corner", "_vertical_quarter", "_stairs",
                "_slab", "_layer", "_corner", "_quarter"}) {
            if (path.endsWith(suffix)) {
                path = path.substring(0, path.length() - suffix.length());
                break;
            }
        }

        return path;
    }

    /**
     * The last pass over the walls of the channel: any solid block of the
     * natural ground that still faces the channel (open at its side to the
     * river or the cut) and has been missed by every earlier step, so it is
     * not the wall material, gets the wall material of its column. It
     * leaves the soil under the grass, and anything that already is one of
     * the rules' materials or a shape cut from one.
     */
    private void coverBareWall(Rectangle area, Rectangle exportedArea,
            MinecraftWorld world) {

        if (materialRules.isEmpty() || !cutIntoTerrain) {
            return;
        }

        CarveRecord record = carveRecords.get(regionKey(exportedArea));

        if (record == null) {
            return;
        }

        // The wall's own blocks, from the materials of the rules.
        java.util.HashSet<String> wallStems = new java.util.HashSet<>();
        wallStems.add("blackstone");

        for (MaterialRule rule : materialRules) {
            for (int i = 0; i < 64; i++) {

                Material sample = rule.getMaterial().getMaterial(
                        MATERIAL_SEED, i * 7, i * 13, i * 3);
                String stem = sample == null ? null : stemOf(sample);

                if (stem != null) {
                    wallStems.add(stem);
                }
            }
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        int[][] faces6 = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0},
                {0, 0, 1}, {0, 0, -1}};
        ArrayList<int[]> pending = new ArrayList<>();
        final int REACH = 8;
        long columnsSeen = 0;
        long rockSeen = 0;
        long bareSeen = 0;

        // The columns within reach of the channel: marked from the cut and
        // the river, then spread outwards.
        int w = exportedArea.width;
        int h = exportedArea.height;
        boolean[][] near = new boolean[w][h];

        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int wx = exportedArea.x + x;
                int wy = exportedArea.y + y;
                near[x][y] = cutHeights.containsKey(columnKey(wx, wy))
                        || isRiverPainted(wx, wy);
            }
        }

        for (int pass = 0; pass < 2; pass++) {

            boolean[][] spread = new boolean[w][h];

            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {

                    boolean on = near[x][y];

                    for (int d = 1; d <= REACH && !on; d++) {
                        if (pass == 0) {
                            on = (x - d >= 0 && near[x - d][y])
                                    || (x + d < w && near[x + d][y]);
                        } else {
                            on = (y - d >= 0 && near[x][y - d])
                                    || (y + d < h && near[x][y + d]);
                        }
                    }

                    spread[x][y] = on;
                }
            }

            near = spread;
        }

        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {

                int worldX = exportedArea.x + x;
                int worldY = exportedArea.y + y;

                // River columns are included: the walls of the channel
                // stand inside the painted river as well as beside it.
                if (!near[x][y] || isExistingWater(worldX, worldY)) {
                    continue;
                }

                int lx = worldX - record.area.x;
                int ly = worldY - record.area.y;

                if (lx < 0 || ly < 0 || lx >= record.area.width
                        || ly >= record.area.height) {
                    continue;
                }

                float terrain = heightAt(worldX, worldY);

                if (!Float.isFinite(terrain)
                        || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int top = blockLevel(terrain);
                int ruleIndex = -1;
                columnsSeen++;

                for (int r = 0; r < materialRules.size(); r++) {
                    if (materialRules.get(r).matches(90.0,
                            record.bankDistances[lx][ly], true)
                            || materialRules.get(r).matches(90.0,
                            Float.MAX_VALUE, true)) {
                        ruleIndex = r;
                        break;
                    }
                }

                if (ruleIndex < 0) {
                    ruleIndex = 0;
                }

                Integer bankTop = bankTops.get(columnKey(worldX, worldY));

                // From well above the terrain (the heights can differ from
                // what was written) to well below it.
                for (int z = Math.min(maxZ - 2, top + 40);
                        z >= Math.max(minZ + 1, top - 60); z--) {

                    // The top of the bank is the bank's, not the wall's.
                    if (bankTop != null && z >= bankTop) {
                        continue;
                    }

                    Material block = world.getMaterialAt(worldX, worldY, z);

                    Material over = world.getMaterialAt(
                            worldX, worldY, z + 1);
                    String overId = blockId(over);

                    // The block under a layer of the bed or the bank is
                    // part of it, never the wall.
                    if (overId != null && overId.endsWith("_layer")) {
                        continue;
                    }

                    // Under water it is the floor of the river, which has
                    // its own materials: never the wall's.
                    if (isWaterBlock(over)) {
                        continue;
                    }

                    // Soil left in the wall once the blocks in front of it
                    // were pushed back: under another full block.
                    boolean soil = block != null && isSolidBlock(over)
                            && blockPath(over) != null
                            && block.isNamedOneOf("minecraft:dirt",
                            "minecraft:coarse_dirt", "minecraft:podzol",
                            "minecraft:rooted_dirt", "minecraft:clay",
                            "minecraft:grass_block", "minecraft:dirt_path");

                    if (!soil && (block == null || !block.isNamedOneOf(
                            "minecraft:stone", "minecraft:andesite",
                            "minecraft:diorite", "minecraft:granite",
                            "minecraft:tuff", "minecraft:calcite",
                            "minecraft:deepslate", "minecraft:cobblestone",
                            "minecraft:mossy_cobblestone",
                            "minecraft:gravel", "minecraft:sandstone",
                            "minecraft:red_sandstone",
                            "minecraft:dripstone_block",
                            "minecraft:basalt", "minecraft:smooth_basalt",
                            "minecraft:terracotta"))) {
                        continue;
                    }

                    rockSeen++;

                    // Bare to the air, water or a plant on some face, and
                    // against the wall's own blocks on another: a block of
                    // the original terrain left in the wall.
                    boolean bare = false;
                    boolean againstWall = false;
                    boolean besideLayer = false;

                    for (int i = 0; i < faces6.length; i++) {

                        int nx = worldX + faces6[i][0];
                        int ny = worldY + faces6[i][1];
                        int nz = z + faces6[i][2];

                        if (!exportedArea.contains(nx, ny)) {
                            continue;
                        }

                        Material beside = world.getMaterialAt(nx, ny, nz);

                        // A layer, slab or stair beside soil leaves its face
                        // open above it.
                        String besideId = soil && faces6[i][2] == 0
                                ? blockId(beside) : null;
                        boolean partial = besideId != null
                                && (besideId.endsWith("_layer")
                                || besideId.endsWith("_slab")
                                || besideId.endsWith("_stairs"));

                        if (beside == null || !isSolidBlock(beside)
                                || isReplaceable(beside) || partial) {
                            // Soil that is only open on top is the ground.
                            bare = bare || !soil || faces6[i][2] <= 0;
                        } else {

                            // The thin vertical layers of the wall stand
                            // in front of the ground, and the ground
                            // between and behind them shows through.
                            if (faces6[i][2] == 0
                                    && isThinVerticalShape(beside)) {
                                besideLayer = true;
                            }

                            String stem = stemOf(beside);

                            if (stem != null && wallStems.contains(stem)) {
                                againstWall = true;
                            }
                        }
                    }

                    if (bare) {
                        bareSeen++;
                    }

                    if ((besideLayer && !soil) || (bare && againstWall)) {
                        pending.add(new int[] {worldX, worldY, z, ruleIndex});
                    }
                }
            }
        }

        long covered = 0;

        for (int[] p : pending) {

            Material material = materialRules.get(p[3]).getMaterial()
                    .getMaterial(MATERIAL_SEED, p[0], p[1], p[2]);

            if (material != null) {
                world.setMaterialAt(p[0], p[1], p[2], material);
                covered++;
            }
        }

    }

    /** A block shape and the 3D part of the block it fills. */
    private static final class VolumeShape {
        final long[] slices; // 8 horizontal slices of 8x8 samples, bottom up
        final int kind; // 0 empty, 1 full, 2 layers, 3 slab, 4 quarter,
                        // 5 corner, 6 stairs
        final String facing;
        final int number;
        final int penalty;

        VolumeShape(long[] slices, int kind, String facing, int number,
                int penalty) {
            this.slices = slices;
            this.kind = kind;
            this.facing = facing;
            this.number = number;
            this.penalty = penalty;
        }
    }

    private static long maskOf(java.util.function.BiPredicate<Integer,
            Integer> inside) {

        long mask = 0;

        // i runs west to east, j north to south.
        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                if (inside.test(i, j)) {
                    mask |= 1L << (i * 8 + j);
                }
            }
        }

        return mask;
    }

    private static final java.util.List<VolumeShape> SHAPES = buildShapes();

    private static long[] tall(long mask) {
        long[] slices = new long[8];
        java.util.Arrays.fill(slices, mask);
        return slices;
    }

    private static java.util.List<VolumeShape> buildShapes() {

        java.util.List<VolumeShape> list = new java.util.ArrayList<>();
        long all = -1L;
        int[] arm = {2, 4, 6, 7};

        list.add(new VolumeShape(new long[8], 0, null, 0, 0));
        list.add(new VolumeShape(tall(all), 1, null, 0, 0));

        // Layers: n eighths high over the whole block.
        for (int n = 1; n <= 7; n++) {
            long[] slices = new long[8];
            for (int k = 0; k < n; k++) {
                slices[k] = all;
            }
            list.add(new VolumeShape(slices, 2, null, n, 0));
        }

        // Stairs: the bottom half everywhere and the other half of the
        // block (the side it faces) full height.
        String[] sides = {"north", "east", "south", "west"};
        long[] halves = {
            maskOf((i, j) -> j < 4), maskOf((i, j) -> i >= 4),
            maskOf((i, j) -> j >= 4), maskOf((i, j) -> i < 4)};
        for (int s = 0; s < 4; s++) {
            long[] slices = new long[8];
            for (int k = 0; k < 8; k++) {
                slices[k] = k < 4 ? all : halves[s];
            }
            list.add(new VolumeShape(slices, 6, sides[s], 0, 14));
        }

        for (int n = 1; n <= 3; n++) {
            final int w = 2 * n;
            // For slabs "facing" here is the side that is filled.
            list.add(new VolumeShape(tall(maskOf((i, j) -> j < w)), 3, "north", n, 22));
            list.add(new VolumeShape(tall(maskOf((i, j) -> j >= 8 - w)), 3, "south", n, 22));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i >= 8 - w)), 3, "east", n, 22));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i < w)), 3, "west", n, 22));
        }

        for (int n = 1; n <= 3; n++) {
            final int w = 2 * n;
            // Quarters: facing north fills the south east corner, etc.
            list.add(new VolumeShape(tall(maskOf((i, j) -> i >= 8 - w && j >= 8 - w)), 4, "north", n, 34));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i < w && j >= 8 - w)), 4, "east", n, 34));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i < w && j < w)), 4, "south", n, 34));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i >= 8 - w && j < w)), 4, "west", n, 34));
        }

        for (int n = 1; n <= 4; n++) {
            final int w = arm[n - 1];
            // Corners: facing north fills the east and south sides, etc.
            list.add(new VolumeShape(tall(maskOf((i, j) -> i >= 8 - w || j >= 8 - w)), 5, "north", n, 34));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i < w || j >= 8 - w)), 5, "east", n, 34));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i < w || j < w)), 5, "south", n, 34));
            list.add(new VolumeShape(tall(maskOf((i, j) -> i >= 8 - w || j < w)), 5, "west", n, 34));
        }

        return list;
    }

    private static String opposite(String facing) {
        switch (facing) {
            case "north": return "south";
            case "south": return "north";
            case "east": return "west";
            default: return "east";
        }
    }

    /**
     * The height of the top face of a neighbouring column for the
     * interpolation: the smooth bed in a river column, the top of the
     * ground in a bank column, NaN where there is nothing usable (existing
     * water, outside the area).
     */
    /**
     * The height of the natural floor of the painted river where it lies
     * over existing water, with its fractions so layers can follow it. NaN
     * anywhere else.
     */
    private double lakeTop(int worldX, int worldY) {

        if (!isRiverPainted(worldX, worldY)
                || !isExistingWater(worldX, worldY)) {
            return Double.NaN;
        }

        float terrain = heightAt(worldX, worldY);

        if (!Float.isFinite(terrain) || terrain == -Float.MAX_VALUE) {
            return Double.NaN;
        }

        return terrain + 0.5;
    }

    private double neighbourTop(CarveRecord record, int lx, int ly) {

        if (lx < 0 || ly < 0 || lx >= record.area.width
                || ly >= record.area.height) {
            return Double.NaN;
        }

        if (record.bedZ[lx][ly] != Integer.MIN_VALUE) {
            return record.surface[lx][ly];
        }

        int worldX = record.area.x + lx;
        int worldY = record.area.y + ly;

        if (isRiverPainted(worldX, worldY)) {
            return Double.NaN;
        }

        float terrain = heightAt(worldX, worldY);

        if (!Float.isFinite(terrain) || terrain == -Float.MAX_VALUE) {
            return Double.NaN;
        }

        // The cut wall keeps its fractions, so layers can follow its slope.
        if (cutIntoTerrain && cutHeights.containsKey(
                columnKey(worldX, worldY))) {
            return terrain + 0.5;
        }

        return blockLevel(terrain) + 1.0;
    }

    /**
     * The smooth bed heights with a little more smoothing, for the Conquest
     * shapes. Columns next to the bank stay as they are (they meet the
     * bank, and the outside of bends keeps its cliff); the columns between
     * are eased towards the average of their neighbours.
     */
    private float[][] smoothedSurface(CarveRecord record) {

        int width = record.area.width;
        int height = record.area.height;
        float[][] current = new float[width][height];
        boolean[][] movable = new boolean[width][height];
        boolean[][] carved = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                carved[x][y] = record.bedZ[x][y] != Integer.MIN_VALUE;
                current[x][y] = record.surface[x][y];
            }
        }

        for (int x = 1; x < width - 1; x++) {
            for (int y = 1; y < height - 1; y++) {
                if (!carved[x][y] || Float.isNaN(record.bedFrac[x][y])) {
                    continue;
                }
                movable[x][y] = carved[x + 1][y] && carved[x - 1][y]
                        && carved[x][y + 1] && carved[x][y - 1]
                        && carved[x + 1][y + 1] && carved[x - 1][y - 1]
                        && carved[x + 1][y - 1] && carved[x - 1][y + 1];
            }
        }

        for (int pass = 0; pass < SHAPE_SMOOTH_PASSES; pass++) {
            float[][] next = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    next[x][y] = current[x][y];

                    if (!movable[x][y]) {
                        continue;
                    }

                    float sum = 0;
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            if (dx != 0 || dy != 0) {
                                sum += current[x + dx][y + dy];
                            }
                        }
                    }

                    float eased = 0.4f * current[x][y] + 0.6f * sum / 8.0f;

                    // Smoothing only moves the bed a little, so the river
                    // keeps its depth.
                    // It is never raised, so it can't come up into the
                    // water's surface.
                    next[x][y] = Math.max(record.surface[x][y] - 0.75f,
                            Math.min(record.surface[x][y], eased));
                }
            }

            current = next;
        }

        return current;
    }

    private static final int SHAPE_SMOOTH_PASSES = 4;

    // How many times the water surface is smoothed along the river.
    private static final int CONQUEST_BED_LOWERING = 3;
    private static final int DROP_REACH = 10;
    private static final int BUMP_REACH = 4;
    private static final float BUMP_MAX_LOWERING = 2.0f;
    private static final int WATER_ALONG_PASSES = 20;
    private static final int WATER_BLUR_PASSES = 10;

    /**
     * Fills one block with the shape that best fits the part of it under
     * the surface (slices: the 8x8 samples under the surface at each eighth
     * of the block's height). Counts {layers, stairs, vertical, full}.
     *
     * In a river column the block is the bed's; in a bank column (beside
     * the river) it is the ground's own block and is only reshaped if a
     * shape fits the surface clearly better than the whole block.
     */
    private void fitBlock(MinecraftWorld world, int x, int y, int z,
            long[] slices, Material under, boolean bank, boolean wall,
            long[] counts) {

        Material current = world.getMaterialAt(x, y, z);
        boolean empty = isWaterBlock(current) || isAirBlock(current);

        if (bank ? empty || !isSolidBlock(current)
                : !empty && !isSolidBlock(current)) {
            return;
        }

        Material base = bank ? current : under;
        String path = soilAsDirt(blockPath(base));

        boolean layersOk = layerMaterial(base, 4) != null;
        boolean stairsOk = useStairs && path != null
                && stairsId(base, path) != null;
        boolean verticalOk = useVerticalSlabs && path != null
                && ConquestLayerBlocks.hasVerticalSlab(path);
        boolean quarterOk = verticalOk
                && ConquestLayerBlocks.hasVerticalQuarter(path);
        boolean cornerOk = verticalOk
                && ConquestLayerBlocks.hasVerticalCorner(path);

        if (!layersOk && !stairsOk && !verticalOk) {
            return;
        }

        // Layers and stairs cover the whole block underneath them, so they
        // need a whole block under them: not air, water or another shape.
        Material below = world.getMaterialAt(x, y, z - 1);
        boolean belowFull = below != null && isSolidBlock(below)
                && !isShapeBlock(below);

        VolumeShape best = null;
        int bestCost = Integer.MAX_VALUE;
        int fullCost = 0;

        for (VolumeShape shape : SHAPES) {

            if ((shape.kind == 2 && !layersOk)
                    || (shape.kind == 6 && !stairsOk)
                    || (shape.kind >= 3 && shape.kind <= 5 && !verticalOk)
                    || (shape.kind == 4 && !quarterOk)
                    || (shape.kind == 5 && !cornerOk)) {
                continue;
            }

            if (bank && !belowFull && (shape.kind == 2 || shape.kind == 6)) {
                continue;
            }

            // No thin slivers on a cut wall: a vertical slab, quarter or
            // corner has to be at least half a block thick.
            if (wall && shape.kind >= 3 && shape.kind <= 5
                    && shape.number == 1) {
                continue;
            }

            // Stairs and vertical shapes cost little on a cut wall, so the
            // face is smoothed with them rather than left in whole blocks.
            int cost = wall ? shape.penalty / 4 : shape.penalty;
            for (int k = 0; k < 8; k++) {
                cost += Long.bitCount(slices[k] ^ shape.slices[k]);
            }

            if (shape.kind == 1) {
                fullCost = cost;
            }

            if (cost < bestCost) {
                bestCost = cost;
                best = shape;
            }
        }

        if (best == null || best.kind == 0) {
            return;
        }

        if (!empty && (best.kind == 1 || bestCost + (bank && !wall ? 16 : 0)
                >= fullCost)) {
            return;
        }

        boolean water;

        if (bank) {
            // Blocks on the bank are dry, unless there is water over them.
            water = isWaterBlock(world.getMaterialAt(x, y, z + 1));
        } else {
            water = isWaterBlock(current) || isWaterBlock(
                    world.getMaterialAt(x, y, z + 1));
        }

        Material block;

        switch (best.kind) {
            case 1:
                block = base;
                counts[3]++;
                break;
            case 2:
                block = layerMaterial(base, best.number, water);
                counts[0]++;
                break;
            case 3:
                // Slabs are turned half way round from the side they fill.
                block = shapeMaterial(water, "conquest:"
                        + ConquestLayerBlocks.verticalSlabName(path)
                        + "_vertical_slab", "facing", opposite(best.facing),
                        "layer", String.valueOf(best.number));
                counts[2]++;
                break;
            case 4:
                block = shapeMaterial(water, "conquest:"
                        + ConquestLayerBlocks.verticalQuarterName(path)
                        + "_vertical_quarter", "facing", best.facing,
                        "layer", String.valueOf(best.number));
                counts[2]++;
                break;
            case 5:
                block = shapeMaterial(water, "conquest:"
                        + ConquestLayerBlocks.verticalCornerName(path)
                        + "_vertical_corner", "facing", best.facing,
                        "layer", String.valueOf(best.number));
                counts[2]++;
                break;
            default:
                block = shapeMaterial(water, stairsId(base, path), "facing",
                        best.facing, "half", "bottom", "shape", "straight");
                counts[1]++;
                break;
        }

        if (block != null) {
            world.setMaterialAt(x, y, z, block);

            if (best.kind >= 3 && best.kind <= 5) {
                backVerticalShape(world, x, y, z, best.kind, best.facing,
                        base);
            }
        }
    }

    /**
     * The blocks behind a vertical slab, quarter or corner (on the side it
     * fills) become the material of the layer, so no other rock shows
     * through behind it.
     */
    private void backVerticalShape(MinecraftWorld world, int x, int y, int z,
            int kind, String facing, Material base) {

        int[][] sides;

        if (kind == 3) {
            sides = new int[][] {direction(facing)};
        } else {
            // Quarters and corners fill two sides: north east and south
            // for "north", and so on round.
            switch (facing) {
                case "north":
                    sides = new int[][] {{1, 0}, {0, 1}};
                    break;
                case "east":
                    sides = new int[][] {{-1, 0}, {0, 1}};
                    break;
                case "south":
                    sides = new int[][] {{-1, 0}, {0, -1}};
                    break;
                default:
                    sides = new int[][] {{1, 0}, {0, -1}};
                    break;
            }
        }

        Material full = Material.get(base.name);

        for (int[] side : sides) {
            int nx = x + side[0];
            int ny = y + side[1];
            Material behind = world.getMaterialAt(nx, ny, z);

            if (behind == null || !isSolidBlock(behind)
                    || behind.name.equals(full.name)
                    || isShapeBlock(behind)) {
                continue;
            }

            // Not the top of the ground, which keeps its soil and grass (but
            // soil under a block of the wall is not the top).
            Material above = world.getMaterialAt(nx, ny, z + 1);
            boolean covered = above != null && isSolidBlock(above)
                    && (above.name.equals(full.name) || isShapeBlock(above));

            if ((isGroundSurface(nx, ny, z) && !covered)
                    || !isSolidBlock(above)) {
                continue;
            }

            world.setMaterialAt(nx, ny, z, full);
        }
    }

    /**
     * Whether this block is at or above the surface of the terrain in its
     * column. Plants growing on the ground count as solid, so the block
     * above can't tell the top of the ground apart.
     */
    private boolean isGroundSurface(int x, int y, int z) {

        float terrain = heightAt(x, y);

        if (!Float.isFinite(terrain) || terrain == -Float.MAX_VALUE) {
            return false;
        }

        return z >= blockLevel(terrain) - 1;
    }

    private static int[] direction(String facing) {
        switch (facing) {
            case "north": return new int[] {0, -1};
            case "south": return new int[] {0, 1};
            case "east": return new int[] {1, 0};
            default: return new int[] {-1, 0};
        }
    }

    private static boolean isShapeBlock(Material material) {
        return material.name.startsWith("conquest:")
                || material.name.endsWith("_slab")
                || material.name.endsWith("_stairs");
    }

    /** The 8x8 interpolated surface heights for a column; returns {min, max}. */
    /** 1 up to the default steepness, and rising steeply above it. */
    private float steepnessSqueeze() {
        return 1.0f + Math.max(0, riverSteepness - 5) * 0.6f;
    }

    /** How far a cut wall's surface is lifted when shapes are fitted. */
    private static final double WALL_FILL = 0.25;

    private static double[] sampleSurface(double own, double[][] around,
            double[] heights) {

        double minHeight = Double.MAX_VALUE;
        double maxHeight = -Double.MAX_VALUE;

        for (int i = 0; i < 8; i++) {
            for (int j = 0; j < 8; j++) {
                double px = (i + 0.5) / 8 - 0.5;
                double py = (j + 0.5) / 8 - 0.5;
                int gx = px < 0 ? 0 : 2;
                int gy = py < 0 ? 0 : 2;
                double tx = Math.abs(px);
                double ty = Math.abs(py);
                double h = (1 - tx) * (1 - ty) * own
                        + tx * (1 - ty) * around[gx][1]
                        + (1 - tx) * ty * around[1][gy]
                        + tx * ty * around[gx][gy];
                heights[i * 8 + j] = h;
                minHeight = Math.min(minHeight, h);
                maxHeight = Math.max(maxHeight, h);
            }
        }

        return new double[] {minHeight, maxHeight};
    }

    /** The part of a block under the surface, in eighths; true if all of it. */
    private static boolean sliceBlock(double[] heights, int z, long[] slices) {

        java.util.Arrays.fill(slices, 0L);
        boolean everything = true;

        for (int s = 0; s < 64; s++) {
            double h = heights[s] - z;
            int solid = h >= 1.0 ? 8 : h <= 0.0 ? 0
                    : (int) Math.floor(h * 8.0 + 0.5);

            for (int k = 0; k < solid; k++) {
                slices[k] |= 1L << s;
            }

            if (solid < 8) {
                everything = false;
            }
        }

        return everything;
    }

    /**
     * Puts Conquest Reforged blocks on the riverbed (and the cliffs beside
     * it) so that the surface follows the smooth curve of the height map
     * instead of whole-block steps. The heights of the columns are
     * interpolated between the block centres. Every block is then given the
     * shape (a full block, layers, stairs, a vertical slab, corner or
     * quarter) that fills the most similar part of the block to what the
     * surface leaves of it, so gentle parts come out as layers, the middle
     * as stairs and steep parts as vertical blocks, merging into each other.
     */
    private void placeBedLayers(Rectangle exportedArea, MinecraftWorld world) {

        if (!conquestLayers) {
            return;
        }

        CarveRecord record = carveRecords.get(regionKey(exportedArea));

        if (record == null) {
            return;
        }

        int minZ = world.getMinHeight();
        int maxZ = world.getMaxHeight();
        long[] counts = new long[4];
        long skippedNoBed = 0;
        long skippedNotSolid = 0;
        long skippedNoWater = 0;
        long columns = 0;
        long bankColumns = 0;

        float[][] smooth = smoothedSurface(record);
        double[] heights = new double[64];
        long[] slices = new long[8];

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX++) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY++) {

                int lx = worldX - record.area.x;
                int ly = worldY - record.area.y;

                if (lx < 1 || ly < 1 || lx >= record.area.width - 1
                        || ly >= record.area.height - 1) {
                    continue;
                }

                boolean river = isRiverPainted(worldX, worldY);
                int bedZ = record.bedZ[lx][ly];
                boolean carvedHere = bedZ != Integer.MIN_VALUE;

                // The painted river over water that was already there (a
                // lake or the sea): nothing is carved, but the natural
                // floor of it is shaped like the bed beside it.
                boolean lakeBed = river && !carvedHere
                        && isExistingWater(worldX, worldY);

                if (river && isExistingWater(worldX, worldY) && !lakeBed) {
                    continue;
                }

                if (river && !carvedHere && !lakeBed) {
                    continue;
                }

                double own;
                int groundZ;
                int topZ;

                if (carvedHere) {

                    if (Float.isNaN(record.bedFrac[lx][ly]) || bedZ <= minZ + 1
                            || bedZ + 3 >= maxZ) {
                        skippedNoBed++;
                        continue;
                    }

                    Material under = world.getMaterialAt(
                            worldX, worldY, bedZ);

                    if (!isSolidBlock(under)) {
                        skippedNotSolid++;
                        continue;
                    }

                    Material aboveBed = world.getMaterialAt(
                            worldX, worldY, bedZ + 1);

                    if (!isWaterBlock(aboveBed) && !isAirBlock(aboveBed)) {
                        skippedNoWater++;
                        continue;
                    }

                    own = smooth[lx][ly];
                    float ground = heightAt(worldX, worldY);
                    groundZ = Float.isFinite(ground)
                            && ground != -Float.MAX_VALUE
                            ? blockLevel(ground) : bedZ + 4;
                    topZ = groundZ;

                    // Never in the block the water's surface is in, unless
                    // it is a full block of water: shapes there would
                    // break the surface.
                    if (record.waterTop != null
                            && !record.waterFull[lx][ly]) {
                        topZ = Math.min(topZ, record.waterTop[lx][ly] - 1);
                    }
                    columns++;
                } else {

                    // A bank column beside the river: only those touching a
                    // carved column.
                    boolean touching = lakeBed;
                    for (int dx = -1; dx <= 1 && !touching; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            if (record.bedZ[lx + dx][ly + dy]
                                    != Integer.MIN_VALUE) {
                                touching = true;
                                break;
                            }
                        }
                    }

                    // The eroded walls of a channel the river cuts into the
                    // ground get the same shapes all the way up.
                    if (!touching && !(cutIntoTerrain
                            && cutHeights.containsKey(
                            columnKey(worldX, worldY)))) {
                        continue;
                    }

                    double terrain = lakeBed ? lakeTop(worldX, worldY)
                            : neighbourTop(record, lx, ly);

                    if (Double.isNaN(terrain)) {
                        continue;
                    }

                    own = terrain;
                    float groundHeight = heightAt(worldX, worldY);
                    groundZ = Float.isFinite(groundHeight)
                            && groundHeight != -Float.MAX_VALUE
                            ? blockLevel(groundHeight)
                            : (int) Math.round(terrain) - 1;
                    topZ = groundZ - 1; // the surface block stays as it is

                    // The floor of a lake is under water: its top block is
                    // shaped too.
                    if (lakeBed) {
                        topZ = groundZ;
                    }

                    // On the eroded wall of a cut channel the top block is
                    // bare rock and part of the face, so it is shaped too.
                    if (cutIntoTerrain && cutHeights.containsKey(
                            columnKey(worldX, worldY))) {
                        topZ = groundZ;
                    }
                    bankColumns++;
                }

                // The heights round this column: 3x3 columns.
                double[][] around = new double[3][3];
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        double value;
                        if (dx == 0 && dy == 0) {
                            value = own;
                        } else if (record.bedZ[lx + dx][ly + dy]
                                != Integer.MIN_VALUE) {
                            value = smooth[lx + dx][ly + dy];
                        } else {
                            value = neighbourTop(record, lx + dx, ly + dy);

                            if (lakeBed && Double.isNaN(value)) {
                                value = lakeTop(worldX + dx, worldY + dy);
                            }
                        }
                        around[dx + 1][dy + 1] =
                                Double.isNaN(value) ? own : value;
                    }
                }

                double[] range = sampleSurface(own, around, heights);

                // On a cut wall the surface is lifted a little, so a wedge
                // of rock is rounded up to a stair or slab instead of being
                // trimmed to a thin sliver.
                if (!carvedHere && cutIntoTerrain && !lakeBed) {
                    for (int i = 0; i < heights.length; i++) {
                        heights[i] += WALL_FILL;
                    }
                    range[0] += WALL_FILL;
                    range[1] += WALL_FILL;
                }
                int zLow = carvedHere ? bedZ - 1
                        : Math.max(groundZ - 8, (int) Math.floor(range[0]));
                int zHigh = Math.min(Math.min(topZ,
                        carvedHere ? bedZ + 6 : groundZ),
                        (int) Math.floor(range[1]));
                Material under = carvedHere
                        ? world.getMaterialAt(worldX, worldY, bedZ) : null;

                for (int z = zLow; z <= zHigh && z + 1 < maxZ; z++) {

                    boolean everything = sliceBlock(heights, z, slices);

                    if (everything) {
                        if (carvedHere) {
                            Material current = world.getMaterialAt(
                                    worldX, worldY, z);
                            if (isWaterBlock(current)
                                    || isAirBlock(current)) {
                                world.setMaterialAt(worldX, worldY, z,
                                        under);
                                counts[3]++;
                            }
                        }
                        continue;
                    }

                    // A cut wall takes a layer or stair wherever it fits
                    // better; only the bank outside it needs a clear win.
                    boolean cutWall = cutIntoTerrain || lakeBed;
                    fitBlock(world, worldX, worldY, z, slices, under,
                            !carvedHere, cutWall, counts);
                }
            }
        }
    }

    /**
     * With Smooth Water off and Conquest layers on: where the water surface
     * steps down from one column to the next, the bed on the higher side
     * does not end in a wall. It starts level with the lower bed at the
     * step and rises in layers, a quarter of a block for each block away
     * from the step, until it meets the bed's own height. Only ever lowers
     * the bed; the water surface keeps its step.
     */
    private static final int RAMP_MAX = 28;

    private void smoothWaterDrops(Rectangle area, MinecraftWorld world) {

        if (smoothWater != 0 || !conquestLayers) {
            return;
        }

        final int NONE = Integer.MIN_VALUE;
        final int width = area.width;
        final int height = area.height;
        final int minZ = world.getMinHeight();
        final Material water = Material.WATER;
        final int[] dxs = {1, -1, 0, 0};
        final int[] dys = {0, 0, 1, -1};
        final int[][] waterTop = new int[width][height];
        final int[][] solidTop = new int[width][height];
        final Material[][] solid = new Material[width][height];
        final float[][] surface = new float[width][height];
        final boolean[][] known = new boolean[width][height];
        final boolean[][] painted = new boolean[width][height];
        final boolean[][] shaped = new boolean[width][height];
        final int[][] dist = new int[width][height];
        final int[][] reach = new int[width][height];
        final float[][] base = new float[width][height];
        boolean any = false;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                painted[x][y] = isRiverPainted(area.x + x, area.y + y);
                any |= painted[x][y];
            }
        }

        if (!any) {
            return;
        }

        for (int x = 1; x < width - 1; x++) {
            for (int y = 1; y < height - 1; y++) {

                boolean near = false;
                for (int dx = -1; dx <= 1 && !near; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        if (painted[x + dx][y + dy]) {
                            near = true;
                            break;
                        }
                    }
                }

                if (!near) {
                    continue;
                }

                float terrain = heightAt(area.x + x, area.y + y);

                if (!Float.isFinite(terrain) || terrain == -Float.MAX_VALUE) {
                    continue;
                }

                int start = blockLevel(terrain) + 3;
                int wTop = NONE;

                for (int z = start; z >= Math.max(minZ, start - 48); z--) {

                    Material m = world.getMaterialAt(
                            area.x + x, area.y + y, z);

                    if (m == null || !isSolidBlock(m)) {
                        if (m != null && isWaterBlock(m) && wTop == NONE) {
                            wTop = z;
                        }
                        continue;
                    }

                    if (isWaterlogged(m) && wTop == NONE) {
                        wTop = z;
                    }

                    String name = m.name;
                    shaped[x][y] = name.endsWith("_stairs")
                            || name.contains("_vertical_");
                    solidTop[x][y] = z;
                    solid[x][y] = m;
                    surface[x][y] = z + eighthsOf(m) / 8.0f;
                    known[x][y] = true;
                    break;
                }

                waterTop[x][y] = known[x][y] ? wTop : NONE;
            }
        }

        // A block of the bed that stands with open air above it, between
        // water that is higher on one side and lower on the other, is the
        // gravel that peeks out at the corner of a step. It takes the
        // level of the higher water beside it, so the two waters meet.
        final int[][] covered = new int[width][height];
        for (int x = 2; x < width - 2; x++) {
            for (int y = 2; y < height - 2; y++) {

                if (!known[x][y] || !painted[x][y] || shaped[x][y]
                        || waterTop[x][y] != NONE
                        || solid[x][y] == null
                        || eighthsOf(solid[x][y]) < 8) {
                    continue;
                }

                int high = NONE;
                boolean lower = false;

                for (int d = 0; d < 4; d++) {
                    int nx = x + dxs[d];
                    int ny = y + dys[d];

                    if (!known[nx][ny] || waterTop[nx][ny] == NONE) {
                        continue;
                    }

                    if (waterTop[nx][ny] > solidTop[x][y]) {
                        high = Math.max(high, waterTop[nx][ny]);
                    } else if (waterTop[nx][ny] <= solidTop[x][y]
                            && surface[nx][ny] < surface[x][y]) {
                        lower = true;
                    }
                }

                if (high != NONE && lower) {
                    covered[x][y] = high;
                }
            }
        }

        for (int x = 2; x < width - 2; x++) {
            for (int y = 2; y < height - 2; y++) {
                if (covered[x][y] != 0) {
                    waterTop[x][y] = covered[x][y];
                }
            }
        }

        java.util.List<int[]> sources = new java.util.ArrayList<>();

        // The columns on the higher side of a step in the water, beside the
        // lower water.
        for (int x = 2; x < width - 2; x++) {
            for (int y = 2; y < height - 2; y++) {

                if (!known[x][y] || !painted[x][y] || waterTop[x][y] == NONE
                        || (waterfalls && besideFall(area.x + x,
                                area.y + y))) {
                    continue;
                }

                float lowest = Float.MAX_VALUE;
                int drop = 0;

                for (int d = 0; d < 4; d++) {
                    int nx = x + dxs[d];
                    int ny = y + dys[d];

                    if (known[nx][ny] && waterTop[nx][ny] != NONE
                            && waterTop[nx][ny] < waterTop[x][y]
                            && surface[nx][ny] < surface[x][y]) {
                        lowest = Math.min(lowest, surface[nx][ny]);
                        drop = Math.max(drop,
                                waterTop[x][y] - waterTop[nx][ny]);
                    }
                }

                // Only where the bed itself drops by half a block or more
                // is there a ramp to make; over a bed that hardly changes
                // the layers already meet, and a ramp would only dig a
                // trough in it.
                if (drop > 0 && surface[x][y] - lowest >= 0.5f) {
                    dist[x][y] = 1;
                    reach[x][y] = Math.min(28, 8 * drop + 4);
                    base[x][y] = lowest;
                    sources.add(new int[] {x, y});
                }
            }
        }

        // Each column near a step takes the lowest bed level at the step
        // and rises an eighth of a block for each block of straight-line
        // distance from the nearest column at the step, so the ramp is a
        // smooth slope even where the step runs diagonally.
        final float[][] best = new float[width][height];
        final float[][] startLevel = new float[width][height];
        final float[][] colReach = new float[width][height];
        for (int x = 0; x < width; x++) {
            java.util.Arrays.fill(best[x], Float.MAX_VALUE);
        }

        for (int[] c : sources) {

            final int rr = (int) reach[c[0]][c[1]];

            for (int dx = -rr; dx <= rr; dx++) {
                for (int dy = -rr; dy <= rr; dy++) {

                    int nx = c[0] + dx;
                    int ny = c[1] + dy;

                    if (nx < 2 || ny < 2 || nx >= width - 2
                            || ny >= height - 2 || !known[nx][ny]
                            || !painted[nx][ny]
                            || waterTop[nx][ny] != waterTop[c[0]][c[1]]) {
                        continue;
                    }

                    float d = 1f + (float) Math.sqrt(dx * dx + dy * dy);

                    if (d <= rr && d < best[nx][ny]) {
                        best[nx][ny] = d;
                        colReach[nx][ny] = rr;
                        startLevel[nx][ny] = base[c[0]][c[1]];
                    }
                }
            }
        }

        // From the lowest level at the step the bed rises in a straight
        // line to meet the bed's own height exactly at the end of the
        // ramp, so the ramp never ends in a wall, even where the bed
        // itself climbs steeply.
        float[][] target2 = new float[width][height];
        for (int x = 0; x < width; x++) {
            java.util.Arrays.fill(target2[x], Float.NaN);
        }
        for (int x = 2; x < width - 2; x++) {
            for (int y = 2; y < height - 2; y++) {

                if (best[x][y] == Float.MAX_VALUE) {
                    continue;
                }

                float gap = surface[x][y] - startLevel[x][y];

                if (gap <= 0.06f) {
                    continue;
                }

                float length = colReach[x][y];

                if (best[x][y] >= length) {
                    continue;
                }

                float t = Math.max(0f, (best[x][y] - 1.5f) / (length - 1.5f));
                target2[x][y] = startLevel[x][y] + gap * t;
            }
        }

        // Two light passes of averaging take out the steps between
        // neighbouring columns, away from the step itself.
        for (int pass = 0; pass < 6; pass++) {
            float[][] next = new float[width][height];
            for (int x = 0; x < width; x++) {
                next[x] = target2[x].clone();
            }
            for (int x = 3; x < width - 3; x++) {
                for (int y = 3; y < height - 3; y++) {

                    if (Float.isNaN(target2[x][y]) || best[x][y] <= 2.5f) {
                        continue;
                    }

                    float sum = 2f * target2[x][y];
                    float count = 2f;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            if (dx != 0 || dy != 0) {
                                // A column outside the ramp stays at the
                                // bed's own height, so the ramp's outer
                                // edge is held up to it.
                                float v = target2[x + dx][y + dy];
                                sum += Float.isNaN(v) ? surface[x + dx][y + dy]
                                        : v;
                                count += 1f;
                            }
                        }
                    }

                    next[x][y] = sum / count;
                }
            }
            target2 = next;
        }

        for (int x = 2; x < width - 2; x++) {
            for (int y = 2; y < height - 2; y++) {

                if (Float.isNaN(target2[x][y]) || shaped[x][y]) {
                    continue;
                }

                float target = target2[x][y];

                if (target >= surface[x][y] - 0.06f) {
                    continue;
                }

                int zt = (int) Math.floor(target);
                int eighths = Math.round((target - zt) * 8.0f);

                if (eighths >= 8) {
                    zt++;
                    eighths = 0;
                }

                if (zt > solidTop[x][y]) {
                    continue;
                }

                Material layer = null;

                if (eighths > 0) {
                    layer = layerMaterial(layerBase(solid[x][y]), eighths,
                            true);

                    if (layer == null) {
                        continue;
                    }
                }

                int wx = area.x + x;
                int wy = area.y + y;
                int firstWater = layer != null ? zt + 1 : zt;

                int fillTop = covered[x][y] != 0
                        ? Math.max(solidTop[x][y], covered[x][y])
                        : solidTop[x][y];

                for (int z = firstWater; z <= fillTop; z++) {
                    world.setMaterialAt(wx, wy, z, water);
                }

                if (layer != null) {
                    world.setMaterialAt(wx, wy, zt, layer);
                }
            }
        }
    }

    /** How many eighths of its block a layer or slab fills (8 if full). */
    private static int eighthsOf(Material block) {

        String name = block.name;

        if (!(name.endsWith("_layer") || name.endsWith("_slab"))) {
            return 8;
        }

        for (int n = 1; n <= 8; n++) {
            Material tried = block.withProperty("layers",
                    Integer.toString(n));

            if (tried != null && tried.equals(block)) {
                return n;
            }
        }

        return 8;
    }

    /** Ground blocks that belong to the game itself, not to Conquest. */
    private static final java.util.Set<String> VANILLA_STEMS =
            new java.util.HashSet<>(java.util.Arrays.asList("stone",
            "gravel", "sand", "red_sand", "dirt", "coarse_dirt", "podzol",
            "mycelium", "grass_block", "rooted_dirt", "clay", "mud",
            "cobblestone", "mossy_cobblestone", "andesite", "diorite",
            "granite", "tuff", "calcite", "deepslate", "sandstone",
            "red_sandstone", "terracotta", "basalt", "smooth_basalt",
            "dripstone_block", "blackstone", "polished_blackstone",
            "polished_blackstone_bricks", "snow_block", "packed_ice",
            "ice", "netherrack", "end_stone", "bricks", "stone_bricks",
            "smooth_stone", "obsidian", "bedrock", "moss_block"));

    /**
     * The full block a material's shapes are cut from. The river's own
     * materials come first, since they carry the right name; otherwise a
     * game block keeps the game's namespace and anything else (dark gray
     * granite, limestone and the like) is Conquest's own.
     */
    private final ConcurrentHashMap<String, Material> fullBlocks =
            new ConcurrentHashMap<>();

    private Material fullBlockOfStem(String stem) {

        Material known = fullBlocks.get(stem);

        if (known == null) {
            known = findFullBlockOfStem(stem);

            if (known != null) {
                fullBlocks.put(stem, known);
            }
        }

        return known;
    }

    private Material findFullBlockOfStem(String stem) {

        java.util.List<java.util.List<MaterialRule>> lists =
                java.util.Arrays.asList(materialRules, bankRules);

        for (java.util.List<MaterialRule> rules : lists) {
            for (MaterialRule rule : rules) {

                if (rule.getMaterial() == null) {
                    continue;
                }

                for (int i = 0; i < 16; i++) {
                    Material sample = rule.getMaterial().getMaterial(
                            MATERIAL_SEED, i * 7, i * 13, i * 3);

                    if (sample != null && !isShapeBlock(sample)
                            && stem.equals(stemOf(sample))) {
                        return sample;
                    }
                }
            }
        }

        return Material.get((VANILLA_STEMS.contains(stem)
                ? "minecraft:" : "conquest:") + stem);
    }

    /**
     * The block a layer or slab is made of (conquest:blackstone_layer gives
     * conquest:blackstone's own layers back); any other block is its own.
     */
    private Material layerBase(Material block) {

        String name = block.name;

        if (name.startsWith("conquest:")
                && (name.endsWith("_layer") || name.endsWith("_slab"))) {
            String stem = name.substring("conquest:".length(),
                    name.lastIndexOf('_'));
            try {
                return fullBlockOfStem(stem);
            } catch (RuntimeException e) {
                return block;
            }
        }

        return block;
    }

    /**
     * The stairs block for a material: Conquest's own if it has one,
     * otherwise the vanilla stairs for a vanilla block (stone has no
     * Conquest stairs). Null if there is none.
     */
    private static String stairsId(Material under, String path) {

        if (ConquestLayerBlocks.hasStairs(path)) {
            return "conquest:" + ConquestLayerBlocks.stairsName(path) + "_stairs";
        }

        String id = blockId(under);
        String vanilla = id != null && id.startsWith("minecraft:")
                ? ConquestLayerBlocks.vanillaStairs(path) : null;

        // Conquest has no stairs for blackstone, but the game does.
        if (vanilla == null && id != null && id.startsWith("minecraft:")
                && (path.equals("blackstone")
                || path.equals("polished_blackstone")
                || path.equals("polished_blackstone_bricks"))) {
            vanilla = path + "_stairs";
        }

        return vanilla == null ? null : "minecraft:" + vanilla;
    }

    private static final String[] CLOCKWISE =
            {"north", "east", "south", "west"};

    /** A facing turned clockwise by the setting's quarter turns. */
    private String turned(String facing) {

        for (int i = 0; i < 4; i++) {
            if (CLOCKWISE[i].equals(facing)) {
                return CLOCKWISE[(i + verticalTurn) % 4];
            }
        }

        return facing;
    }

    private static boolean isAirBlock(Material material) {
        return material != null && material.isNamedOneOf(
                "minecraft:air", "minecraft:cave_air");
    }

    private static boolean isCarved(CarveRecord record, int lx, int ly) {
        return lx >= 0 && ly >= 0 && lx < record.area.width
                && ly < record.area.height
                && record.bedZ[lx][ly] != Integer.MIN_VALUE
                && !Float.isNaN(record.bedFrac[lx][ly]);
    }

    /**
     * The slope of the smooth bed along x (or y) at a river column, from
     * the neighbouring river columns only: central where both sides are
     * river, one-sided where one is bank, flat where neither is.
     */
    private double gradient(CarveRecord record, int lx, int ly, float top,
            boolean alongX) {

        int dx = alongX ? 1 : 0;
        int dy = alongX ? 0 : 1;
        boolean plus = isCarved(record, lx + dx, ly + dy);
        boolean minus = isCarved(record, lx - dx, ly - dy);

        if (plus && minus) {
            return (record.surface[lx + dx][ly + dy]
                    - record.surface[lx - dx][ly - dy]) / 2.0;
        } else if (plus) {
            return record.surface[lx + dx][ly + dy] - top;
        } else if (minus) {
            return top - record.surface[lx - dx][ly - dy];
        }

        return 0.0;
    }

    /** The height of the top of the bed (or the ground) at a column. */
    private float surfaceAt(CarveRecord record, int lx, int ly,
            float fallback) {

        if (lx < 0 || ly < 0 || lx >= record.area.width
                || ly >= record.area.height) {
            return fallback;
        }

        if (record.bedZ[lx][ly] != Integer.MIN_VALUE) {
            return record.surface[lx][ly];
        }

        float terrain = heightAt(
                record.area.x + lx, record.area.y + ly);

        return Float.isFinite(terrain) && terrain != -Float.MAX_VALUE
                ? terrain + 1 : fallback;
    }

    /**
     * The material of the bank at a spot this far from the water: the
     * nearest of the bank materials that reaches that far, so inner ones
     * replace the outer ones where they overlap. Null if there is none.
     */
    private Material bankMaterialAt(int x, int y, int z, float distance) {

        for (MaterialRule rule : bankRules) {
            if (rule.getMaterial() != null
                    && distance <= rule.getBankDistance()) {
                return rule.getMaterial().getMaterial(MATERIAL_SEED, x, y, z);
            }
        }

        return null;
    }

    /** The name of a block without its namespace, or null. */
    private static String blockPath(Material material) {

        String id = blockId(material);

        if (id == null) {
            return null;
        }

        String path = id.substring(id.indexOf(':') + 1);

        return path.endsWith("_layer") || path.endsWith("_slab")
                || path.endsWith("_stairs") ? null : path;
    }

    /** A block with properties (name, value, name, value...), made once. */
    private Material shapeMaterial(boolean waterlogged, String id,
            String... properties) {

        StringBuilder key = new StringBuilder(waterlogged ? "w:" : "d:");
        key.append(id);

        for (String property : properties) {
            key.append('|').append(property);
        }

        Material material = layerMaterialCache.get(key.toString());

        if (material == null) {
            try {
                material = Material.get(id);

                for (int i = 0; i + 1 < properties.length; i += 2) {
                    material = material.withProperty(
                            properties[i], properties[i + 1]);
                }

                if (waterlogged) {
                    material = material.withProperty("waterlogged",
                        waterlogged ? "true" : "false");
                }
            } catch (RuntimeException e) {
                return null;
            }
            layerMaterialCache.put(key.toString(), material);
        }

        return material;
    }

    /**
     * The Conquest layer block for what the bed is made of, found by the
     * name of the block underneath (conquest:smooth_pebbles gives
     * conquest:smooth_pebbles_layer; conquest:mudstone gives
     * conquest:mudstone_slab, which takes layers too). Vanilla blocks match
     * the Conquest block of the same name (minecraft:sand gives
     * conquest:sand_layer). Null if the block has no Conquest layer block.
     */
    private Material layerMaterial(Material under, int eighths) {
        return layerMaterial(under, eighths, true);
    }

    /**
     * Podzol and the other soils that have no layer blocks of their own in
     * Conquest: their layers, stairs and slabs are the dirt's. (Grass and
     * mycelium have layers of their own.)
     */
    private static String soilAsDirt(String path) {

        if (path == null) {
            return null;
        }

        switch (path) {
            case "podzol":
            case "rooted_dirt":
            case "farmland":
                return "dirt";
            default:
                return path;
        }
    }

    private Material layerMaterial(Material under, int eighths,
            boolean waterlogged) {

        String id = blockId(under);

        if (id == null) {
            return null;
        }

        String path = soilAsDirt(id.substring(id.indexOf(':') + 1));
        String blockName = ConquestLayerBlocks.forMaterial(path);

        if (blockName == null) {
            return null;
        }

        String layerId = "conquest:" + blockName;
        boolean slab = ConquestLayerBlocks.isSlab(blockName);

        String key = layerId + "#" + eighths + (waterlogged ? "w" : "d");
        Material material = layerMaterialCache.get(key);

        if (material == null) {
            try {
                material = Material.get(layerId)
                        .withProperty("layers", String.valueOf(eighths));

                if (slab) {
                    material = material.withProperty("type", "bottom");
                }

                material = material.withProperty("waterlogged",
                        waterlogged ? "true" : "false");
            } catch (RuntimeException e) {
                return null;
            }
            layerMaterialCache.put(key, material);
        }

        return material;
    }

    private boolean wallFacesRiver(MinecraftWorld world,
            Rectangle exportedArea, int x, int y, int z) {

        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int[] side : sides) {

            int nx = x + side[0];
            int ny = y + side[1];

            if (!exportedArea.contains(nx, ny) || !isRiverPainted(nx, ny)) {
                continue;
            }

            Material next = world.getMaterialAt(nx, ny, z);

            if (isWaterBlock(next) || !isSolidBlock(next)) {
                return true;
            }
        }

        return false;
    }

    /** How the name of a block is read, worked out once. */
    private static final java.lang.reflect.Method NAME_METHOD =
            findNameMethod();
    private static final java.lang.reflect.Field NAME_FIELD = findNameField();
    private static final java.util.regex.Pattern BLOCK_ID =
            java.util.regex.Pattern.compile(
            "[a-z0-9_.\\-]+(:[a-z0-9_.\\-/]+)?");
    /** The ID of each block already worked out ("" for none). */
    private static final ConcurrentHashMap<Material, String> BLOCK_IDS =
            new ConcurrentHashMap<>();

    private static java.lang.reflect.Method findNameMethod() {
        try {
            return Material.class.getMethod("getName");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static java.lang.reflect.Field findNameField() {
        try {
            return Material.class.getField("name");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** The ID of a block, such as minecraft:stone, without its properties. */
    private static String blockId(Material material) {

        if (material == null) {
            return worked("null");
        }

        String known = BLOCK_IDS.get(material);

        if (known == null) {
            String id = workedOutId(material);
            known = id == null ? "" : id;
            BLOCK_IDS.put(material, known);
        }

        return known.isEmpty() ? null : known;
    }

    private static String worked(String id) {
        return BLOCK_ID.matcher(id).matches() ? id : null;
    }

    private static String workedOutId(Material material) {

        String id = null;

        if (NAME_METHOD != null) {
            try {
                id = (String) NAME_METHOD.invoke(material);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Try the next way.
            }
        }

        if (id == null && NAME_FIELD != null) {
            try {
                id = (String) NAME_FIELD.get(material);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Try the next way.
            }
        }

        if (id == null) {
            id = String.valueOf(material);
        }

        int bracket = id.indexOf('[');
        id = (bracket < 0 ? id : id.substring(0, bracket)).trim();

        return worked(id);
    }

    /**
     * A full block of still water: water that is not one of the lower
     * flowing levels or falling water (compared with the blocks this
     * plugin makes for those, so it doesn't depend on how a source block
     * is represented).
     */
    private static boolean isFullWater(Material material) {

        if (!isWaterBlock(material)) {
            return false;
        }

        for (int layers = 1; layers <= 7; layers++) {

            Material partial = waterWithLayers(layers);

            if (!partial.equals(Material.WATER) && material.equals(partial)) {
                return false;
            }
        }

        try {
            Material falling = Material.WATER.withProperty(
                    Material.LEVEL, 8);

            if (!falling.equals(Material.WATER) && material.equals(falling)) {
                return false;
            }
        } catch (RuntimeException e) {
            // Nothing to compare with.
        }

        return true;
    }

    /** The way a shape faces, found by trying the four directions. */
    /** The layer value (1 to 4) of a Conquest layer block, or 0. */
    private static int layerOf(Material block) {

        for (int l = 1; l <= 4; l++) {

            Material tried = block.withProperty("layer",
                    Integer.toString(l));

            if (tried != null && tried.equals(block)) {
                return l;
            }
        }

        return 0;
    }

    private static String facingOf(Material block) {

        for (String facing : new String[] {"north", "south", "east", "west"}) {

            Material tried = block.withProperty("facing", facing);

            if (tried != null && tried.equals(block)) {
                return facing;
            }
        }

        return null;
    }

    /**
     * Whether water on the given side (a step in x and y) of a shape can
     * fill the open part of it. The vertical layers face the open side, so
     * water behind one is against the solid half and can't; a stair faces
     * its solid side, so it is the other way round. Shapes without a
     * direction accept water from any side.
     */
    private static boolean waterCanEnter(Material block, int dx, int dy) {

        String facing = facingOf(block);

        if (facing == null) {
            return true;
        }

        int[] ahead = direction(facing);
        boolean onFacingSide = ahead[0] == dx && ahead[1] == dy;
        boolean onBackSide = ahead[0] == -dx && ahead[1] == -dy;

        return block.name.endsWith("_stairs") ? !onFacingSide : !onBackSide;
    }

    private static boolean isWaterBlock(Material material) {
        return material != null && material.isNamedOneOf(
                "minecraft:water", "minecraft:flowing_water");
    }

    private static boolean isSolidBlock(Material material) {
        return !isWaterBlock(material) && !material.isNamedOneOf(
                "minecraft:air", "minecraft:cave_air",
                "minecraft:void_air");
    }

    /**
     * Works out how the top block of the existing water is numbered, by
     * looking at the world: the dimension's water level is the level of the
     * top block of the water in WorldPainter, but this checks it against
     * the blocks of an actual flooded column and corrects for it if it is
     * out by one. Returns the number to add to the dimension's water level.
     */
    private int detectWaterTopOffset(
            Rectangle exportedArea, MinecraftWorld minecraftWorld) {

        Material water = Material.WATER;

        for (int worldX = exportedArea.x;
                worldX < exportedArea.x + exportedArea.width; worldX += 3) {
            for (int worldY = exportedArea.y;
                    worldY < exportedArea.y + exportedArea.height;
                    worldY += 3) {

                if (isRiverPainted(worldX, worldY)) {
                    continue;
                }

                float terrainHeight = heightAt(worldX, worldY);
                int waterLevel = dimension.getWaterLevelAt(worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE
                        || waterLevel <= blockLevel(terrainHeight) + 1) {
                    continue;
                }

                for (int offset : new int[] {0, -1, 1}) {

                    int z = waterLevel + offset;

                    if (z < minecraftWorld.getMinHeight()
                            || z + 1 >= minecraftWorld.getMaxHeight()) {
                        continue;
                    }

                    if (isWater(minecraftWorld.getMaterialAt(
                                    worldX, worldY, z), water)
                            && !isWater(minecraftWorld.getMaterialAt(
                                    worldX, worldY, z + 1), water)) {
                        return offset;
                    }
                }
            }
        }

        return 0;
    }

    /**
     * Finds the existing water (columns whose water level is above the
     * terrain, such as lakes and the sea) and, for every column within
     * range, the distance to the nearest such column, and the level of its
     * surface in eighths of a block, and the level of the top block of its
     * bed. Returns {distance, level, bed}; the distance
     * is NO_LAKE where there is no existing water nearby and 0 where the
     * column is itself under water.
     */
    private float[][][] calculateExistingWater(
            Rectangle area, int topOffset) {

        int width = area.width;
        int height = area.height;

        float[][] distance = new float[width][height];
        float[][] level = new float[width][height];
        float[][] bed = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                distance[x][y] = NO_LAKE;

                int worldX = area.x + x;
                int worldY = area.y + y;

                float terrainHeight = heightAt(worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                int waterLevel = dimension.getWaterLevelAt(worldX, worldY);

                if (waterLevel > blockLevel(terrainHeight)) {
                    distance[x][y] = 0.0f;
                    level[x][y] = 8.0f * (waterLevel + topOffset + 1);
                    bed[x][y] = blockLevel(terrainHeight);
                }
            }
        }

        int[][] forward = {{-1, 0}, {0, -1}, {-1, -1}, {1, -1}};
        int[][] backward = {{1, 0}, {0, 1}, {1, 1}, {-1, 1}};

        for (int iteration = 0; iteration < 2; iteration++) {
            for (int pass = 0; pass < 2; pass++) {

                int[][] offsets = pass == 0 ? forward : backward;

                for (int i = 0; i < width; i++) {
                    for (int j = 0; j < height; j++) {

                        int x = pass == 0 ? i : width - 1 - i;
                        int y = pass == 0 ? j : height - 1 - j;

                        for (int[] offset : offsets) {

                            int nx = x + offset[0];
                            int ny = y + offset[1];

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height
                                    || distance[nx][ny] >= NO_LAKE) {
                                continue;
                            }

                            float step = distance[nx][ny]
                                    + (offset[0] != 0 && offset[1] != 0
                                    ? 1.41421356f : 1.0f);

                            if (step < distance[x][y]
                                    && step <= LAKE_FLOOR_RANGE) {
                                distance[x][y] = step;
                                level[x][y] = level[nx][ny];
                                bed[x][y] = bed[nx][ny];
                            }
                        }
                    }
                }
            }
        }

        return new float[][][] {distance, level, bed};
    }

    /**
     * Water with the given number of layers, from 1 to 8. A full block of
     * 8 layers is an ordinary water block. Fewer layers are Minecraft's
     * water levels: level 1 is 7 layers, down to level 7 which is 1 layer
     * (the level is 8 minus the number of layers).
     */
    private static Material waterWithLayers(int layers) {

        if (layers >= 8) {
            return Material.WATER;
        }

        int level = 8 - Math.max(1, layers);

        try {
            return Material.WATER.withProperty(Material.LEVEL, level);
        } catch (RuntimeException e) {
            // If this version of WorldPainter can't set a level, a full
            // block of water is the safe fallback.
            return Material.WATER;
        }
    }

    /** Whether a material is water of any level. */
    private static boolean isWater(Material material, Material water) {

        return material != null
                && (material.equals(water)
                || material.isNamedOneOf(
                "minecraft:water", "minecraft:flowing_water"));
    }

    /**
     * The height of the water surface in every river column of the area, in
     * eighths of a block (8 per block, so a full block of water on top of
     * block z reads 8 * (z + 1)), or NaN where there is no river.
     *
     * The surface starts out at the top of the terrain in each column, held
     * down to the lowest terrain beside it so it is never above the bank
     * blocks. It is then lowered so that it never falls faster than the
     * local slope allows, which turns each step down in the terrain into a
     * gentle run of falling layers on the higher side. On flat ground the
     * surface stays level and uses all 8 layers.
     */
    private float[][] calculateWaterSurface(
            Rectangle area, int mode, float[][][] lake,
            float[][] distances) {

        int width = area.width;
        int height = area.height;

        float[][] surface = new float[width][height];
        int[][] top = new int[width][height];
        float[][] heights = new float[width][height];
        float[][] caps = new float[width][height];
        float[][] terrainCaps = new float[width][height];
        boolean[][] river = new boolean[width][height];
        boolean[][] fixed = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                surface[x][y] = Float.NaN;

                int worldX = area.x + x;
                int worldY = area.y + y;

                if (!isRiverPainted(worldX, worldY)) {
                    continue;
                }

                float terrainHeight = heightAt(worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                river[x][y] = true;
                top[x][y] = blockLevel(terrainHeight);
                heights[x][y] = terrainHeight;
            }
        }

        // Start at the top of the terrain, and no higher than the bank
        // blocks beside the river.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (!river[x][y]) {
                    continue;
                }

                float limit = 8.0f * (top[x][y] + 1);

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int worldX = area.x + x + dx;
                        int worldY = area.y + y + dy;

                        if ((dx == 0 && dy == 0)
                                || isRiverPainted(worldX, worldY)) {
                            continue;
                        }

                        float bankHeight =
                                heightAt(worldX, worldY);

                        if (Float.isFinite(bankHeight)
                                && bankHeight != -Float.MAX_VALUE) {

                            float bankPlane =
                                    8.0f * (blockLevel(bankHeight) + 1);

                            // A bank that is itself under existing water
                            // has that water's surface as its height.
                            int lx = x + dx;
                            int ly = y + dy;

                            if (lx >= 0 && ly >= 0 && lx < width
                                    && ly < height
                                    && lake[0][lx][ly] <= 0.0f) {
                                bankPlane = Math.max(
                                        bankPlane, lake[1][lx][ly]);
                            }

                            limit = Math.min(limit, bankPlane);
                        }
                    }
                }

                terrainCaps[x][y] = limit;

                // With Conquest layers the bed meets the bank at 7/8 of a
                // block and slopes down to the drop, so the water is free to
                // follow the terrain down the drop as one continuous line,
                // up to a block over the bank blocks where it needs to,
                // instead of stepping at each change of level. Without them
                // the water never rises above the bank.
                float relaxed = conquestLayers ? limit + 8.0f : limit;

                // The highest ground along the river close by, falling
                // away gently with distance: the water stays up at the
                // level of the higher banks and runs down a drop as one
                // continuous line over the lower ground.
                float envelope = -Float.MAX_VALUE;

                if (conquestLayers) {
                    for (int dx = -DROP_REACH; dx <= DROP_REACH; dx++) {
                        for (int dy = -DROP_REACH; dy <= DROP_REACH; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height || !river[nx][ny]) {
                                continue;
                            }

                            float fall = (float) Math.sqrt(dx * dx + dy * dy)
                                    * 8.0f / DROP_REACH;
                            envelope = Math.max(envelope,
                                    8.0f * (top[nx][ny] + 1) - fall);
                        }
                    }
                }

                if (conquestLayers) {
                    limit = relaxed;
                }

                caps[x][y] = relaxed;

                if (mode >= 2) {
                    // Follow the real height of the terrain: a block's
                    // worth of water falls steadily over the length of the
                    // level, from bank level where the level starts to a
                    // whole block lower where the next drop is. Over ground
                    // that is truly level, keep the full blocks.
                    float following = 8.0f * (heights[x][y] + 0.5f);
                    float full = 8.0f * (top[x][y] + 1);

                    float flatLow = Float.MAX_VALUE;
                    float flatHigh = -Float.MAX_VALUE;

                    for (int dx = -SMOOTH_WATER_FLAT_WINDOW;
                            dx <= SMOOTH_WATER_FLAT_WINDOW; dx++) {
                        for (int dy = -SMOOTH_WATER_FLAT_WINDOW;
                                dy <= SMOOTH_WATER_FLAT_WINDOW; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height || !river[nx][ny]) {
                                continue;
                            }

                            flatLow = Math.min(flatLow, heights[nx][ny]);
                            flatHigh = Math.max(flatHigh, heights[nx][ny]);
                        }
                    }

                    float flat = 1.0f - smoothStep(
                            SMOOTH_WATER_FLAT_RANGE,
                            SMOOTH_WATER_SLOPING_RANGE,
                            flatHigh - flatLow);

                    float own = following + (full - following) * flat;

                    if (conquestLayers) {
                        own = Math.max(own, Math.min(envelope, relaxed));
                    }

                    limit = Math.min(limit, own);
                }

                // Existing water: the river's surface is exactly its level
                // where it is already under it, and blends into it over
                // the last few blocks before.
                if (lake[0][x][y] <= 0.0f) {
                    fixed[x][y] = true;
                    caps[x][y] = lake[1][x][y];
                    surface[x][y] = lake[1][x][y];
                    continue;
                }

                if (lake[0][x][y] < LAKE_WATER_BLEND) {

                    float blend = 1.0f - smoothStep(
                            0.0f, LAKE_WATER_BLEND, lake[0][x][y]);

                    if (lake[1][x][y] < limit) {
                        limit += (lake[1][x][y] - limit) * blend;
                    }

                    if (lake[1][x][y] < caps[x][y]) {
                        caps[x][y] += (lake[1][x][y] - caps[x][y]) * blend;
                    }
                }

                surface[x][y] = limit;
            }
        }

        // Ground at the same level as the existing water, joined on to it:
        // the river here is full blocks of water at exactly the level of the
        // existing water, all the way up to the first change in the level of
        // the ground (where the layers then start to fall away from the
        // higher ground).
        ArrayDeque<int[]> spreading = new ArrayDeque<>();
        float[][] plateauLevel = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (fixed[x][y]) {
                    plateauLevel[x][y] = surface[x][y];
                    spreading.add(new int[] {x, y});
                }
            }
        }

        while (!spreading.isEmpty()) {

            int[] column = spreading.poll();
            int x = column[0];
            int y = column[1];

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {

                    int nx = x + dx;
                    int ny = y + dy;

                    if ((dx == 0 && dy == 0)
                            || nx < 0 || ny < 0 || nx >= width
                            || ny >= height || !river[nx][ny]
                            || fixed[nx][ny]) {
                        continue;
                    }

                    // The ground here reaches no higher than the existing
                    // water's surface.
                    if (terrainCaps[nx][ny] <= plateauLevel[x][y] + 0.5f) {
                        fixed[nx][ny] = true;
                        plateauLevel[nx][ny] = plateauLevel[x][y];
                        caps[nx][ny] = Math.min(
                                terrainCaps[nx][ny], plateauLevel[x][y]);
                        surface[nx][ny] = caps[nx][ny];
                        spreading.add(new int[] {nx, ny});
                    }
                }
            }
        }

        // How fast the water may fall here, from how much the terrain
        // changes in the river around this column.
        float[][] slope = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (!river[x][y]) {
                    continue;
                }

                float low = Float.MAX_VALUE;
                float high = -Float.MAX_VALUE;

                for (int dx = -SMOOTH_WATER_WINDOW;
                        dx <= SMOOTH_WATER_WINDOW; dx++) {
                    for (int dy = -SMOOTH_WATER_WINDOW;
                            dy <= SMOOTH_WATER_WINDOW; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || ny < 0 || nx >= width || ny >= height
                                || !river[nx][ny]) {
                            continue;
                        }

                        low = Math.min(low, heights[nx][ny]);
                        high = Math.max(high, heights[nx][ny]);
                    }
                }

                // The fall of the terrain in eighths of a block per block,
                // with a little extra so the water can always keep up with
                // a steady slope instead of falling behind it.
                float eighthsPerBlock = 8.0f * 1.2f * (high - low)
                        / (2.0f * SMOOTH_WATER_WINDOW);

                slope[x][y] = Math.max(SMOOTH_WATER_MIN_SLOPE,
                        Math.min(SMOOTH_WATER_MAX_SLOPE, eighthsPerBlock));
            }
        }

        // Lower the surface wherever it is more than the slope allows above
        // a neighbouring column. Sweeping forwards and backwards over the
        // area spreads this out as far as it needs to go.
        int[][] forward = {{-1, 0}, {0, -1}, {-1, -1}, {1, -1}};
        int[][] backward = {{1, 0}, {0, 1}, {1, 1}, {-1, 1}};

        for (int iteration = 0; iteration < 16; iteration++) {

            boolean changed = false;

            for (int pass = 0; pass < 2; pass++) {

                int[][] offsets = pass == 0 ? forward : backward;

                for (int i = 0; i < width; i++) {
                    for (int j = 0; j < height; j++) {

                        int x = pass == 0 ? i : width - 1 - i;
                        int y = pass == 0 ? j : height - 1 - j;

                        if (!river[x][y] || fixed[x][y]) {
                            continue;
                        }

                        for (int[] offset : offsets) {

                            int nx = x + offset[0];
                            int ny = y + offset[1];

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height || !river[nx][ny]) {
                                continue;
                            }

                            float distance = offset[0] != 0 && offset[1] != 0
                                    ? 1.41421356f : 1.0f;

                            float allowed = surface[nx][ny]
                                    + 0.5f * (slope[x][y] + slope[nx][ny])
                                    * distance;

                            if (allowed < surface[x][y] - 0.001f) {
                                surface[x][y] = allowed;
                                changed = true;
                            }
                        }
                    }
                }
            }

            if (!changed) {
                break;
            }
        }

        // Take each column down to the lowest surface within a couple of
        // blocks, so the small bumps in the terrain (which decide which side
        // of a drop a column falls on) don't leave a ragged edge, and the
        // blur below has room to work without hitting the caps.
        float[][] lowest = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                lowest[x][y] = surface[x][y];

                if (!river[x][y] || fixed[x][y]) {
                    continue;
                }

                float low = surface[x][y];

                for (int dx = -SMOOTH_WATER_ERODE; dx <= SMOOTH_WATER_ERODE;
                        dx++) {
                    for (int dy = -SMOOTH_WATER_ERODE;
                            dy <= SMOOTH_WATER_ERODE; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || ny < 0 || nx >= width || ny >= height
                                || !river[nx][ny]) {
                            continue;
                        }

                        low = Math.min(low, surface[nx][ny]);
                    }
                }

                lowest[x][y] = low;
            }
        }

        surface = lowest;

        // Smooth the surface so the lines between layers are clean curves.
        // Averaging can raise a column, so it is held down to its cap (the
        // terrain and bank height) each time.
        for (int pass = 0; pass < SMOOTH_WATER_BLUR_PASSES; pass++) {

            float[][] blurred = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    blurred[x][y] = surface[x][y];

                    if (!river[x][y] || fixed[x][y]) {
                        continue;
                    }

                    float sum = 0.0f;
                    int count = 0;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height || !river[nx][ny]) {
                                continue;
                            }

                            sum += surface[nx][ny];
                            count++;
                        }
                    }

                    blurred[x][y] = Math.min(sum / count, caps[x][y]);
                }
            }

            surface = blurred;
        }

        // The surface follows the river: level across it, falling smoothly
        // along it.
        surface = levelAlongRiver(surface, caps, river, fixed, distances,
                lake, width, height);

        // Near existing water the river's water must not be lower than the
        // top of the existing water, so it joins it level and comes down to
        // it from above instead of dipping under and rising back up. The
        // floor fades out over the last few blocks of its range so there is
        // no step where it ends, and the surface is never put above the
        // terrain.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (!river[x][y] || fixed[x][y]
                        || lake[0][x][y] >= LAKE_FLOOR_RANGE) {
                    continue;
                }

                float floor = lake[1][x][y] - 8.0f * smoothStep(
                        LAKE_FLOOR_RANGE - LAKE_FLOOR_EASE,
                        LAKE_FLOOR_RANGE, lake[0][x][y]);

                if (surface[x][y] < floor) {
                    surface[x][y] = Math.min(floor, terrainCaps[x][y]);
                }
            }
        }

        return surface;
    }


    /**
     * Makes the water surface follow the river: the surface is the same
     * all the way across the river at each point along it (so the lines
     * between layers run across the river and curve with it) and falls
     * smoothly along it.
     *
     * Every river column is given to the nearest point on the middle of the
     * river. The surface of each of those cross sections is the surface in
     * the middle, held down to the lowest bank limit across it, and is
     * smoothed along the middle of the river so it falls gradually and
     * flat stretches stay flat, without little pockets of other levels.
     */
    private float[][] levelAlongRiver(float[][] surface, float[][] caps,
            boolean[][] river, boolean[][] fixed, float[][] distances,
            float[][][] lake, int width, int height) {

        int count = width * height;
        float[][] result = new float[width][height];
        boolean[] ridge = new boolean[count];
        float[] distance = new float[count];
        int[] source = new int[count];
        java.util.Arrays.fill(distance, Float.POSITIVE_INFINITY);
        java.util.Arrays.fill(source, -1);

        java.util.PriorityQueue<float[]> queue = new java.util.PriorityQueue<>(
                (a, b) -> Float.compare(a[0], b[0]));

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                result[x][y] = surface[x][y];

                if (!river[x][y] || fixed[x][y] || !(distances[x][y] > 0)) {
                    continue;
                }

                boolean top = true;

                for (int dx = -1; dx <= 1 && top; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                                || nx >= width || ny >= height
                                || !river[nx][ny]) {
                            continue;
                        }

                        if (distances[nx][ny] > distances[x][y] + 0.01f) {
                            top = false;
                            break;
                        }
                    }
                }

                if (top) {
                    int id = x * height + y;
                    ridge[id] = true;
                    distance[id] = 0;
                    source[id] = id;
                    queue.add(new float[] {0, x, y});
                }
            }
        }

        // Each river column goes to its nearest point on the middle.
        while (!queue.isEmpty()) {

            float[] node = queue.poll();
            int x = (int) node[1];
            int y = (int) node[2];
            int id = x * height + y;

            if (node[0] > distance[id] + 0.001f) {
                continue;
            }

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {

                    int nx = x + dx;
                    int ny = y + dy;

                    if ((dx == 0 && dy == 0) || nx < 0 || ny < 0
                            || nx >= width || ny >= height || !river[nx][ny]
                            || fixed[nx][ny]) {
                        continue;
                    }

                    float next = node[0]
                            + (dx == 0 || dy == 0 ? 1.0f : 1.41421356f);
                    int nid = nx * height + ny;

                    if (next < distance[nid]) {
                        distance[nid] = next;
                        source[nid] = source[id];
                        queue.add(new float[] {next, nx, ny});
                    }
                }
            }
        }

        // Per cross section: a low-but-not-lowest bank limit across it. One
        // low bank column must not pull the water down across the whole
        // river and leave the bed standing out of the water; each column is
        // still held down to its own cap when the surface is handed back.
        java.util.Map<Integer, java.util.List<Float>> capLists =
                new java.util.HashMap<>();

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int s = source[x * height + y];
                if (s >= 0 && river[x][y] && !fixed[x][y]) {
                    capLists.computeIfAbsent(s,
                            k -> new java.util.ArrayList<>()).add(caps[x][y]);
                }
            }
        }

        float[] limit = new float[count];
        java.util.Arrays.fill(limit, Float.POSITIVE_INFINITY);

        for (java.util.Map.Entry<Integer, java.util.List<Float>> entry
                : capLists.entrySet()) {
            java.util.List<Float> list = entry.getValue();
            java.util.Collections.sort(list);
            limit[entry.getKey()] = list.get(
                    Math.min(list.size() - 1, list.size() / 4));
        }

        // The surface in the middle, smoothed along the middle.
        float[] level = new float[count];
        java.util.List<Integer> ridges = new java.util.ArrayList<>();

        for (int id = 0; id < count; id++) {
            if (ridge[id]) {
                ridges.add(id);
                level[id] = Math.min(limit[id],
                        surface[id / height][id % height]);
            }
        }

        for (int pass = 0; pass < WATER_ALONG_PASSES; pass++) {

            float[] next = new float[count];

            for (int id : ridges) {

                int x = id / height;
                int y = id % height;
                float sum = 0;
                float total = 0;

                for (int dx = -2; dx <= 2; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || ny < 0 || nx >= width
                                || ny >= height || !ridge[nx * height + ny]) {
                            continue;
                        }

                        sum += level[nx * height + ny];
                        total++;
                    }
                }

                next[id] = Math.min(limit[id], sum / total);
            }

            level = next;
        }

        // Hand the cross sections' surfaces back to the columns, blending
        // into the original surface close to existing water.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                int s = source[x * height + y];

                if (s < 0 || !river[x][y] || fixed[x][y]) {
                    continue;
                }

                float weight = smoothStep(0.0f, LAKE_FLOOR_RANGE,
                        lake[0][x][y]);
                float value = level[s];
                float blended = surface[x][y]
                        + (value - surface[x][y]) * weight;

                result[x][y] = Math.min(caps[x][y], blended);
            }
        }

        // Round off the edges where one cross section meets the next so the
        // lines between levels are smooth curves, not steps.
        for (int pass = 0; pass < WATER_BLUR_PASSES; pass++) {

            float[][] blurred = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    blurred[x][y] = result[x][y];

                    if (source[x * height + y] < 0 || !river[x][y]
                            || fixed[x][y]) {
                        continue;
                    }

                    float sum = 0;
                    float total = 0;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || ny < 0 || nx >= width
                                    || ny >= height || !river[nx][ny]) {
                                continue;
                            }

                            float w = (dx == 0 && dy == 0) ? 4.0f
                                    : (dx == 0 || dy == 0) ? 2.0f : 1.0f;
                            sum += result[nx][ny] * w;
                            total += w;
                        }
                    }

                    // Never above the bank limit, so the water is not raised
                    // over the banks.
                    blurred[x][y] = Math.min(caps[x][y], sum / total);
                }
            }

            result = blurred;
        }

        return result;
    }

    /**
     * The level of the top block for a terrain height, rounded to the
     * nearest whole block as WorldPainter does when it builds the terrain.
     */
    private static int blockLevel(float height) {
        return (int) Math.floor(height + 0.5f);
    }

    private static String regionKey(Rectangle exportedArea) {
        return exportedArea.x + "," + exportedArea.y + ","
                + exportedArea.width + "," + exportedArea.height;
    }

    /**
     * Whether the river is painted in a column. The paint doesn't change
     * during the export and is asked about many times for the same column,
     * so each answer is kept (in tiles of 128 by 128 columns, as the
     * dimension has them) and only worked out once.
     */
    private boolean isRiverPainted(int x, int y) {

        long tile = columnKey(x >> 7, y >> 7);
        PaintTileCache last = lastPaintTile.get();

        if (last.cells == null || last.tile != tile) {
            last.cells = paintCache.computeIfAbsent(tile,
                    key -> new byte[128 * 128]);
            last.tile = tile;
        }

        int index = ((y & 127) << 7) | (x & 127);
        byte known = last.cells[index];

        if (known == 0) {
            known = isPaintedOrGap(x, y) ? (byte) 2 : (byte) 1;
            last.cells[index] = known;
        }

        return known == 2;
    }

    /**
     * Whether a column is painted, or is a gap in the paint: a single
     * unpainted column (or a one column wide line of them) with paint on
     * both opposite sides of it, or on three of its four sides. Gaps like
     * that are brush misses, not terrain meant to stay in the river, and
     * left alone they become pillars, fins and notches in the water.
     */
    private boolean isPaintedOrGap(int x, int y) {

        if (dimension.getLayerValueAt(layer, x, y) > 0) {
            return true;
        }

        boolean east = dimension.getLayerValueAt(layer, x + 1, y) > 0;
        boolean west = dimension.getLayerValueAt(layer, x - 1, y) > 0;
        boolean south = dimension.getLayerValueAt(layer, x, y + 1) > 0;
        boolean north = dimension.getLayerValueAt(layer, x, y - 1) > 0;
        int count = (east ? 1 : 0) + (west ? 1 : 0) + (south ? 1 : 0)
                + (north ? 1 : 0);

        return (east && west) || (north && south) || count >= 3;
    }

    /** The last tile of paint answers a thread used. */
    private static final class PaintTileCache {
        long tile;
        byte[] cells;
    }

    /** Paint answers by tile: 0 not asked yet, 1 not painted, 2 painted. */
    private final ConcurrentHashMap<Long, byte[]> paintCache =
            new ConcurrentHashMap<>();
    private final ThreadLocal<PaintTileCache> lastPaintTile =
            ThreadLocal.withInitial(PaintTileCache::new);

    /**
     * The riverbed with no bend erosion: a smooth U.
     *
     * Depth rises from the banks to the full river depth at the centre line
     * and is perfectly flat at the bottom. Bank Steepness controls how boxy
     * the U is: low values give a wide, V-like curve, high values give steep
     * banks and a broad flat bottom.
     */
    private float calculateRiverbedDepth(
            float distanceToBank,
            float maximumDistanceToCentre) {

        if (maximumDistanceToCentre <= 0.0f
                || distanceToBank <= 0.0f) {
            return 0.0f;
        }

        // 0 at the bank, 1 at the centre line.
        float progress = clamp01(distanceToBank / maximumDistanceToCentre);

        // 2.0 at the default steepness of 5 (a parabola).
        float exponent = 1.0f + riverSteepness * 0.2f
                + 0.15f * (float) Math.pow(Math.max(0, riverSteepness - 5), 2);

        return riverDepth
                * (1.0f - (float) Math.pow(1.0f - progress, exponent));
    }

    /**
     * Blends the smooth U towards a triangular bed in bends.
     *
     * The triangle is deepest at the outside bank, where the wall drops
     * steeply from the surface, and slopes up in a straight line to the
     * inside bank. The Bend Erosion setting (0-10) scales how far the bed
     * moves from the U to the triangle, and the amount of bend at each block
     * decides how much of that is applied, so straight stretches stay U-shaped.
     *
     * @param bend            bend strength: half width / bend radius
     * @param outsidePosition -1 on the outside of the bend, +1 on the inside
     */
    private float applyBendErosion(
            float originalDepth,
            float distanceToBank,
            float maximumDistanceToCentre,
            float bend,
            float outsidePosition) {

        if (bendErosion <= 0 || maximumDistanceToCentre <= 1.0f) {
            return originalDepth;
        }

        float weight = smoothStep(BEND_START_CURVATURE,
                BEND_FULL_CURVATURE, bend) * (bendErosion / 10.0f);

        if (weight <= 0.001f) {
            return originalDepth;
        }

        // 0 at the bank, 1 at the centre line.
        float halfProgress = clamp01((distanceToBank - 0.5f)
                / (maximumDistanceToCentre - 0.5f));

        // Position across the whole river: 0 = outside bank, 1 = inside bank.
        float fromOutsideBank = 0.5f * halfProgress;
        float fromInsideBank = 1.0f - 0.5f * halfProgress;
        // A steep switch around 0, so each block commits to the outside or
        // inside half and the slope stays straight right up to the centre.
        float insideWeight = clamp01(0.5f + 2.0f * outsidePosition);

        // Where the side reading changes sign away from the centre line (the
        // edge between two stretches of the river that read the bend
        // differently), the outside and inside profiles do not meet and the
        // bed would jump, cutting a straight trench through the smooth inner
        // bed. So the bend shaping fades out around such a change, and is
        // only left at full strength at the centre line, where the two
        // profiles do meet.
        float confidence = smoothStep(0.0f, 0.35f,
                Math.abs(outsidePosition));
        weight *= 1.0f - (1.0f - confidence) * (1.0f - halfProgress);

        float across = fromOutsideBank
                + (fromInsideBank - fromOutsideBank) * insideWeight;

        float triangularDepth = riverDepth * (1.0f - across);

        float result = originalDepth
                + (triangularDepth - originalDepth) * weight;

        return Math.max(0.0f, Math.min(riverDepth, result));
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static float smoothStep(float from, float to, float value) {
        float t = clamp01((value - from) / (to - from));
        return t * t * (3.0f - 2.0f * t);
    }

    /**
     * Roughens the cliff on the outside of a bend.
     *
     * With bend erosion the bed is deepest right against the outside bank,
     * so the bank is a tall, steep cliff that follows the painted edge
     * exactly. Here the top edge of that cliff is staggered: in places the
     * cliff is set back from the painted edge by up to 1 block on a narrow
     * river and up to 2 blocks on a wide one, leaving a shallow, one block
     * deep shelf at the top. How far it is set back varies smoothly along
     * the bank (using noise based on the world position, so neighbouring
     * tiles agree), with a finer, fainter wobble on top, so the cliff line
     * looks natural rather than ruler-straight. The cliff itself stays as
     * tall and as steep as before.
     *
     * On wider rivers the wall also gets a second step partway down: a ledge
     * one or two blocks wide, with the bed dropping away below it.
     *
     * Only blocks on the outside of a bend are touched, and the effect
     * follows the Bend Erosion setting and how sharp the bend is.
     */
    private float[][] staggerOuterBendCliffs(
            Rectangle area,
            float[][] bedDepths,
            float[][] bankDistances,
            float[][] centreDistances,
            float[][][] bendInfo,
            int[][] riverIds) {

        int width = area.width;
        int height = area.height;

        float[][] result = new float[width][height];
        boolean[][] active = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                result[x][y] = bedDepths[x][y];

                if (riverIds[x][y] == 0
                        || !Float.isFinite(bankDistances[x][y])
                        || !isRiverPainted(area.x + x, area.y + y)) {
                    continue;
                }

                // Cliffs form on any clear bend, so they start earlier than
                // the change in the shape of the bed does.
                float bendWeight = smoothStep(CLIFF_BEND_START,
                        CLIFF_BEND_FULL, bendInfo[0][x][y])
                        * (bendErosion / 10.0f);

                float outsideWeight = smoothStep(
                        0.15f, 0.6f, -bendInfo[1][x][y]);

                float amount = bendWeight * outsideWeight;

                if (amount <= 0.01f) {
                    continue;
                }

                active[x][y] = true;

                // 1 block of stagger on a narrow river, 2 on a wide one.
                float riverWidth = 2.0f * Math.max(1.0f, centreDistances[x][y]);
                float stagger = 1.0f + smoothStep(
                        CLIFF_NARROW_RIVER_WIDTH,
                        CLIFF_WIDE_RIVER_WIDTH,
                        riverWidth);

                float worldX = area.x + x;
                float worldY = area.y + y;

                // How far the cliff is set back here, from 0 to 1: a broad
                // swell along the bank plus a finer wobble.
                float setBack = 0.7f * smoothNoise(worldX / 7.0f, worldY / 7.0f)
                        + 0.3f * smoothNoise(worldX / 2.5f + 31.0f,
                        worldY / 2.5f + 17.0f);

                // Spread the values out a little so there are clear stretches
                // of both no set back and the full set back.
                setBack = smoothStep(0.15f, 0.85f, setBack);

                // The width of the shelf at the top of the cliff, in blocks.
                float shelf = setBack * stagger * amount;

                // 1 for blocks that are on the shelf, 0 for blocks in the
                // cliff, with a short transition so the edge isn't a
                // perfect line. The first block of the river is block 0.
                float distance = bankDistances[x][y];
                float onShelf = clamp01(shelf - (distance - 1.0f));
                onShelf = smoothStep(0.25f, 0.75f, onShelf);

                float depth = bedDepths[x][y];

                // A second step part of the way down the wall, on wider
                // rivers: the wall drops to a ledge LEDGE_WIDTH blocks wide
                // (1 to 2, wider on a wider river), and then drops again to
                // the bed. The ledge starts just behind the top of the wall.
                float ledgePresence = smoothStep(
                        CLIFF_LEDGE_MIN_RIVER_WIDTH,
                        CLIFF_LEDGE_FULL_RIVER_WIDTH,
                        riverWidth) * amount;

                if (ledgePresence > 0.01f) {

                    float wideness = smoothStep(
                            CLIFF_NARROW_RIVER_WIDTH,
                            CLIFF_WIDE_RIVER_WIDTH,
                            riverWidth);

                    // Slowly varying noise, different from the shelf's, so
                    // the ledge wanders in width and height along the bank.
                    float ledgeNoise = smoothNoise(worldX / 9.0f + 53.0f,
                            worldY / 9.0f + 91.0f);
                    float ledgeFine = smoothNoise(worldX / 3.0f + 7.0f,
                            worldY / 3.0f + 29.0f);

                    float ledgeWidth = Math.max(1.0f, 1.0f + wideness
                            + (ledgeNoise - 0.5f) * 2.6f);

                    // A slow swell in how high the ledge sits, so along the
                    // bank it climbs to meet the top of the wall in places and
                    // sinks to meet the bed in others, rather than running at
                    // one height.
                    float ledgeSwell = smoothNoise(worldX / 16.0f + 211.0f,
                            worldY / 16.0f + 137.0f);

                    float ledgeFraction = CLIFF_LEDGE_FRACTION
                            + CLIFF_LEDGE_FRACTION_WIDE_EXTRA * wideness
                            + (ledgeSwell - 0.5f) * 0.6f
                            + (ledgeFine - 0.5f) * 0.12f;

                    // Patches where the ledge fades out and the wall drops
                    // straight to the bed.
                    float ledgePatch = smoothStep(0.08f, 0.3f,
                            smoothNoise(worldX / 13.0f + 29.0f,
                                    worldY / 13.0f + 163.0f));

                    float ledgeStart = 1.0f + shelf;

                    // How gently the ledge falls to the bed: 1 is a sheer
                    // drop, up to about 3 blocks of slope.
                    float softness = 1.0f + 2.0f * smoothStep(0.35f, 0.75f,
                            smoothNoise(worldX / 6.0f + 301.0f,
                                    worldY / 6.0f + 17.0f));

                    float onLedge = Math.min(
                            clamp01(distance - ledgeStart + 1.0f),
                            clamp01((ledgeStart + ledgeWidth - distance)
                                    / softness));
                    onLedge = smoothStep(0.0f, 1.0f, onLedge);
                    onLedge *= ledgePatch;

                    // Only where the wall is tall enough to have two drops.
                    float tallEnough = smoothStep(
                            CLIFF_LEDGE_MIN_DEPTH - 1.0f,
                            CLIFF_LEDGE_MIN_DEPTH + 1.0f,
                            bedDepths[x][y]);

                    // The height of the ledge varies by up to about two blocks
                    // up and down along the bank: a slow swell, plus a finer
                    // variation.
                    float heightShift = (ledgeHeightNoise(worldX, worldY) - 0.5f)
                            * 2.0f * CLIFF_LEDGE_HEIGHT_VARIANCE;

                    float ledgeDepth = Math.max(CLIFF_SHELF_DEPTH + 1.0f,
                            bedDepths[x][y] * ledgeFraction + heightShift);
                    ledgeDepth = Math.min(ledgeDepth,
                            bedDepths[x][y] - 1.0f);

                    depth += (Math.min(depth, ledgeDepth) - depth)
                            * onLedge * ledgePresence * tallEnough;
                }

                if (onShelf > 0.0f) {
                    float shelfDepth = Math.min(depth, CLIFF_SHELF_DEPTH);
                    depth += (shelfDepth - depth) * onShelf;
                }

                // Rough up the wall: the face of the cliff, the ledge and the
                // slope below it. Only columns that belong to the wall are
                // touched (the first few blocks from the bank, and any
                // column the shelf or ledge has changed), so the bed itself
                // stays smooth and no stray blocks are left on it. The noise
                // is broad, so it moves whole stretches of wall by a block
                // rather than speckling single blocks.
                float changed = clamp01(
                        (bedDepths[x][y] - depth) / 1.0f);
                float nearBank = 1.0f - smoothStep(2.0f, 4.0f, distance);
                float wallWeight = Math.max(changed, nearBank);

                if (wallWeight > 0.0f && depth > CLIFF_SHELF_DEPTH + 0.5f) {
                    float rough = smoothNoise(worldX / 4.0f + 11.0f,
                            worldY / 4.0f + 47.0f) - 0.5f;
                    rough += 0.4f * (smoothNoise(worldX / 2.5f + 73.0f,
                            worldY / 2.5f + 5.0f) - 0.5f);
                    depth += rough * 2.0f * CLIFF_WALL_ROUGHNESS
                            * wallWeight * amount;
                    depth = Math.max(CLIFF_SHELF_DEPTH,
                            Math.min(depth, bedDepths[x][y]));
                }

                result[x][y] = depth;
            }
        }

        // Break up flat terraces: where the bed is level over a stretch of
        // the cliff area, raise the blocks next to the cliff by one more
        // block, so the terrace gets a step up to the wall instead of one
        // long flat top.
        float[][] raised = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                raised[x][y] = result[x][y];

                if (!active[x][y]
                        || result[x][y] < CLIFF_SHELF_DEPTH + 2.5f) {
                    continue;
                }

                float distance = bankDistances[x][y];
                float low = Float.MAX_VALUE;
                float high = -Float.MAX_VALUE;
                int level = 0;
                boolean wallBehind = false;

                for (int dx = -2; dx <= 2; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || ny < 0 || nx >= width || ny >= height
                                || !active[nx][ny]) {
                            continue;
                        }

                        if (bankDistances[nx][ny] < distance - 0.5f) {
                            // Nearer the bank: is there a taller wall there?
                            if (result[nx][ny] <= result[x][y] - 1.5f) {
                                wallBehind = true;
                            }
                        } else {
                            // Level with, or farther from, the bank.
                            low = Math.min(low, result[nx][ny]);
                            high = Math.max(high, result[nx][ny]);
                            level++;
                        }
                    }
                }

                // Flat over this side of the window, with a wall behind.
                if (!wallBehind || level < 6 || high - low > 0.6f) {
                    continue;
                }

                // Leave some stretches level, so the steps are irregular.
                float gate = smoothNoise(
                        (area.x + x) / 6.0f + 401.0f,
                        (area.y + y) / 6.0f + 233.0f);

                if (gate > CLIFF_TERRACE_STEP_GATE) {
                    raised[x][y] = result[x][y] - 1.0f;
                }
            }
        }

        result = raised;

        // Close any slot between the old cliff and the new one: moving away
        // from the bank, the bed must never get shallower again within the
        // cliff, so a column is never deeper than the columns behind it. A
        // few passes, so a ledge up to several blocks wide is filled in
        // right back to the wall.
        for (int pass = 0; pass < CLIFF_FILL_PASSES; pass++) {

            float[][] next = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    next[x][y] = result[x][y];

                    if (!active[x][y]) {
                        continue;
                    }

                    float limit = Float.MAX_VALUE;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if ((dx == 0 && dy == 0)
                                    || nx < 0 || ny < 0
                                    || nx >= width || ny >= height
                                    || !active[nx][ny]
                                    || !(bankDistances[nx][ny]
                                    > bankDistances[x][y])
                                    // Only ledge and shelf columns count,
                                    // so the natural shape of the bed
                                    // is never flattened.
                                    || bedDepths[nx][ny] - result[nx][ny]
                                    < 0.5f) {
                                continue;
                            }

                            limit = Math.min(limit, result[nx][ny]);
                        }
                    }

                    if (limit < next[x][y]) {
                        next[x][y] = limit;
                    }
                }
            }

            result = next;
        }

        return result;
    }

    /** Noise for the height of the ledge, from 0 to 1. */
    private static float ledgeHeightNoise(float worldX, float worldY) {
        return 0.65f * smoothNoise(worldX / 8.0f + 101.0f, worldY / 8.0f + 3.0f)
                + 0.35f * smoothNoise(worldX / 3.0f + 19.0f, worldY / 3.0f + 61.0f);
    }

    /** Smooth value noise in the range 0 to 1, with a lattice spacing of 1. */
    private static float smoothNoise(float x, float y) {

        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);

        float fx = x - x0;
        float fy = y - y0;

        fx = fx * fx * (3.0f - 2.0f * fx);
        fy = fy * fy * (3.0f - 2.0f * fy);

        float top = latticeValue(x0, y0)
                + (latticeValue(x0 + 1, y0) - latticeValue(x0, y0)) * fx;
        float bottom = latticeValue(x0, y0 + 1)
                + (latticeValue(x0 + 1, y0 + 1) - latticeValue(x0, y0 + 1)) * fx;

        return top + (bottom - top) * fy;
    }

    /** A repeatable pseudo-random value from 0 to 1 for a lattice point. */
    private static float latticeValue(int x, int y) {

        int hash = x * 374761393 + y * 668265263;
        hash = (hash ^ (hash >>> 13)) * 1274126177;
        hash ^= hash >>> 16;

        return (hash & 0xffff) / 65535.0f;
    }

    /**
     * Removes steep edges from the riverbed.
     *
     * Neighbouring blocks of the bed may differ by at most
     * MAXIMUM_BED_SLOPE blocks of height per block of distance (1.0 is a
     * staircase you can walk up, with no step higher than one block). Where
     * a pair is steeper than that, the deeper block is raised to fit. If it
     * can't be raised any further (the river would run out of depth, which
     * happens on bumpy or steeply sloping terrain, where the bed otherwise
     * copies every step in the ground), the shallower block is dug a little
     * deeper instead. The bed is allowed to go a bit deeper than the River
     * Depth setting for this.
     *
     * This also caps how steep the banks of the U can be, so a very high
     * Bank Steepness setting gives at most a 45 degree bank. The wall
     * between the bank and the bed is never touched, as only painted blocks
     * are compared.
     */
    private float[][] limitBedSlopes(
            Rectangle area,
            float[][] bedDepths,
            int[][] riverIds,
            float[][] bankDistances) {

        final float maximumExtraDepth = 1.5f;

        int width = area.width;
        int height = area.height;

        float[][] terrain = new float[width][height];
        float[][] floor = new float[width][height];
        boolean[][] bed = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                float terrainHeight = heightAt(
                        area.x + x, area.y + y);

                if (riverIds[x][y] == 0
                        || !isRiverPainted(area.x + x, area.y + y)
                        || !Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                bed[x][y] = true;
                terrain[x][y] = terrainHeight;
                floor[x][y] = terrainHeight
                        - Math.max(1.0f, bedDepths[x][y]);
            }
        }

        float maximumDepth = riverDepth * maximumExtraDepth;

        for (int pass = 0; pass < 300; pass++) {

            boolean changed = false;

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    if (!bed[x][y]) {
                        continue;
                    }

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if ((dx == 0 && dy == 0)
                                    || nx < 0 || nx >= width
                                    || ny < 0 || ny >= height
                                    || !bed[nx][ny]
                                    || riverIds[nx][ny] != riverIds[x][y]) {
                                continue;
                            }

                            float distance = (dx == 0 || dy == 0)
                                    ? 1.0f : 1.41421356f;

                            float slopeLimit = Math.max(MAXIMUM_BED_SLOPE,
                                    riverSteepness * 0.25f
                                    + Math.max(0, riverSteepness - 10)
                                    * 1.0f);

                            // Well away from both banks: a gentler limit
                            // (rising with the steepness setting).
                            if (bankDistances != null
                                    && Math.min(bankDistances[x][y],
                                    bankDistances[nx][ny])
                                    > MID_RIVER_DISTANCE) {
                                slopeLimit = Math.min(slopeLimit,
                                        MID_RIVER_SLOPE
                                        + riverSteepness * riverSteepness
                                        * 0.05f);
                            }

                            float limit = slopeLimit * distance;

                            // This block is too deep compared with its
                            // neighbour. Raise it, but not above the point
                            // where only one block of river is left...
                            float wanted = floor[nx][ny] - limit;

                            if (floor[x][y] < wanted - 0.001f) {

                                float highest = terrain[x][y] - 1.0f;
                                float raised = Math.min(wanted, highest);

                                if (raised > floor[x][y] + 0.001f) {
                                    floor[x][y] = raised;
                                    changed = true;
                                }

                                // ...and dig the neighbour deeper for any
                                // difference that is left over.
                                float neighbourWanted = floor[x][y] + limit;
                                float deepest = terrain[nx][ny] - maximumDepth;
                                float lowered = Math.max(
                                        neighbourWanted, deepest);

                                if (floor[nx][ny] > neighbourWanted + 0.001f
                                        && lowered < floor[nx][ny] - 0.001f) {
                                    floor[nx][ny] = lowered;
                                    changed = true;
                                }
                            }
                        }
                    }
                }
            }

            if (!changed) {
                break;
            }
        }

        float[][] limited = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                limited[x][y] = bedDepths[x][y];

                if (bed[x][y]) {
                    limited[x][y] = Math.max(0.0f, Math.min(
                            maximumDepth, terrain[x][y] - floor[x][y]));
                }
            }
        }

        return limited;
    }

    /**
     * Lowers the bed wherever it is higher than the bed around it (a bump
     * between the deep end of one bend and the next, or a steep shoulder at
     * the end of an inner bend), by taking it down towards the average of
     * the bed around it. The bed is never raised, so nothing gets shallower,
     * and each column is only taken down a limited amount.
     */
    private float[][] fillBedBumps(
            Rectangle area, float[][] bedDepths, int[][] riverIds) {

        int width = area.width;
        int height = area.height;
        int reach = BUMP_REACH;

        float[][] floor = new float[width][height];
        float[][] terrain = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                float h = heightAt(area.x + x, area.y + y);
                terrain[x][y] = h;
                floor[x][y] = h - bedDepths[x][y];
            }
        }

        float[][] result = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                result[x][y] = bedDepths[x][y];

                if (!isRiverPainted(area.x + x, area.y + y)
                        || riverIds[x][y] == 0) {
                    continue;
                }

                float sum = 0;
                float total = 0;

                for (int dx = -reach; dx <= reach; dx++) {
                    for (int dy = -reach; dy <= reach; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || ny < 0 || nx >= width
                                || ny >= height
                                || riverIds[nx][ny] != riverIds[x][y]
                                || !isRiverPainted(area.x + nx, area.y + ny)) {
                            continue;
                        }

                        float w = 1.0f - (float) Math.sqrt(dx * dx + dy * dy)
                                / (reach + 1.0f);

                        if (w <= 0.0f) {
                            continue;
                        }

                        sum += floor[nx][ny] * w;
                        total += w;
                    }
                }

                if (total <= 0.0f) {
                    continue;
                }

                float lowering = floor[x][y] - sum / total;

                if (lowering > 0.0f) {
                    result[x][y] = bedDepths[x][y]
                            + Math.min(lowering, BUMP_MAX_LOWERING);
                }
            }
        }

        return result;
    }

    private float[][] smoothWholeRiverbed(
            Rectangle area,
            float[][] bedDepths,
            int[][] riverIds) {

        int width = area.width;
        int height = area.height;

        float[][] current = new float[width][height];

        // Convert depths into absolute bed-floor elevations.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                float terrainHeight = heightAt(
                        area.x + x,
                        area.y + y);

                current[x][y] = terrainHeight
                        - Math.max(1.0f, bedDepths[x][y]);
            }
        }

        // Smooth the actual floor elevations.
        for (int pass = 0; pass < 2; pass++) {

            float[][] next = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    next[x][y] = current[x][y];

                    if (!isRiverPainted(area.x + x, area.y + y)
                            || riverIds[x][y] == 0) {
                        continue;
                    }

                    float total = current[x][y] * 4.0f;
                    float totalWeight = 4.0f;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            if (dx == 0 && dy == 0) {
                                continue;
                            }

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || nx >= width
                                    || ny < 0 || ny >= height) {
                                continue;
                            }

                            if (riverIds[nx][ny] != riverIds[x][y]
                                    || !isRiverPainted(
                                    area.x + nx,
                                    area.y + ny)) {
                                continue;
                            }

                            float weight = (dx == 0 || dy == 0)
                                    ? 1.0f : 0.5f;

                            total += current[nx][ny] * weight;
                            totalWeight += weight;
                        }
                    }

                    float average = total / totalWeight;

                    next[x][y] = current[x][y]
                            + (average - current[x][y]) * 0.35f;
                }
            }

            current = next;
        }

        // Convert the smoothed floor elevations back into depths.
        float[][] smoothedDepths = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                float terrainHeight = heightAt(
                        area.x + x,
                        area.y + y);

                smoothedDepths[x][y] = bedDepths[x][y];

                if (!isRiverPainted(area.x + x, area.y + y)
                        || riverIds[x][y] == 0
                        || !Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                float depth = terrainHeight - current[x][y];

                smoothedDepths[x][y] = Math.max(
                        0.0f,
                        Math.min(riverDepth, depth));
            }
        }

        return smoothedDepths;
    }

    private float[][] smoothBedDepthAlongRiver(
            Rectangle area,
            float[][] bedDepths,
            float[][] bankDistances,
            int[][] riverIds) {

        int width = area.width;
        int height = area.height;

        // Calculate the river direction once for each painted block.
        float[][] directions = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                directions[x][y] = Float.NaN;

                if (!isRiverPainted(area.x + x, area.y + y)
                        || riverIds[x][y] == 0) {
                    continue;
                }

                directions[x][y] = calculateRiverDirection(
                        area.x + x,
                        area.y + y,
                        bankDistances,
                        riverIds,
                        area);
            }
        }

        float[][] current = bedDepths;

        // Smooth the bed along the river's direction,
        // without smoothing across its width.
        for (int pass = 0; pass < ALONG_RIVER_SMOOTHING_PASSES; pass++) {

            float[][] next = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    next[x][y] = current[x][y];

                    if (!isRiverPainted(area.x + x, area.y + y)
                            || riverIds[x][y] == 0) {
                        continue;
                    }

                    float direction = directions[x][y];

                    if (Float.isNaN(direction)) {
                        continue;
                    }

                    float total = current[x][y] * 2.0f;
                    float totalWeight = 2.0f;

                    float directionX = (float) Math.cos(direction);
                    float directionY = (float) Math.sin(direction);

                    // Sample up to four blocks in both directions
                    // along the river.
                    for (int distance = 1; distance <= 4; distance++) {

                        float weight = (float) Math.exp(
                                -(distance * distance) / 8.0f);

                        for (int sign = -1; sign <= 1; sign += 2) {

                            int nx = x + Math.round(
                                    sign * distance * directionX);

                            int ny = y + Math.round(
                                    sign * distance * directionY);

                            if (nx < 0 || nx >= width
                                    || ny < 0 || ny >= height) {
                                continue;
                            }

                            if (riverIds[nx][ny] != riverIds[x][y]) {
                                continue;
                            }

                            if (!isRiverPainted(
                                    area.x + nx,
                                    area.y + ny)) {
                                continue;
                            }

                            total += current[nx][ny] * weight;
                            totalWeight += weight;
                        }
                    }

                    next[x][y] = total / totalWeight;
                }
            }

            current = next;
        }

        return current;
    }

    /** Whether the column is under existing water, such as a lake or the sea. */
    private boolean isExistingWater(int worldX, int worldY) {

        float terrainHeight = heightAt(worldX, worldY);

        return Float.isFinite(terrainHeight)
                && terrainHeight != -Float.MAX_VALUE
                && dimension.getWaterLevelAt(worldX, worldY)
                > blockLevel(terrainHeight);
    }

    private float[][] calculateDistanceField(Rectangle area) {

        int width = area.width;
        int height = area.height;

        float[][] distances = new float[width][height];

        float diagonalCost = 1.41421356f;

        // First pass: initialise distances.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                int worldX = area.x + x;
                int worldY = area.y + y;

                if (isRiverPainted(worldX, worldY)
                        || isExistingWater(worldX, worldY)) {
                    // Existing water (a lake or the sea) is not a bank: the
                    // river's bed carries on at its depth into it, instead
                    // of rising into a mound where the river ends.
                    distances[x][y] = Float.POSITIVE_INFINITY;
                } else {
                    distances[x][y] = 0;
                }
            }
        }

        // Forward pass: top-left towards bottom-right.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                float distance = distances[x][y];

                if (x > 0) {
                    distance = Math.min(distance,
                            distances[x - 1][y] + 1);

                    if (y > 0) {
                        distance = Math.min(distance,
                                distances[x - 1][y - 1] + diagonalCost);
                    }

                    if (y < height - 1) {
                        distance = Math.min(distance,
                                distances[x - 1][y + 1] + diagonalCost);
                    }
                }
                if (y > 0) {
                    distance = Math.min(distance,
                            distances[x][y - 1] + 1);
                }
                distances[x][y] = distance;
            }
        }
        // Backward pass: bottom-right towards top-left.
        for (int x = width - 1; x >= 0; x--) {
            for (int y = height - 1; y >= 0; y--) {

                float distance = distances[x][y];

                if (x < width - 1) {
                    distance = Math.min(distance,
                            distances[x + 1][y] + 1);

                    if (y > 0) {
                        distance = Math.min(distance,
                                distances[x + 1][y - 1] + diagonalCost);
                    }

                    if (y < height - 1) {
                        distance = Math.min(distance,
                                distances[x + 1][y + 1] + diagonalCost);
                    }
                }

                if (y < height - 1) {
                    distance = Math.min(distance,
                            distances[x][y + 1] + 1);
                }

                distances[x][y] = distance;
            }
        }
        return distances;
    }


    private float[][] calculateCentreDistanceField(
            Rectangle area,
            float[][] bankDistances) {

        int width = area.width;
        int height = area.height;

        float[][] centreDistances = new float[width][height];
        float[][] propagationDistances = new float[width][height];

        PriorityQueue<CentreNode> queue =
                new PriorityQueue<>(
                        (a, b) -> Float.compare(a.distance, b.distance));

        // Initialise the fields.
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                centreDistances[x][y] = -1.0f;
                propagationDistances[x][y] = Float.POSITIVE_INFINITY;

                if (!isRiverPainted(area.x + x, area.y + y)) {
                    continue;
                }

                float distance = bankDistances[x][y];

                if (!Float.isFinite(distance) || distance <= 0) {
                    continue;
                }

                // A centreline point is a local maximum of
                // the distance from the river bank.
                boolean isRidge = true;

                for (int dx = -1; dx <= 1 && isRidge; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        if (dx == 0 && dy == 0) {
                            continue;
                        }

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || nx >= width
                                || ny < 0 || ny >= height) {
                            continue;
                        }
                        if (!isRiverPainted(area.x + nx, area.y + ny)) {
                            continue;
                        }
                        if (bankDistances[nx][ny] > distance + 0.01f) {
                            isRidge = false;
                            break;
                        }
                    }
                }

                if (isRidge) {
                    propagationDistances[x][y] = 0.0f;
                    centreDistances[x][y] = distance;

                    queue.add(new CentreNode(
                            x, y, 0.0f, distance));
                }
            }
        }

        // Propagate each centreline width estimate through
        // its own connected painted river area.
        int[] dx = {-1, 0, 1, -1, 1, -1, 0, 1};
        int[] dy = {-1, -1, -1, 0, 0, 1, 1, 1};

        while (!queue.isEmpty()) {

            CentreNode current = queue.poll();

            if (current.distance > propagationDistances[current.x][current.y]
                    + 0.001f) {
                continue;
            }

            for (int i = 0; i < dx.length; i++) {

                int nx = current.x + dx[i];
                int ny = current.y + dy[i];

                if (nx < 0 || nx >= width
                        || ny < 0 || ny >= height) {
                    continue;
                }

                if (!isRiverPainted(area.x + nx, area.y + ny)) {
                    continue;
                }

                float stepCost = (dx[i] == 0 || dy[i] == 0)
                        ? 1.0f
                        : 1.41421356f;

                float newDistance = current.distance + stepCost;

                if (newDistance >= propagationDistances[nx][ny]) {
                    continue;
                }

                propagationDistances[nx][ny] = newDistance;
                centreDistances[nx][ny] = current.centreDistance;

                queue.add(new CentreNode(
                        nx,
                        ny,
                        newDistance,
                        current.centreDistance));
            }
        }

        return centreDistances;
    }

    private float[][] smoothCentreDistanceField(
            Rectangle area,
            float[][] bankDistances,
            float[][] centreDistances) {

        int width = area.width;
        int height = area.height;

        float[][] current = centreDistances;

        for (int pass = 0; pass < 4; pass++) {

            float[][] next = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {

                    if (!isRiverPainted(area.x + x, area.y + y)) {
                        next[x][y] = -1.0f;
                        continue;
                    }

                    float total = 0;
                    int count = 0;

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            int nx = x + dx;
                            int ny = y + dy;

                            if (nx < 0 || nx >= width
                                    || ny < 0 || ny >= height) {
                                continue;
                            }
                            if (!isRiverPainted(area.x + nx, area.y + ny)) {
                                continue;
                            }

                            float value = current[nx][ny];

                            if (value >= 0
                                    && value < Float.POSITIVE_INFINITY) {
                                total += value;
                                count++;
                            }
                        }
                    }

                    float smoothed = count > 0
                            ? total / count
                            : current[x][y];

                    next[x][y] = Math.max(
                            smoothed,
                            bankDistances[x][y]);
                }
            }

            current = next;
        }

        return current;
    }

    private static class BendEndpoint {

        private final int x;
        private final int y;
        private final int riverId;
        private final float floorY;
        private final float directionX;
        private final float directionY;

        private BendEndpoint(
                int x,
                int y,
                int riverId,
                float floorY,
                float directionX,
                float directionY) {

            this.x = x;
            this.y = y;
            this.riverId = riverId;
            this.floorY = floorY;
            this.directionX = directionX;
            this.directionY = directionY;
        }
    }

    private List<BendEndpoint> findBendEndpoints(
            Rectangle area,
            float[][] bankDistances,
            int[][] riverIds,
            float[][][] bendInfoField,
            float[][] baseBedDepths,
            float[][] bendDepthAdjustments,
            float[][] finalBedDepths) {

        List<BendEndpoint> endpoints = new ArrayList<>();

        int width = area.width;
        int height = area.height;

        boolean[][] endpointFound = new boolean[width][height];

        float minimumBendStrength = 0.12f;
        float minimumOutsideStrength = 0.35f;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                int worldX = area.x + x;
                int worldY = area.y + y;

                if (!isRiverPainted(worldX, worldY)) {
                    continue;
                }

                int riverId = riverIds[x][y];

                if (riverId == 0) {
                    continue;
                }

                float bend = bendInfoField[0][x][y];
                float outsidePosition = bendInfoField[1][x][y];

                if (bend < minimumBendStrength
                        || outsidePosition > -minimumOutsideStrength) {
                    continue;
                }

                float direction = calculateRiverDirection(
                        worldX,
                        worldY,
                        bankDistances,
                        riverIds,
                        area);

                if (Float.isNaN(direction)) {
                    continue;
                }

                float directionX = (float) Math.cos(direction);
                float directionY = (float) Math.sin(direction);

                boolean previousChannel = false;
                boolean nextChannel = false;

                for (int distance = 2; distance <= 5; distance++) {

                    int previousX = Math.round(x - directionX * distance);
                    int previousY = Math.round(y - directionY * distance);

                    int nextX = Math.round(x + directionX * distance);
                    int nextY = Math.round(y + directionY * distance);

                    if (previousX >= 0 && previousX < width
                            && previousY >= 0 && previousY < height
                            && riverIds[previousX][previousY] == riverId
                            && bendInfoField[0][previousX][previousY]
                            >= minimumBendStrength
                            && bendInfoField[1][previousX][previousY]
                            <= -minimumOutsideStrength) {
                        previousChannel = true;
                    }

                    if (nextX >= 0 && nextX < width
                            && nextY >= 0 && nextY < height
                            && riverIds[nextX][nextY] == riverId
                            && bendInfoField[0][nextX][nextY]
                            >= minimumBendStrength
                            && bendInfoField[1][nextX][nextY]
                            <= -minimumOutsideStrength) {
                        nextChannel = true;
                    }
                }

                if (previousChannel == nextChannel) {
                    continue;
                }

                boolean tooClose = false;

                for (int dx = -3; dx <= 3 && !tooClose; dx++) {
                    for (int dy = -3; dy <= 3; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || nx >= width
                                || ny < 0 || ny >= height) {
                            continue;
                        }

                        if (endpointFound[nx][ny]) {
                            tooClose = true;
                            break;
                        }
                    }
                }

                if (tooClose) {
                    continue;
                }

                float terrainHeight = heightAt(
                        worldX, worldY);

                if (!Float.isFinite(terrainHeight)
                        || terrainHeight == -Float.MAX_VALUE) {
                    continue;
                }

                float bedDepth = finalBedDepths[x][y];

                float floorY = terrainHeight
                        - Math.max(1.0f, bedDepth);

                endpoints.add(new BendEndpoint(
                        worldX,
                        worldY,
                        riverId,
                        floorY,
                        directionX,
                        directionY));

                endpointFound[x][y] = true;
            }
        }

        return endpoints;
    }

    private List<BendEndpoint[]> pairBendEndpoints(
            List<BendEndpoint> endpoints) {

        List<BendEndpoint[]> pairs = new ArrayList<>();

        boolean[] used = new boolean[endpoints.size()];

        for (int i = 0; i < endpoints.size(); i++) {

            if (used[i]) {
                continue;
            }

            BendEndpoint first = endpoints.get(i);

            int bestIndex = -1;
            float bestScore = Float.POSITIVE_INFINITY;

            for (int j = 0; j < endpoints.size(); j++) {

                if (i == j || used[j]) {
                    continue;
                }

                BendEndpoint second = endpoints.get(j);

                if (first.riverId != second.riverId) {
                    continue;
                }

                float dx = second.x - first.x;
                float dy = second.y - first.y;

                float distance = (float) Math.sqrt(
                        dx * dx + dy * dy);

                if (distance < 6.0f) {
                    continue;
                }

                float directionLength = (float) Math.sqrt(
                        first.directionX * first.directionX
                                + first.directionY * first.directionY);

                if (directionLength < 0.001f) {
                    continue;
                }

                float alignment = Math.abs(
                        (dx * first.directionX
                                + dy * first.directionY)
                                / (distance * directionLength));

                // Prefer endpoints separated along the direction
// of the river, joining successive outer-bend channels.
                float score = distance + (1.0f - alignment) * 30.0f;
                if (score < bestScore) {
                    bestScore = score;
                    bestIndex = j;
                }
            }

            if (bestIndex >= 0) {

                pairs.add(new BendEndpoint[]{
                        first,
                        endpoints.get(bestIndex)
                });

                used[i] = true;
                used[bestIndex] = true;
            }
        }

        return pairs;
    }

    private static class CentreNode {

        private final int x;
        private final int y;
        private final float distance;
        private final float centreDistance;

        private CentreNode(
                int x,
                int y,
                float distance,
                float centreDistance) {

            this.x = x;
            this.y = y;
            this.distance = distance;
            this.centreDistance = centreDistance;
        }
    }

    private static class PathNode {

        private final int x;
        private final int y;
        private final float cost;
        private final float priority;

        private PathNode(
                int x,
                int y,
                float cost,
                float priority) {

            this.x = x;
            this.y = y;
            this.cost = cost;
            this.priority = priority;
        }
    }

    private List<int[]> traceCentrelinePath(
            BendEndpoint start,
            BendEndpoint end,
            Rectangle area,
            float[][] bankDistances,
            float[][] centreDistances,
            int[][] riverIds) {

        int width = area.width;
        int height = area.height;

        int startX = start.x - area.x;
        int startY = start.y - area.y;
        int endX = end.x - area.x;
        int endY = end.y - area.y;

        if (startX < 0 || startX >= width
                || startY < 0 || startY >= height
                || endX < 0 || endX >= width
                || endY < 0 || endY >= height
                || start.riverId != end.riverId) {
            return new ArrayList<>();
        }

        int riverId = start.riverId;

        float[][] costs = new float[width][height];
        int[][] previousX = new int[width][height];
        int[][] previousY = new int[width][height];
        boolean[][] visited = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                costs[x][y] = Float.POSITIVE_INFINITY;
                previousX[x][y] = -1;
                previousY[x][y] = -1;
            }
        }

        PriorityQueue<PathNode> queue =
                new PriorityQueue<>(
                        (a, b) -> Float.compare(
                                a.priority, b.priority));

        costs[startX][startY] = 0.0f;

        queue.add(new PathNode(
                startX,
                startY,
                0.0f,
                0.0f));

        int[] dx = {-1, 0, 1, -1, 1, -1, 0, 1};
        int[] dy = {-1, -1, -1, 0, 0, 1, 1, 1};

        boolean found = false;

        while (!queue.isEmpty()) {

            PathNode current = queue.poll();

            int x = current.x;
            int y = current.y;

            if (visited[x][y]) {
                continue;
            }

            visited[x][y] = true;

            if (x == endX && y == endY) {
                found = true;
                break;
            }

            for (int i = 0; i < dx.length; i++) {

                int nx = x + dx[i];
                int ny = y + dy[i];

                if (nx < 0 || nx >= width
                        || ny < 0 || ny >= height
                        || visited[nx][ny]
                        || riverIds[nx][ny] != riverId
                        || !isRiverPainted(
                        area.x + nx,
                        area.y + ny)) {
                    continue;
                }

                float bankDistance = bankDistances[nx][ny];

                if (!Float.isFinite(bankDistance)
                        || bankDistance <= 0.0f) {
                    continue;
                }

                float stepCost =
                        (dx[i] == 0 || dy[i] == 0)
                                ? 1.0f
                                : 1.41421356f;

                // Prefer routes through the middle of the river.
// Penalise paths that travel close to either bank.

                float maximumCentreDistance = centreDistances[nx][ny];

                if (maximumCentreDistance <= 0.0f) {
                    continue;
                }

                float centreProgress = Math.min(
                        1.0f,
                        bankDistance / maximumCentreDistance);

                float bankPenalty = (float) Math.pow(
                        1.0f - centreProgress,
                        2.0f) * 4.0f;

                float newCost = current.cost
                        + stepCost
                        + bankPenalty;

                if (newCost >= costs[nx][ny]) {
                    continue;
                }

                costs[nx][ny] = newCost;
                previousX[nx][ny] = x;
                previousY[nx][ny] = y;

                float remainingDistance = (float) Math.sqrt(
                        (endX - nx) * (endX - nx)
                                + (endY - ny) * (endY - ny));

                queue.add(new PathNode(
                        nx,
                        ny,
                        newCost,
                        newCost + remainingDistance));
            }
        }

        if (!found) {
            return new ArrayList<>();
        }

        List<int[]> path = new ArrayList<>();

        int currentX = endX;
        int currentY = endY;

        while (currentX != startX || currentY != startY) {

            path.add(new int[]{
                    area.x + currentX,
                    area.y + currentY
            });

            int nextX = previousX[currentX][currentY];
            int nextY = previousY[currentX][currentY];

            if (nextX < 0 || nextY < 0) {
                return new ArrayList<>();
            }

            currentX = nextX;
            currentY = nextY;
        }

        path.add(new int[]{
                start.x,
                start.y
        });
        java.util.Collections.reverse(path);

        return path;
    }

    private List<int[]> smoothCentrelinePath(
            List<int[]> path,
            Rectangle area,
            int[][] riverIds) {

        if (path == null || path.size() < 3) {
            return path == null ? new ArrayList<>() : path;
        }

        List<int[]> current = new ArrayList<>();

        for (int[] point : path) {
            current.add(new int[]{point[0], point[1]});
        }

        for (int pass = 0; pass < 3; pass++) {

            List<int[]> next = new ArrayList<>();
            next.add(current.get(0));

            for (int i = 1; i < current.size() - 1; i++) {

                int[] previous = current.get(i - 1);
                int[] point = current.get(i);
                int[] following = current.get(i + 1);

                float targetX = (
                        previous[0] + point[0] * 2.0f
                                + following[0]) / 4.0f;

                float targetY = (
                        previous[1] + point[1] * 2.0f
                                + following[1]) / 4.0f;

                int localX = point[0] - area.x;
                int localY = point[1] - area.y;

                int riverId = riverIds[localX][localY];

                int bestX = point[0];
                int bestY = point[1];
                float bestDistance = Float.POSITIVE_INFINITY;

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int candidateX = Math.round(targetX) + dx;
                        int candidateY = Math.round(targetY) + dy;

                        int cx = candidateX - area.x;
                        int cy = candidateY - area.y;

                        if (cx < 0 || cx >= area.width
                                || cy < 0 || cy >= area.height) {
                            continue;
                        }

                        if (riverIds[cx][cy] != riverId
                                || !isRiverPainted(candidateX, candidateY)) {
                            continue;
                        }

                        if (Math.abs(candidateX - point[0]) > 1
                                || Math.abs(candidateY - point[1]) > 1) {
                            continue;
                        }

                        int[] last = next.get(next.size() - 1);

                        int stepX = Math.abs(candidateX - last[0]);
                        int stepY = Math.abs(candidateY - last[1]);

                        if (stepX > 1 || stepY > 1
                                || (stepX == 0 && stepY == 0)) {
                            continue;
                        }

                        float distance =
                                (candidateX - targetX) * (candidateX - targetX)
                                        + (candidateY - targetY) * (candidateY - targetY);

                        if (distance < bestDistance) {
                            bestDistance = distance;
                            bestX = candidateX;
                            bestY = candidateY;
                        }
                    }
                }

                next.add(new int[]{bestX, bestY});
            }

            next.add(current.get(current.size() - 1));
            current = next;
        }

        return current;
    }

    // ------------------------------------------------------------------
    // Helpers for river analysis. All arrays are indexed in "local"
    // coordinates, [x - area.x][y - area.y].
    // ------------------------------------------------------------------

    /**
     * Labels every 8-connected group of painted blocks with its own id
     * (1, 2, 3, ...). Blocks that are not painted get id 0.
     */
    private int[][] calculateConnectedRiverIds(Rectangle area) {

        int width = area.width;
        int height = area.height;

        int[][] ids = new int[width][height];
        boolean[][] painted = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                painted[x][y] = isRiverPainted(area.x + x, area.y + y);
            }
        }

        ArrayDeque<int[]> queue = new ArrayDeque<>();
        int nextId = 1;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (!painted[x][y] || ids[x][y] != 0) {
                    continue;
                }

                ids[x][y] = nextId;
                queue.add(new int[]{x, y});

                while (!queue.isEmpty()) {

                    int[] point = queue.poll();

                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {

                            if (dx == 0 && dy == 0) {
                                continue;
                            }

                            int nx = point[0] + dx;
                            int ny = point[1] + dy;

                            if (nx < 0 || nx >= width
                                    || ny < 0 || ny >= height
                                    || !painted[nx][ny]
                                    || ids[nx][ny] != 0) {
                                continue;
                            }

                            ids[nx][ny] = nextId;
                            queue.add(new int[]{nx, ny});
                        }
                    }
                }

                nextId++;
            }
        }

        return ids;
    }

    /**
     * Returns the direction (in radians) of the river's flow axis at the
     * given world position, or NaN if it can't be determined (for example
     * on the centre line, where the bank distance has no gradient).
     *
     * The bank-distance field rises towards the middle of the river, so its
     * gradient points across the river. The flow axis is perpendicular to it.
     * The result is an axis, not a heading: it is only defined up to 180
     * degrees, which is all the callers need.
     */
    private float calculateRiverDirection(
            int worldX,
            int worldY,
            float[][] bankDistances,
            int[][] riverIds,
            Rectangle area) {

        int x = worldX - area.x;
        int y = worldY - area.y;

        if (x < 1 || x >= area.width - 1
                || y < 1 || y >= area.height - 1
                || riverIds[x][y] == 0) {
            return Float.NaN;
        }

        float gradientX = 0.0f;
        float gradientY = 0.0f;

        // Sobel operator: a slightly smoothed gradient of the distance field.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {

                if (dx == 0 && dy == 0) {
                    continue;
                }

                float distance = bankDistances[x + dx][y + dy];

                if (!Float.isFinite(distance)) {
                    continue;
                }

                gradientX += dx * (dy == 0 ? 2 : 1) * distance;
                gradientY += dy * (dx == 0 ? 2 : 1) * distance;
            }
        }

        gradientX /= 8.0f;
        gradientY /= 8.0f;

        float magnitude = (float) Math.sqrt(
                gradientX * gradientX + gradientY * gradientY);

        if (magnitude < 0.25f) {
            return Float.NaN;
        }

        return (float) (Math.atan2(gradientY, gradientX) + Math.PI / 2.0);
    }

    /**
     * Measures how sharply the river bends at every painted block, and on
     * which side of the bend the block lies.
     *
     * Returns two layers:
     *   [0][x][y]  bend strength, relative to the river's width: the half
     *              width divided by the radius of the bend. Wide rivers need
     *              wider bends to score the same, so this is about 0.15 for
     *              a river bending with a radius of 3 river widths, and close
     *              to 0 on straight reaches.
     *   [1][x][y]  position relative to the bend, from -1 to +1. Negative
     *              means the outside of the bend (where the current erodes
     *              the bank and cuts the deepest), positive means the inside
     *              (where sediment is deposited).
     *
     * Method: the bank distance field is smoothed and its unit gradient n
     * (pointing from the nearest bank towards the middle of the river) is
     * taken. The divergence of n is -1/r on the outer half of a bend and
     * +1/r on the inner half, where r is the radius at that block.
     *
     * Painted banks are rough, and near a bank that roughness looks like
     * lots of tight little bends. Further in, the distance contours are much
     * smoother. So the bend is only measured in the interior of the river,
     * averaged along the flow, and every block between there and the bank
     * takes the value of the interior block on its own side of the river.
     * That gives each half of the river a single, consistent answer along
     * its whole cross-section.
     */
    private float[][][] calculateSmoothRiverBendInfo(
            Rectangle area,
            float[][] distances,
            int[][] riverIds) {

        final float minimumGradient = 0.5f;
        final float interiorFraction = 0.4f;
        final float fullSideCurvature = 0.005f;
        final int maximumWalk = 64;

        int width = area.width;
        int height = area.height;

        float[][] field = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                float distance = distances[x][y];
                field[x][y] = (riverIds[x][y] != 0 && Float.isFinite(distance))
                        ? distance
                        : 0.0f;
            }
        }

        field = blur3x3(field);
        field = blur3x3(field);

        // Unit gradient pointing from the nearest bank towards the middle.
        float[][] unitX = new float[width][height];
        float[][] unitY = new float[width][height];
        boolean[][] reliable = new boolean[width][height];

        for (int x = 1; x < width - 1; x++) {
            for (int y = 1; y < height - 1; y++) {

                if (riverIds[x][y] == 0) {
                    continue;
                }

                float gradientX = (field[x + 1][y] - field[x - 1][y]) / 2.0f;
                float gradientY = (field[x][y + 1] - field[x][y - 1]) / 2.0f;
                float magnitude = (float) Math.sqrt(
                        gradientX * gradientX + gradientY * gradientY);

                // Near the centre line the gradient flips direction and
                // is meaningless, so those blocks are skipped.
                if (magnitude < minimumGradient) {
                    continue;
                }

                unitX[x][y] = gradientX / magnitude;
                unitY[x][y] = gradientY / magnitude;
                reliable[x][y] = true;
            }
        }

        // Divergence of the unit gradient field (signed curvature).
        float[][] divergence = new float[width][height];
        boolean[][] hasDivergence = new boolean[width][height];

        for (int x = 1; x < width - 1; x++) {
            for (int y = 1; y < height - 1; y++) {

                if (!reliable[x][y]
                        || !reliable[x - 1][y] || !reliable[x + 1][y]
                        || !reliable[x][y - 1] || !reliable[x][y + 1]) {
                    continue;
                }

                divergence[x][y] =
                        (unitX[x + 1][y] - unitX[x - 1][y]) / 2.0f
                                + (unitY[x][y + 1] - unitY[x][y - 1]) / 2.0f;
                hasDivergence[x][y] = true;
            }
        }

        // Half width of the river at each block: walk towards the middle,
        // where the bank distance keeps rising until the centre line.
        float[][] halfWidths = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (!reliable[x][y]) {
                    continue;
                }

                float halfWidth = field[x][y];
                float walkX = x;
                float walkY = y;

                for (int step = 0; step < maximumWalk; step++) {

                    walkX += unitX[x][y];
                    walkY += unitY[x][y];

                    int sampleX = Math.round(walkX);
                    int sampleY = Math.round(walkY);

                    if (sampleX < 0 || sampleX >= width
                            || sampleY < 0 || sampleY >= height
                            || riverIds[sampleX][sampleY] != riverIds[x][y]) {
                        break;
                    }

                    halfWidth = Math.max(halfWidth, field[sampleX][sampleY]);
                }

                halfWidths[x][y] = halfWidth;
            }
        }

        // Interior blocks: measure the signed curvature by averaging the
        // divergence along the distance contour (following it round the
        // bend), over a stretch of river proportional to its width.
        float[][] interiorCurvature = new float[width][height];
        boolean[][] isInterior = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                float interiorDistance = interiorFraction * halfWidths[x][y];

                if (!hasDivergence[x][y]
                        || field[x][y] < interiorDistance) {
                    continue;
                }

                int length = Math.max(6, Math.min(40,
                        Math.round(2.5f * halfWidths[x][y])));

                float sum = (length + 1) * divergence[x][y];
                float weightSum = length + 1;

                for (int direction = -1; direction <= 1; direction += 2) {

                    float walkX = x;
                    float walkY = y;
                    float tangentX = -direction * unitY[x][y];
                    float tangentY = direction * unitX[x][y];

                    for (int step = 1; step <= length; step++) {

                        walkX += tangentX;
                        walkY += tangentY;

                        int sampleX = Math.round(walkX);
                        int sampleY = Math.round(walkY);

                        if (sampleX < 0 || sampleX >= width
                                || sampleY < 0 || sampleY >= height
                                || riverIds[sampleX][sampleY] != riverIds[x][y]
                                || !hasDivergence[sampleX][sampleY]) {
                            break;
                        }

                        float weight = length + 1 - step;
                        sum += weight * divergence[sampleX][sampleY];
                        weightSum += weight;

                        // Re-aim along the contour, keeping the same heading.
                        float nextX = -unitY[sampleX][sampleY];
                        float nextY = unitX[sampleX][sampleY];

                        if (nextX * tangentX + nextY * tangentY < 0.0f) {
                            nextX = -nextX;
                            nextY = -nextY;
                        }

                        tangentX = nextX;
                        tangentY = nextY;
                    }
                }

                interiorCurvature[x][y] = sum / weightSum;
                isInterior[x][y] = true;
            }
        }

        // Every block takes the answer of the interior block it reaches by
        // walking towards the middle of the river.
        float[][] bendStrength = new float[width][height];
        float[][] sidePosition = new float[width][height];
        boolean[][] assigned = new boolean[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (!reliable[x][y]) {
                    continue;
                }

                float walkX = x;
                float walkY = y;
                int foundX = -1;
                int foundY = -1;

                for (int step = 0; step <= maximumWalk; step++) {

                    int sampleX = Math.round(walkX);
                    int sampleY = Math.round(walkY);

                    if (sampleX < 0 || sampleX >= width
                            || sampleY < 0 || sampleY >= height
                            || riverIds[sampleX][sampleY] != riverIds[x][y]
                            || !reliable[sampleX][sampleY]) {
                        break;
                    }

                    if (isInterior[sampleX][sampleY]) {
                        foundX = sampleX;
                        foundY = sampleY;
                        break;
                    }

                    walkX += unitX[sampleX][sampleY];
                    walkY += unitY[sampleX][sampleY];
                }

                if (foundX < 0) {
                    continue;
                }

                float signed = interiorCurvature[foundX][foundY];
                float halfWidth = halfWidths[foundX][foundY];
                float offset = Math.max(0.0f,
                        halfWidth - field[foundX][foundY]);

                float blockRadius = 1.0f / Math.max(Math.abs(signed), 1.0e-6f);

                // Convert to the radius of the river's centre line: outside
                // blocks are further from the middle of the bend than the
                // centre line is, inside blocks closer.
                float centreRadius = signed < 0.0f
                        ? blockRadius - offset
                        : blockRadius + offset;

                centreRadius = Math.max(centreRadius, Math.max(1.0f, halfWidth));

                bendStrength[x][y] = halfWidth / centreRadius;
                sidePosition[x][y] = Math.max(-1.0f, Math.min(
                        1.0f, signed / fullSideCurvature));
                assigned[x][y] = true;
            }
        }

        // Blocks on the centre line have no direction of their own; borrow
        // from assigned neighbours so there is no gap in the middle.
        float[][][] result = new float[2][width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (riverIds[x][y] == 0) {
                    continue;
                }

                if (assigned[x][y]) {
                    result[0][x][y] = bendStrength[x][y];
                    result[1][x][y] = sidePosition[x][y];
                    continue;
                }

                float bendSum = 0.0f;
                float sideSum = 0.0f;
                int count = 0;

                for (int dx = -3; dx <= 3; dx++) {
                    for (int dy = -3; dy <= 3; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || nx >= width
                                || ny < 0 || ny >= height
                                || riverIds[nx][ny] != riverIds[x][y]
                                || !assigned[nx][ny]) {
                            continue;
                        }

                        bendSum += bendStrength[nx][ny];
                        sideSum += sidePosition[nx][ny];
                        count++;
                    }
                }

                if (count > 0) {
                    result[0][x][y] = bendSum / count;
                    result[1][x][y] = sideSum / count;
                }
            }
        }

        // Light smoothing of the bend strength, so it changes gradually
        // along the river.
        for (int pass = 0; pass < 4; pass++) {
            result[0] = blurWithinRivers(result[0], riverIds);
        }

        // Smooth the side as well, so a block whose own reading is wrong
        // (bank roughness can fool it) is outvoted by its neighbours.
        for (int pass = 0; pass < 3; pass++) {
            result[1] = blurWithinRivers(result[1], riverIds);
        }

        // On a wide river the readings change in straight sectors, because
        // the bend is read from the middle of the river. The blur above is
        // only a few blocks wide, so the edges of the sectors stay sharp
        // and show in the bed. Wide rivers are blurred over a distance that
        // grows with their width (narrow rivers are left as they were).
        float widest = 0.0f;
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (assigned[x][y]) {
                    widest = Math.max(widest, halfWidths[x][y]);
                }
            }
        }

        int spread = Math.min(20, (int) (widest / 2.5f));
        if (spread >= 2) {
            result[0] = boxBlurWithinRivers(result[0], riverIds, spread, 3);
            result[1] = boxBlurWithinRivers(result[1], riverIds, spread, 3);
        }

        return result;
    }

    /**
     * A box blur of the given radius, repeated, that only mixes blocks of
     * the same river (so the empty land outside does not pull the values at
     * the banks towards zero).
     */
    private static float[][] boxBlurWithinRivers(
            float[][] source,
            int[][] riverIds,
            int radius,
            int iterations) {

        int width = source.length;
        int height = width == 0 ? 0 : source[0].length;

        float[][] values = new float[width][height];
        float[][] mask = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                if (riverIds[x][y] != 0) {
                    values[x][y] = source[x][y];
                    mask[x][y] = 1.0f;
                }
            }
        }

        float[][] result = values;

        for (int i = 0; i < iterations; i++) {

            // Blur the values and the mask together and divide, which is
            // the average of the river blocks only. Each pass starts from
            // the averaged values, with the mask back at 1 inside rivers.
            float[][] sums = boxSum(result, mask, radius, true);
            float[][] counts = boxSum(mask, mask, radius, false);
            float[][] next = new float[width][height];

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    if (riverIds[x][y] != 0 && counts[x][y] > 0.0f) {
                        next[x][y] = sums[x][y] / counts[x][y];
                    }
                }
            }

            result = next;
        }

        return result;
    }

    /** The sum over a (2r+1) square of the values where the mask is set. */
    private static float[][] boxSum(float[][] values, float[][] mask,
            int radius, boolean weighted) {

        int width = values.length;
        int height = width == 0 ? 0 : values[0].length;

        float[][] across = new float[width][height];

        for (int y = 0; y < height; y++) {
            float run = 0.0f;
            for (int x = 0; x < width + radius; x++) {
                if (x < width) {
                    run += mask[x][y] * (weighted ? values[x][y] : 1.0f);
                }
                int out = x - 2 * radius - 1;
                if (out >= 0 && out < width) {
                    run -= mask[out][y] * (weighted ? values[out][y] : 1.0f);
                }
                int centre = x - radius;
                if (centre >= 0 && centre < width) {
                    across[centre][y] = run;
                }
            }
        }

        float[][] result = new float[width][height];

        for (int x = 0; x < width; x++) {
            float run = 0.0f;
            for (int y = 0; y < height + radius; y++) {
                if (y < height) {
                    run += across[x][y];
                }
                int out = y - 2 * radius - 1;
                if (out >= 0 && out < height) {
                    run -= across[x][out];
                }
                int centre = y - radius;
                if (centre >= 0 && centre < height) {
                    result[x][centre] = run;
                }
            }
        }

        return result;
    }

    /**
     * One pass of a 3x3 binomial blur that only mixes blocks of the same
     * river, so the values at the banks are not pulled towards zero by the
     * empty land outside.
     */
    private static float[][] blurWithinRivers(
            float[][] source,
            int[][] riverIds) {

        int width = source.length;
        int height = width == 0 ? 0 : source[0].length;

        float[][] result = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {

                if (riverIds[x][y] == 0) {
                    continue;
                }

                float sum = 0.0f;
                float weightSum = 0.0f;

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {

                        int nx = x + dx;
                        int ny = y + dy;

                        if (nx < 0 || nx >= width
                                || ny < 0 || ny >= height
                                || riverIds[nx][ny] != riverIds[x][y]) {
                            continue;
                        }

                        float weight = (dx == 0 ? 2.0f : 1.0f)
                                * (dy == 0 ? 2.0f : 1.0f);

                        sum += weight * source[nx][ny];
                        weightSum += weight;
                    }
                }

                result[x][y] = sum / weightSum;
            }
        }

        return result;
    }

    /** One pass of a 3x3 binomial blur; edges are clamped. */
    private static float[][] blur3x3(float[][] source) {

        int width = source.length;
        int height = width == 0 ? 0 : source[0].length;

        float[][] horizontal = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                float left = source[Math.max(0, x - 1)][y];
                float right = source[Math.min(width - 1, x + 1)][y];
                horizontal[x][y] = (left + 2.0f * source[x][y] + right) / 4.0f;
            }
        }

        float[][] result = new float[width][height];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                float below = horizontal[x][Math.max(0, y - 1)];
                float above = horizontal[x][Math.min(height - 1, y + 1)];
                result[x][y] = (below + 2.0f * horizontal[x][y] + above) / 4.0f;
            }
        }

        return result;
    }
}
