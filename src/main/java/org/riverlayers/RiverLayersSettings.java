
package org.riverlayers;

import org.pepsoft.worldpainter.layers.Layer;
import org.pepsoft.worldpainter.layers.exporters.ExporterSettings;

public class RiverLayersSettings implements ExporterSettings {

    private final RiverLayersLayer layer;

    private int riverDepth = 4;
    private int riverSteepness = 5;
    private int bendErosion = 2;
    // 0 = off, 1 = layered water, 2 = layers spread over the whole level.
    private int smoothWaterMode = 0;
    // Conquest Reforged layer blocks on the riverbed, in a smooth curve.
    private boolean conquestLayers = false;
    // Slope (degrees) up to which layers are used, and from which vertical
    // slabs are used; stairs in between. 0 in old saves means the default.
    private int layersUpToDegrees = 30;
    private int verticalSlabsFromDegrees = 60;
    // Stored the other way round so old saves have both switched on.
    private boolean stairsOff = false;
    private boolean verticalSlabsOff = false;
    // The river never runs steeper than this; where the ground is steeper
    // it cuts a channel into it instead. Off in old saves.
    // Conquest layers on the banks, out to this many blocks from the river,
    // in this material (null: the material of the bank).
    private boolean layeredBanks = false;
    private int layeredBankThickness = 2;
    private org.pepsoft.worldpainter.MixedMaterial layeredBankMaterial;
    // More materials for the banks, each out to a distance from the water.
    // May be null in settings saved before this existed.
    private java.util.List<MaterialRule> layeredBankRules;
    private boolean cutIntoTerrain = false;
    private int cutAngleDegrees = 20;
    private boolean waterfalls = false;
    private int waterfallDepth = 4;
    private boolean conquestWaterfall = false;
    // The angle of the walls the cut leaves beside the river (0 in settings
    // saved before this existed: the old fixed 70 degrees).
    private int cutWallAngleDegrees = 70;
    private boolean staggerCut = false;
    // How far in from the top of the cut it curves over, in blocks (0: sharp).
    private int roundedEdge = 0;
    private boolean ardaMist = false;

    // The materials for the riverbed and the cliffs. May be null in
    // settings saved before this existed.
    private java.util.ArrayList<MaterialRule> materialRules =
            new java.util.ArrayList<>();

    public RiverLayersSettings(RiverLayersLayer layer) {
        this.layer = layer;
    }

    @Override
    public boolean isApplyEverywhere() {
        return false;
    }

    @Override
    public Layer getLayer() {
        return layer;
    }

    public int getRiverDepth() {
        return riverDepth;
    }

    public void setRiverDepth(int riverDepth) {
        this.riverDepth = Math.max(1, Math.min(32, riverDepth));
    }

    public int getRiverSteepness() {
        return riverSteepness;
    }

    public void setRiverSteepness(int riverSteepness) {
        this.riverSteepness = Math.max(1, Math.min(20, riverSteepness));
    }

    public int getBendErosion() {
        return bendErosion;
    }

    public void setBendErosion(int bendErosion) {
        this.bendErosion = Math.max(0, Math.min(10, bendErosion));
    }

    public int getSmoothWater() {
        return smoothWaterMode;
    }

    public void setSmoothWater(int smoothWater) {
        this.smoothWaterMode = Math.max(0, Math.min(2, smoothWater));
    }

    /**
     * The materials that replace the blocks on the riverbed and the cliffs,
     * in priority order (the first one that fits a spot is used). Empty:
     * leave the blocks as they are.
     */
    public java.util.List<MaterialRule> getMaterialRules() {

        java.util.List<MaterialRule> copy = new java.util.ArrayList<>();

        if (materialRules != null) {
            for (MaterialRule rule : materialRules) {
                if (rule != null && rule.getMaterial() != null) {
                    copy.add(rule.clone());
                }
            }
        }

        return copy;
    }

