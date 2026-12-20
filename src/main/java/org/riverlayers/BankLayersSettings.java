package org.riverlayers;

import org.pepsoft.worldpainter.layers.Layer;
import org.pepsoft.worldpainter.layers.exporters.ExporterSettings;

import java.io.Serial;
import java.util.ArrayList;
import java.util.List;

/** The settings of a "Bank layers" layer. */
public class BankLayersSettings implements ExporterSettings {

    private final BankLayersLayer layer;

    // Used as the reach when there are no bank materials listed.
    private int thickness = 2;
    // The bank materials, each out to a distance from the water.
    private ArrayList<MaterialRule> rules = new ArrayList<>();
    // The top of the bank climbs from the water's layers to the terrain.
    private boolean slopeGradient = false;

    public BankLayersSettings(BankLayersLayer layer) {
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

    public int getThickness() {
        return thickness <= 0 ? 2 : thickness;
    }

    public void setThickness(int thickness) {
        this.thickness = Math.max(1, Math.min(32, thickness));
    }

    /**
     * The materials of the banks: each one goes from the water out to its
     * bank distance (in blocks). The one that reaches furthest sets the
     * edge of the bank; the others replace it where they overlap.
     */
    public List<MaterialRule> getRules() {

        List<MaterialRule> copy = new ArrayList<>();

        if (rules != null) {
            for (MaterialRule rule : rules) {
                copy.add(rule.clone());
            }
        }

        return copy;
    }

    public void setRules(List<MaterialRule> newRules) {

        ArrayList<MaterialRule> copy = new ArrayList<>();

        if (newRules != null) {
            for (MaterialRule rule : newRules) {
                copy.add(rule.clone());
            }
        }

        this.rules = copy;
    }

    public boolean isSlopeGradient() {
        return slopeGradient;
    }

    public void setSlopeGradient(boolean slopeGradient) {
        this.slopeGradient = slopeGradient;
    }

    @Override
    public ExporterSettings clone() {
        BankLayersSettings copy = new BankLayersSettings(layer);
        copy.setThickness(getThickness());
        copy.setRules(getRules());
        copy.setSlopeGradient(isSlopeGradient());
        return copy;
    }

    @Serial
    private static final long serialVersionUID = 1L;
}