    public void setMaterialRules(java.util.List<MaterialRule> rules) {

        materialRules = new java.util.ArrayList<>();

        if (rules != null) {
            for (MaterialRule rule : rules) {
                if (rule != null && rule.getMaterial() != null) {
                    materialRules.add(rule.clone());
                }
            }
        }
    }

    /** Whether Conquest Reforged layer blocks are placed on the riverbed. */
    public boolean isConquestLayers() {
        return conquestLayers;
    }

    public void setConquestLayers(boolean conquestLayers) {
        this.conquestLayers = conquestLayers;
    }

    public int getLayersUpToDegrees() {
        return layersUpToDegrees <= 0 ? 30 : layersUpToDegrees;
    }

    public void setLayersUpToDegrees(int degrees) {
        this.layersUpToDegrees = Math.max(1, Math.min(89, degrees));
    }

    public int getVerticalSlabsFromDegrees() {
        return verticalSlabsFromDegrees <= 0 ? 60 : verticalSlabsFromDegrees;
    }

    public void setVerticalSlabsFromDegrees(int degrees) {
        this.verticalSlabsFromDegrees = Math.max(1, Math.min(89, degrees));
    }

    /** One tick box for both stairs and the vertical shapes. */
    public boolean isUseVerticalLayers() {
        // Older projects had separate stairs and vertical slab boxes:
        // either one being on turns the single setting on.
        return !(verticalSlabsOff && stairsOff);
    }

    public void setUseVerticalLayers(boolean use) {
        this.verticalSlabsOff = !use;
        this.stairsOff = !use;
    }

    public boolean isUseStairs() {
        return isUseVerticalLayers();
    }

    public void setUseStairs(boolean use) {
        this.stairsOff = !use;
    }

    public boolean isUseVerticalSlabs() {
        return isUseVerticalLayers();
    }

    public void setUseVerticalSlabs(boolean use) {
        this.verticalSlabsOff = !use;
    }

    /** Returns the tidied block ID (lower case, minecraft: if no namespace), or null if it isn't one. */
    public static String tidyMaterialId(String id) {
        if (id == null) {
            return null;
        }
        String tidy = id.trim().toLowerCase(java.util.Locale.ROOT);
        if (tidy.isEmpty() || tidy.matches(".*\\s.*")) {
            return null;
        }
        if (!tidy.contains(":")) {
            tidy = "minecraft:" + tidy;
        }
        return tidy.matches("[a-z0-9_.\\-]+:[a-z0-9_.\\-/]+") ? tidy : null;
    }

    @Override
    public ExporterSettings clone() {
        RiverLayersSettings copy = new RiverLayersSettings(layer);
        copy.setRiverDepth(riverDepth);
        copy.setRiverSteepness(riverSteepness);
        copy.setBendErosion(bendErosion);
        copy.setSmoothWater(smoothWaterMode);
        copy.setMaterialRules(materialRules);
        copy.setConquestLayers(conquestLayers);
        copy.setLayersUpToDegrees(getLayersUpToDegrees());
        copy.setVerticalSlabsFromDegrees(getVerticalSlabsFromDegrees());
        copy.setUseVerticalLayers(isUseVerticalLayers());
        copy.setCutIntoTerrain(isCutIntoTerrain());
        copy.setCutAngleDegrees(getCutAngleDegrees());
        copy.setWaterfalls(isWaterfalls());
        copy.setWaterfallDepth(getWaterfallDepth());
        copy.setConquestWaterfall(isConquestWaterfall());
        copy.setCutWallAngleDegrees(getCutWallAngleDegrees());
        copy.setStaggerCut(isStaggerCut());
        copy.setRoundedEdge(getRoundedEdge());
        copy.setArdaMist(isArdaMist());
        copy.setLayeredBanks(isLayeredBanks());
        copy.setLayeredBankThickness(getLayeredBankThickness());
        copy.setLayeredBankMaterial(getLayeredBankMaterial());
        copy.setLayeredBankRules(getLayeredBankRules());
        return copy;
    }

    /** Whether the river cuts a channel into ground steeper than the angle. */
    public boolean isCutIntoTerrain() {
        return cutIntoTerrain;
    }

    public void setCutIntoTerrain(boolean cut) {
        this.cutIntoTerrain = cut;
    }

    public boolean isWaterfalls() {
        return waterfalls;
    }

    public void setWaterfalls(boolean waterfalls) {
        this.waterfalls = waterfalls;
    }

    /**
     * Whether the water falling down a waterfall is made of Conquest
     * waterfall blocks (some of them thinner, to roughen the fall) instead
     * of vertical water.
     */
    public boolean isConquestWaterfall() {
        return conquestWaterfall;
    }

    public void setConquestWaterfall(boolean conquestWaterfall) {
        this.conquestWaterfall = conquestWaterfall;
    }

    /** How far below the surface the river may carve before a waterfall. */
    public int getWaterfallDepth() {
        return waterfallDepth <= 0 ? 4 : waterfallDepth;
    }

    public void setWaterfallDepth(int depth) {
        this.waterfallDepth = Math.max(1, Math.min(64, depth));
    }

    public int getCutAngleDegrees() {
        return cutAngleDegrees <= 0 ? 20 : cutAngleDegrees;
    }

    public void setCutAngleDegrees(int degrees) {
        this.cutAngleDegrees = Math.max(1, Math.min(80, degrees));
    }

    public int getCutWallAngleDegrees() {
        return cutWallAngleDegrees <= 0 ? 70 : cutWallAngleDegrees;
    }

    public void setCutWallAngleDegrees(int degrees) {
        this.cutWallAngleDegrees = Math.max(10, Math.min(89, degrees));
    }

    public int getRoundedEdge() {
        return Math.max(0, Math.min(8, roundedEdge));
    }

    public void setRoundedEdge(int blocks) {
        this.roundedEdge = Math.max(0, Math.min(8, blocks));
    }

    public boolean isStaggerCut() {
        return staggerCut;
    }

    public void setStaggerCut(boolean staggerCut) {
        this.staggerCut = staggerCut;
    }

    public boolean isArdaMist() {
        return ardaMist;
    }

    public void setArdaMist(boolean ardaMist) {
        this.ardaMist = ardaMist;
    }

    public boolean isLayeredBanks() {
        return layeredBanks;
    }

    public void setLayeredBanks(boolean layeredBanks) {
        this.layeredBanks = layeredBanks;
    }

    public int getLayeredBankThickness() {
        return layeredBankThickness <= 0 ? 2 : layeredBankThickness;
    }

    public void setLayeredBankThickness(int thickness) {
        this.layeredBankThickness = Math.max(1, Math.min(32, thickness));
    }

    /**
     * The materials of the banks: each one goes from the water out to its
     * bank distance (in blocks). The one that reaches furthest sets the
     * edge of the bank; the others replace it where they overlap.
     */
    public java.util.List<MaterialRule> getLayeredBankRules() {

        java.util.List<MaterialRule> copy = new java.util.ArrayList<>();

        if (layeredBankRules != null) {
            for (MaterialRule rule : layeredBankRules) {
                copy.add(rule.clone());
            }
        }

        // Older settings had one bank material out to the thickness: it is
        // now the outermost entry of the list.
        if (layeredBankMaterial != null) {
            copy.add(new MaterialRule(layeredBankMaterial,
                    MaterialRule.ANY_SLOPE, 30, getLayeredBankThickness()));
        }

        return copy;
    }

    public void setLayeredBankRules(java.util.List<MaterialRule> rules) {

        java.util.List<MaterialRule> copy = new java.util.ArrayList<>();

        if (rules != null) {
            for (MaterialRule rule : rules) {
                copy.add(rule.clone());
            }
        }

        this.layeredBankRules = copy;
        this.layeredBankMaterial = null;
    }

    public org.pepsoft.worldpainter.MixedMaterial getLayeredBankMaterial() {
        return layeredBankMaterial;
    }

    public void setLayeredBankMaterial(
            org.pepsoft.worldpainter.MixedMaterial material) {
        this.layeredBankMaterial = material;
    }
}
