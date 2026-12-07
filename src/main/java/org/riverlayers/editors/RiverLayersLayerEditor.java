package org.riverlayers.editors;

import org.riverlayers.MaterialRule;
import org.riverlayers.RiverLayersLayer;
import org.riverlayers.RiverLayersSettings;
import org.pepsoft.minecraft.Material;
import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.MixedMaterial;
import org.pepsoft.worldpainter.Platform;
import org.pepsoft.worldpainter.layers.AbstractLayerEditor;
import org.pepsoft.worldpainter.layers.LayerEditor;
import org.pepsoft.worldpainter.layers.exporters.ExporterSettings;

import javax.swing.*;
import javax.swing.plaf.basic.BasicComboBoxEditor;
import java.awt.*;

public class RiverLayersLayerEditor extends AbstractLayerEditor<RiverLayersLayer> {

    private static final int DEFAULT_DEPTH = 4;
    private static final int DEFAULT_STEEPNESS = 5;
    private static final int DEFAULT_BEND_EROSION = 2;

    private final JSlider depthSlider = new JSlider(1, 32, DEFAULT_DEPTH);
    private final JSlider steepnessSlider = new JSlider(1, 20, DEFAULT_STEEPNESS);
    private final JSlider bendErosionSlider =
            new JSlider(0, 10, DEFAULT_BEND_EROSION);

    private final JSlider smoothWaterSlider = new JSlider(0, 2, 0);

    // The layer's own name and colour.
    private final JTextField nameField = new JTextField(20);
    private final JButton colourButton = new JButton("Colour...");
    private Color chosenColour = Color.CYAN;
    // Only change the layer's colour if one was picked here, so a layer's
    // own colour is never overwritten by the default shown for it.
    private boolean colourPicked = false;

    // The materials, in priority order, and the form for editing one.
    private final DefaultListModel<MaterialRule> ruleModel =
            new DefaultListModel<>();
    private final JList<MaterialRule> ruleList = new JList<>(ruleModel);
    private MaterialPicker picker;

    private final JSpinner layersUpToSpinner =
            new JSpinner(new SpinnerNumberModel(30, 1, 89, 1));
    private final JSpinner verticalFromSpinner =
            new JSpinner(new SpinnerNumberModel(60, 1, 89, 1));
    private final JCheckBox verticalBox =
            new JCheckBox("Use vertical layers", true);
    private final JCheckBox banksBox = new JCheckBox("Layered banks");
    private MaterialPicker bankRulePicker;
    private final DefaultListModel<MaterialRule> bankRuleModel =
            new DefaultListModel<>();
    private final JList<MaterialRule> bankRuleList =
            new JList<>(bankRuleModel);
    private final JSpinner bankRuleDistanceSpinner =
            new JSpinner(new SpinnerNumberModel(2, 1, 32, 1));
    private JPanel banksPanel;
    private boolean loadingBankRule;
    private JPanel conquestPanel;
    private Runnable fallUpdate = () -> { };
    private final JCheckBox waterfallBox = new JCheckBox("Waterfalls");
    private final JCheckBox conquestFallBox =
            new JCheckBox("Conquest waterfall");
    private final JSpinner waterfallDepthSpinner =
            new JSpinner(new SpinnerNumberModel(4, 1, 64, 1));
    private final JCheckBox cutBox =
            new JCheckBox("River cuts into terrain");
    private final JSpinner cutAngleSpinner =
            new JSpinner(new SpinnerNumberModel(20, 1, 80, 1));
    private final JCheckBox conquestBox = new JCheckBox(
            "Conquest layers on the riverbed (smooth curve)");

    private final JComboBox<String> slopeModeBox = new JComboBox<>(
            new String[] {"Any slope", "Above", "Below"});
    private final JSpinner slopeDegreesSpinner =
            new JSpinner(new SpinnerNumberModel(30, 0, 90, 1));
    private final JSpinner bankDistanceSpinner =
            new JSpinner(new SpinnerNumberModel(0, 0, 256, 1));

    /** A bold section title with a dividing line under it. */
    private static JComponent section(String title) {

        JLabel label = new JLabel(title);
        label.setFont(label.getFont().deriveFont(Font.BOLD));

        JPanel panel = new JPanel(new BorderLayout(0, 2));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        panel.add(label, BorderLayout.NORTH);
        panel.add(new JSeparator(), BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildMaterialsPanel(Platform platform) {

        JPanel panel = new JPanel(new BorderLayout(5, 5));

        JPanel materialsHeader = new JPanel(new BorderLayout(0, 4));
        materialsHeader.add(section("Material controls"),
                BorderLayout.NORTH);
        materialsHeader.add(new JLabel("Riverbed and cliff materials (the "
                + "first one that fits a spot is used):"),
                BorderLayout.CENTER);
        panel.add(materialsHeader, BorderLayout.NORTH);

        ruleList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list,
                    Object value, int index, boolean selected,
                    boolean focus) {
                return super.getListCellRendererComponent(list,
                        (index + 1) + ". " + ((MaterialRule) value).describe(),
                        index, selected, focus);
            }
        });
        ruleList.setVisibleRowCount(6);
        ruleList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        ruleList.addListSelectionListener(e -> {
            MaterialRule rule = ruleList.getSelectedValue();
            if (!e.getValueIsAdjusting() && rule != null) {
                loadRule(rule);
            }
        });

        JPanel listPanel = new JPanel(new BorderLayout(5, 5));
        listPanel.add(new JScrollPane(ruleList), BorderLayout.CENTER);

        JPanel listButtons = new JPanel(new GridLayout(1, 0, 5, 5));
        JButton remove = new JButton("Remove");
        JButton up = new JButton("Up");
        JButton down = new JButton("Down");
        remove.addActionListener(e -> removeRule());
        up.addActionListener(e -> moveRule(-1));
        down.addActionListener(e -> moveRule(1));
        listButtons.add(remove);
        listButtons.add(up);
        listButtons.add(down);
        listPanel.add(listButtons, BorderLayout.SOUTH);
        panel.add(listPanel, BorderLayout.CENTER);

        picker = new MaterialPicker(platform);

        slopeModeBox.setToolTipText("Where the material goes by slope: "
                + "anywhere, only on slopes steeper than the angle, or "
                + "only on slopes gentler than it.");
        slopeDegreesSpinner.setToolTipText("The slope angle in degrees "
                + "(0 flat, 45 one block up per block, 90 a vertical wall).");
        bankDistanceSpinner.setToolTipText("The material goes from the "
                + "centre of the river out to this many blocks away from "
                + "the bank. 0 covers everything, right to the bank and "
                + "the cliffs.");

        slopeModeBox.addActionListener(e -> slopeDegreesSpinner.setEnabled(
                slopeModeBox.getSelectedIndex() != 0));
        slopeDegreesSpinner.setEnabled(false);

        JPanel options = new JPanel(new GridLayout(0, 2, 5, 5));
        options.add(new JLabel("Place on slope:"));
        options.add(slopeModeBox);
        options.add(new JLabel("Slope angle (degrees):"));
        options.add(slopeDegreesSpinner);
        options.add(new JLabel("Centre out to (blocks from bank, 0 = all):"));
        options.add(bankDistanceSpinner);

        JPanel formButtons = new JPanel(new GridLayout(1, 0, 5, 5));
        JButton add = new JButton("Add material");
        JButton update = new JButton("Update selected");
        add.addActionListener(e -> addRule());
        update.addActionListener(e -> updateRule());
        formButtons.add(add);
        formButtons.add(update);

        JPanel form = new JPanel(new BorderLayout(5, 5));
        form.add(picker.component(), BorderLayout.NORTH);
        form.add(options, BorderLayout.CENTER);
        form.add(formButtons, BorderLayout.SOUTH);

        conquestBox.setToolTipText("Puts Conquest Reforged layer blocks on "
                + "the riverbed in a smooth curve, each matching the block "
                + "underneath. Needs Conquest Reforged in the game.");
        conquestBox.setToolTipText("Puts a Conquest Reforged layer block "
                + "on top of the riverbed so it curves smoothly. It "
                + "matches the block underneath, for any Conquest "
                + "material that has layers (for example "
                + "conquest:smooth_pebbles).");

        JPanel south = new JPanel(new BorderLayout(5, 5));
        south.add(form, BorderLayout.NORTH);
        layersUpToSpinner.setToolTipText("Slopes gentler than this get "
                + "layer blocks.");
        verticalBox.setToolTipText("Allows stairs and vertical slabs, "
                + "quarters and corners on the steeper slopes.");
        verticalFromSpinner.setToolTipText("Slopes steeper than this get "
                + "vertical slabs. In between: stairs.");

        JPanel shapes = new JPanel(new GridLayout(0, 2, 5, 5));
        shapes.add(new JLabel("Layers up to (degrees):"));
        shapes.add(layersUpToSpinner);
        shapes.add(verticalBox);
        shapes.add(new JLabel());
        shapes.add(new JLabel("Vertical slabs from (degrees):"));
        shapes.add(verticalFromSpinner);

        JPanel conquest = new JPanel(new BorderLayout(5, 5));
        conquest.add(conquestBox, BorderLayout.NORTH);
        conquest.add(shapes, BorderLayout.CENTER);
        conquest.add(banksPanel, BorderLayout.SOUTH);
        conquestPanel = conquest;
        panel.add(south, BorderLayout.SOUTH);

        return panel;
    }

    /** The bank material and the list of extra ones by distance from the water. */
    private JPanel buildBankMaterials(Platform platform) {

        bankRulePicker = new MaterialPicker(platform);

        bankRuleList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list,
                    Object value, int index, boolean selected,
                    boolean focus) {
                MaterialRule rule = (MaterialRule) value;
                String name = rule.getMaterial() == null ? "(nothing)"
                        : rule.getMaterial().getName();
                return super.getListCellRendererComponent(list,
                        (index + 1) + ". " + name + ", out to "
                        + rule.getBankDistance() + " from the water",
                        index, selected, focus);
            }
        });
        bankRuleList.setVisibleRowCount(4);
        bankRuleList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        bankRuleList.addListSelectionListener(e -> {
            MaterialRule rule = bankRuleList.getSelectedValue();
            if (!e.getValueIsAdjusting() && rule != null) {
                loadingBankRule = true;
                try {
                    bankRulePicker.setMaterial(rule.getMaterial());
                    bankRuleDistanceSpinner.setValue(
                            Math.max(1, rule.getBankDistance()));
                } finally {
                    loadingBankRule = false;
                }
            }
        });

        // A number typed in the box counts as soon as it is valid, and
        // changing it changes the selected bank material, so it is saved
        // without pressing Update.
        if (bankRuleDistanceSpinner.getEditor()
                instanceof JSpinner.DefaultEditor) {
            javax.swing.JFormattedTextField field =
                    ((JSpinner.DefaultEditor) bankRuleDistanceSpinner
                    .getEditor()).getTextField();
            if (field.getFormatter()
                    instanceof javax.swing.text.DefaultFormatter) {
                ((javax.swing.text.DefaultFormatter) field.getFormatter())
                        .setCommitsOnValidEdit(true);
            }
        }
        bankRuleDistanceSpinner.addChangeListener(e -> {
            int index = bankRuleList.getSelectedIndex();
            if (loadingBankRule || index < 0) {
                return;
            }
            MaterialRule current = bankRuleModel.get(index);
            int distance = ((Number) bankRuleDistanceSpinner.getValue())
                    .intValue();
            if (current.getBankDistance() != distance) {
                MaterialRule changed = current.clone();
                changed.setBankDistance(distance);
                bankRuleModel.set(index, changed);
            }
        });
        bankRuleDistanceSpinner.setToolTipText("The material goes from the "
                + "water out to this many blocks. The first one that fits "
                + "is used, so a nearer material replaces a further one. "
                + "The furthest material sets the edge of the bank.");

        JButton add = new JButton("Add");
        JButton update = new JButton("Update");
        JButton remove = new JButton("Remove");
        JButton up = new JButton("Up");
        JButton down = new JButton("Down");
        add.addActionListener(e -> {
            MaterialRule rule = bankRuleFromForm();
            if (rule != null) {
                bankRuleModel.addElement(rule);
                bankRuleList.setSelectedIndex(bankRuleModel.getSize() - 1);
            }
        });
        update.addActionListener(e -> {
            int index = bankRuleList.getSelectedIndex();
            MaterialRule rule = index < 0 ? null : bankRuleFromForm();
            if (rule != null) {
                bankRuleModel.set(index, rule);
            }
        });
        remove.addActionListener(e -> {
            int index = bankRuleList.getSelectedIndex();
            if (index >= 0) {
                bankRuleModel.remove(index);
                if (bankRuleModel.getSize() > 0) {
                    bankRuleList.setSelectedIndex(
                            Math.min(index, bankRuleModel.getSize() - 1));
                }
            }
        });
        up.addActionListener(e -> moveBankRule(-1));
        down.addActionListener(e -> moveBankRule(1));

        JPanel distanceRow = new JPanel(
                new FlowLayout(FlowLayout.LEFT, 5, 0));
        distanceRow.add(new JLabel("out to"));
        distanceRow.add(bankRuleDistanceSpinner);
        distanceRow.add(new JLabel("blocks from the water"));

        JPanel buttons = new JPanel(new GridLayout(1, 0, 5, 5));
        buttons.add(add);
        buttons.add(update);
        buttons.add(remove);
        buttons.add(up);
        buttons.add(down);

        JPanel form = new JPanel(new BorderLayout(5, 5));
        form.add(bankRulePicker.component(), BorderLayout.NORTH);
        form.add(distanceRow, BorderLayout.CENTER);
        form.add(buttons, BorderLayout.SOUTH);

        JPanel extra = new JPanel(new BorderLayout(5, 5));
        extra.add(new JLabel("Bank materials, from the water outwards "
                + "(the furthest one sets the edge of the bank):"),
                BorderLayout.NORTH);
        extra.add(new JScrollPane(bankRuleList), BorderLayout.CENTER);
        extra.add(form, BorderLayout.SOUTH);

        JPanel panel = new JPanel(new BorderLayout(5, 5));
        panel.add(extra, BorderLayout.CENTER);

        return panel;
    }

    private MaterialRule bankRuleFromForm() {

        MixedMaterial material = bankRulePicker.getMaterial();

        if (material == null) {
            JOptionPane.showMessageDialog(this,
                    "Choose a material first.", "Better Rivers",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }

        try {
            bankRuleDistanceSpinner.commitEdit();
        } catch (java.text.ParseException e) {
            // Keep the last valid number.
        }

        return new MaterialRule(material, MaterialRule.ANY_SLOPE, 30,
                ((Number) bankRuleDistanceSpinner.getValue()).intValue());
    }

    private void moveBankRule(int step) {
        int index = bankRuleList.getSelectedIndex();
        int target = index + step;
        if (index < 0 || target < 0 || target >= bankRuleModel.getSize()) {
            return;
        }
        MaterialRule rule = bankRuleModel.get(index);
        bankRuleModel.set(index, bankRuleModel.get(target));
        bankRuleModel.set(target, rule);
        bankRuleList.setSelectedIndex(target);
    }

    private java.util.List<MaterialRule> bankRules() {
        java.util.List<MaterialRule> rules = new java.util.ArrayList<>();
        for (int i = 0; i < bankRuleModel.getSize(); i++) {
            rules.add(bankRuleModel.get(i));
        }
        return rules;
    }

    private MaterialRule ruleFromForm() {

        MixedMaterial material = picker.getMaterial();

        if (material == null) {
            JOptionPane.showMessageDialog(this,
                    "Choose a material first.", "Better Rivers",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }

        try {
            slopeDegreesSpinner.commitEdit();
            bankDistanceSpinner.commitEdit();
        } catch (java.text.ParseException e) {
            // Keep the last valid numbers.
        }

        return new MaterialRule(material, slopeModeBox.getSelectedIndex(),
                ((Number) slopeDegreesSpinner.getValue()).intValue(),
                ((Number) bankDistanceSpinner.getValue()).intValue());
    }

    private void loadRule(MaterialRule rule) {
        picker.setMaterial(rule.getMaterial());
        slopeModeBox.setSelectedIndex(rule.getSlopeMode());
        slopeDegreesSpinner.setValue(rule.getSlopeDegrees());
        bankDistanceSpinner.setValue(rule.getBankDistance());
    }

    private void addRule() {
        MaterialRule rule = ruleFromForm();
        if (rule != null) {
            ruleModel.addElement(rule);
            ruleList.setSelectedIndex(ruleModel.getSize() - 1);
        }
    }

    private void updateRule() {
        int index = ruleList.getSelectedIndex();
        MaterialRule rule = index < 0 ? null : ruleFromForm();
        if (rule != null) {
            ruleModel.set(index, rule);
        }
    }

    private void removeRule() {
        int index = ruleList.getSelectedIndex();
        if (index >= 0) {
            ruleModel.remove(index);
            if (ruleModel.getSize() > 0) {
                ruleList.setSelectedIndex(
                        Math.min(index, ruleModel.getSize() - 1));
            }
        }
    }

    private void moveRule(int step) {
        int index = ruleList.getSelectedIndex();
        int target = index + step;
        if (index < 0 || target < 0 || target >= ruleModel.getSize()) {
            return;
        }
        MaterialRule rule = ruleModel.get(index);
        ruleModel.set(index, ruleModel.get(target));
        ruleModel.set(target, rule);
        ruleList.setSelectedIndex(target);
    }

    private java.util.List<MaterialRule> rules() {
        java.util.List<MaterialRule> rules = new java.util.ArrayList<>();
        for (int i = 0; i < ruleModel.getSize(); i++) {
            rules.add(ruleModel.get(i));
        }
        return rules;
    }

    /**
     * Picks a material: WorldPainter's own material selector (vanilla
     * blocks and custom materials) if it can be created, otherwise a box
     * that takes a block ID or one of the project's custom materials.
     */
    private static final class MaterialPicker {

        private Object selector;
        private JComboBox<Object> box;
        private final JComponent component;

        MaterialPicker(Platform platform) {
            JComponent created = createSelector(platform);
            if (created == null) {
                created = createFallback();
            }
            component = created;
        }

        JComponent component() {
            return component;
        }

        MixedMaterial getMaterial() {

            if (selector != null) {
                try {
                    Object material = selector.getClass()
                            .getMethod("getMaterial").invoke(selector);
                    return material instanceof MixedMaterial
                            ? (MixedMaterial) material : null;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    return null;
                }
            }

            Object item = box.getEditor().getItem();

            if (item instanceof MixedMaterial) {
                return (MixedMaterial) item;
            }

            String id = RiverLayersSettings.tidyMaterialId(
                    item == null ? null : item.toString());

            if (id == null) {
                return null;
            }

            try {
                return MixedMaterial.create(id, Material.get(id));
            } catch (RuntimeException e) {
                return null;
            }
        }

        void setMaterial(MixedMaterial material) {

            if (selector != null) {
                for (java.lang.reflect.Method method
                        : selector.getClass().getMethods()) {
                    if (method.getName().equals("setMaterial")
                            && method.getParameterCount() == 1
                            && method.getParameterTypes()[0]
                            .isAssignableFrom(MixedMaterial.class)) {
                        try {
                            method.invoke(selector, material);
                        } catch (ReflectiveOperationException
                                | RuntimeException e) {
                            // Leave the selector as it is.
                        }
                        return;
                    }
                }
            } else {
                box.setSelectedItem(material);
            }
        }

        private JComponent createSelector(Platform platform) {

            try {
                Class<?> type = Class.forName(
                        "org.pepsoft.worldpainter.MixedMaterialSelector");

                // Needs to read and write a MixedMaterial.
                type.getMethod("getMaterial");
                boolean writes = false;
                for (java.lang.reflect.Method method : type.getMethods()) {
                    writes |= method.getName().equals("setMaterial")
                            && method.getParameterCount() == 1;
                }
                if (!writes) {
                    throw new NoSuchMethodException("setMaterial");
                }

                for (java.lang.reflect.Constructor<?> constructor
                        : type.getConstructors()) {

                    Object[] arguments = new Object[
                            constructor.getParameterCount()];
                    boolean usable = true;

                    for (int i = 0; i < arguments.length; i++) {
                        Class<?> parameter =
                                constructor.getParameterTypes()[i];
                        if (parameter.isInstance(platform)) {
                            arguments[i] = platform;
                        } else if (parameter.isPrimitive()) {
                            usable = false;
                        }
                    }

                    if (!usable) {
                        continue;
                    }

                    try {
                        Object instance = constructor.newInstance(arguments);
                        if (instance instanceof JComponent) {
                            selector = instance;
                            invokeIfPresent(instance, "setPlatform", platform);
                            return (JComponent) instance;
                        }
                    } catch (ReflectiveOperationException
                            | RuntimeException e) {
                    }
                }

                StringBuilder found = new StringBuilder();
                for (java.lang.reflect.Constructor<?> constructor
                        : type.getConstructors()) {
                    found.append(' ').append(constructor);
                }
            } catch (ReflectiveOperationException | LinkageError
                    | RuntimeException e) {
            }

            return null;
        }

        private JComponent createFallback() {

            DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>();

            for (MixedMaterial material : availableMaterials()) {
                model.addElement(material);
            }

            box = new JComboBox<>(model);
            box.setEditable(true);
            box.setSelectedItem(null);
            box.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list,
                        Object value, int index, boolean selected,
                        boolean focus) {
                    return super.getListCellRendererComponent(list,
                            value instanceof MixedMaterial
                                    ? ((MixedMaterial) value).getName()
                                    : value, index, selected, focus);
                }
            });
            box.setEditor(new BasicComboBoxEditor() {
                @Override
                public void setItem(Object item) {
                    super.setItem(item instanceof MixedMaterial
                            ? ((MixedMaterial) item).getName() : item);
                    lastItem = item;
                }

                @Override
                public Object getItem() {
                    Object typed = super.getItem();
                    return lastItem instanceof MixedMaterial
                            && ((MixedMaterial) lastItem).getName()
                            .equals(String.valueOf(typed))
                            ? lastItem : typed;
                }

                private Object lastItem;
            });
            box.setToolTipText("Type a block ID (such as minecraft:stone) "
                    + "or pick one of the project's custom materials.");

            JPanel panel = new JPanel(new BorderLayout(5, 5));
            panel.add(new JLabel("Block ID or custom material:"),
                    BorderLayout.NORTH);
            panel.add(box, BorderLayout.CENTER);
            return panel;
        }

        private static void invokeIfPresent(Object target, String name,
                Object argument) {

            for (java.lang.reflect.Method method
                    : target.getClass().getMethods()) {
                if (method.getName().equals(name)
                        && method.getParameterCount() == 1
                        && method.getParameterTypes()[0]
                        .isInstance(argument)) {
                    try {
                        method.invoke(target, argument);
                    } catch (ReflectiveOperationException
                            | RuntimeException e) {
                        // Optional.
                    }
                    return;
                }
            }
        }

        /** The custom materials of the open project. */
        private static java.util.List<MixedMaterial> availableMaterials() {

            java.util.List<MixedMaterial> found = new java.util.ArrayList<>();

            try {
                Class<?> type = Class.forName(
                        "org.pepsoft.worldpainter.MixedMaterialManager");
                Object manager = type.getMethod("getInstance").invoke(null);
                Object result = type.getMethod("getMaterials")
                        .invoke(manager);
                for (Object item : (Object[]) result) {
                    if (item instanceof MixedMaterial) {
                        found.add((MixedMaterial) item);
                    }
                }
            } catch (ReflectiveOperationException | LinkageError
                    | RuntimeException e) {
            }

            return found;
        }
    }

    private final JLabel depthValue = new JLabel("4 blocks");
    private final JLabel steepnessValue = new JLabel("5");
    private final JLabel bendErosionValue = new JLabel("2");
    private final JLabel smoothWaterValue = new JLabel("Off");

    private static String smoothWaterText(int value) {
        switch (value) {
            case 1:
                return "1 - stepped water";
            case 2:
                return "2 - smooth water";
            default:
                return "Off";
        }
    }

    public RiverLayersLayerEditor(Platform platform) {

        setLayout(new BorderLayout(5, 5));

        JPanel header = new JPanel(new BorderLayout(5, 5));
        header.add(new JLabel("Name:"), BorderLayout.WEST);
        header.add(nameField, BorderLayout.CENTER);
        header.add(colourButton, BorderLayout.EAST);
        colourButton.addActionListener(e -> {
            Color picked = JColorChooser.showDialog(
                    this, "Layer colour", chosenColour);
            if (picked != null) {
                chosenColour = picked;
                colourPicked = true;
                showColour();
            }
        });

        JPanel controls = new JPanel(new GridLayout(0, 1, 5, 5));
        JPanel north = new JPanel(new BorderLayout(5, 5));
        north.add(header, BorderLayout.NORTH);
        north.add(controls, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        controls.add(section("Shape controls"));
        controls.add(new JLabel("Riverbed depth:"));
        controls.add(depthSlider);
        controls.add(depthValue);

        controls.add(new JLabel("Bank steepness:"));
        controls.add(steepnessSlider);
        controls.add(steepnessValue);
        controls.add(new JLabel("Bend erosion:"));
        controls.add(bendErosionSlider);
        controls.add(bendErosionValue);

        controls.add(new JLabel("Water surface:"));
        smoothWaterSlider.setMajorTickSpacing(1);
        smoothWaterSlider.setPaintTicks(true);
        smoothWaterSlider.setSnapToTicks(true);
        smoothWaterSlider.setToolTipText(
                "0: off. 1: stepped water: partial water layers so the "
                        + "surface slopes between whole-block levels, never "
                        + "above the banks. 2: smooth water: each layer is "
                        + "spread over several blocks along the whole "
                        + "length of a level, so the surface is one "
                        + "continuous line.");
        controls.add(smoothWaterSlider);
        controls.add(smoothWaterValue);

        JPanel banksRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        banksBox.setToolTipText("Conquest layers on the banks, out from "
                + "the river as far as the furthest material below, in a "
                + "smooth line that meets the water's layers and fades into "
                + "the ground.");
        banksRow.add(banksBox);
        banksPanel = new JPanel(new BorderLayout(5, 5));
        banksPanel.add(banksRow, BorderLayout.NORTH);
        banksPanel.add(buildBankMaterials(platform), BorderLayout.CENTER);

        JPanel cutRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        cutBox.setToolTipText("Where the ground is steeper than the angle, "
                + "the river keeps to the angle and cuts a steep, rough "
                + "V-shaped channel into the ground instead.");
        cutRow.add(cutBox);
        cutRow.add(new JLabel("max slope"));
        cutRow.add(cutAngleSpinner);
        cutRow.add(new JLabel("degrees"));

        add(buildMaterialsPanel(platform), BorderLayout.CENTER);

        JPanel carving = new JPanel(new BorderLayout(0, 4));
        carving.add(section("Terrain carving"), BorderLayout.NORTH);
        waterfallBox.setToolTipText("Where the river would have to cut "
                + "deeper below the surface than this, it stays shallow and "
                + "drops in a sheer eroded wall with water falling down it. "
                + "Needs \"River cuts into terrain\".");
        JPanel fallRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        fallRow.add(waterfallBox);
        fallRow.add(new JLabel("carve at most"));
        fallRow.add(waterfallDepthSpinner);
        fallRow.add(new JLabel("blocks below the surface"));
        conquestFallBox.setToolTipText("Replaces the water falling down "
                + "the waterfalls with Conquest waterfall blocks, some of "
                + "them thinner layers, so the falls look rougher. "
                + "Needs \"Waterfalls\".");
        JPanel conquestFallRow =
                new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        conquestFallRow.add(conquestFallBox);
        JPanel carvingRows = new JPanel(new GridLayout(0, 1, 0, 2));
        carvingRows.add(cutRow);
        carvingRows.add(fallRow);
        carvingRows.add(conquestFallRow);
        carving.add(carvingRows, BorderLayout.CENTER);
        Runnable fallEnabled = () -> {
            boolean on = cutBox.isSelected();
            waterfallBox.setEnabled(on);
            waterfallDepthSpinner.setEnabled(on && waterfallBox.isSelected());
            conquestFallBox.setEnabled(on && waterfallBox.isSelected());
        };
        cutBox.addActionListener(e -> fallEnabled.run());
        waterfallBox.addActionListener(e -> fallEnabled.run());
        fallUpdate = fallEnabled;

        JPanel conquestSection = new JPanel(new BorderLayout(0, 4));
        conquestSection.add(section("Conquest controls"),
                BorderLayout.NORTH);
        conquestSection.add(conquestPanel, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.add(carving, BorderLayout.NORTH);
        bottom.add(conquestSection, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        depthSlider.addChangeListener(e ->
                depthValue.setText(depthSlider.getValue() + " blocks"));

        steepnessSlider.addChangeListener(e ->
                steepnessValue.setText(
                        String.valueOf(steepnessSlider.getValue())));
        bendErosionSlider.addChangeListener(e ->
                bendErosionValue.setText(
                        String.valueOf(bendErosionSlider.getValue())));
        smoothWaterSlider.addChangeListener(e ->
                smoothWaterValue.setText(
                        smoothWaterText(smoothWaterSlider.getValue())));
    }

    private void showColour() {
        colourButton.setBackground(chosenColour);
        colourButton.setForeground(
                chosenColour.getRed() * 0.3 + chosenColour.getGreen() * 0.6
                        + chosenColour.getBlue() * 0.1 > 140
                        ? Color.BLACK : Color.WHITE);
        colourButton.setOpaque(true);
    }

    /** Public methods of the layer with one of these words in the name. */
    private static java.util.List<java.lang.reflect.Method> methodsNamed(
            Object layer, String... names) {

        java.util.List<java.lang.reflect.Method> found = new java.util.ArrayList<>();

        for (java.lang.reflect.Method method : layer.getClass().getMethods()) {
            for (String name : names) {
                if (method.getName().equalsIgnoreCase(name)) {
                    found.add(method);
                }
            }
        }

        return found;
    }

    /** The layer's colour, however this version of WorldPainter keeps it. */
    private static Color colourOf(RiverLayersLayer layer) {

        for (java.lang.reflect.Method method : methodsNamed(layer,
                "getColour", "getColor", "getPaint")) {

            if (method.getParameterCount() != 0) {
                continue;
            }

            try {
                Object value = method.invoke(layer);

                if (value instanceof Color) {
                    return (Color) value;
                }

                if (value instanceof Number) {
                    return new Color(((Number) value).intValue());
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Try the next one.
            }
        }

        return Color.CYAN;
    }

    /** Sets the layer's colour whichever way this WorldPainter takes it. */
    private static boolean setColourOf(RiverLayersLayer layer, Color colour) {

        for (java.lang.reflect.Method method : methodsNamed(layer,
                "setColour", "setColor", "setPaint")) {

            if (method.getParameterCount() != 1) {
                continue;
            }

            Class<?> type = method.getParameterTypes()[0];
            Object argument;

            if (type == int.class || type == Integer.class) {
                argument = colour.getRGB() & 0xffffff;
            } else if (type.isAssignableFrom(Color.class)) {
                argument = colour;
            } else {
                continue;
            }

            try {
                method.invoke(layer, argument);
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
            }
        }

        // Say what there is, so it can be sorted out.
        StringBuilder available = new StringBuilder();
        for (java.lang.reflect.Method method
                : layer.getClass().getMethods()) {
            String name = method.getName().toLowerCase();
            if (name.contains("colo") || name.contains("paint")) {
                available.append(' ').append(method);
            }
        }
        return false;
    }

    /** Gives the layer the name and colour shown in the editor. */
    private void applyNameAndColour() {

        String name = nameField.getText().trim();

        if (!name.isEmpty() && !name.equals(layer.getName())) {
            try {
                java.lang.reflect.Method setName;
                try {
                    setName = layer.getClass().getMethod(
                            "setName", String.class);
                } catch (NoSuchMethodException e) {
                    setName = org.pepsoft.worldpainter.layers.Layer.class
                            .getDeclaredMethod("setName", String.class);
                    setName.setAccessible(true);
                }
                setName.invoke(layer, name);
            } catch (ReflectiveOperationException | RuntimeException e) {
            }
        }

        if (colourPicked) {
            if (setColourOf(layer, chosenColour)) {
                colourPicked = false;
            }
        }
    }

    @Override
    public RiverLayersLayer createLayer() {
        return new RiverLayersLayer();
    }

    @Override
    public void setLayer(RiverLayersLayer layer) {
        super.setLayer(layer);
        reset();
    }

    @Override
    public void setContext(LayerEditor.LayerEditorContext context) {
        super.setContext(context);

        reset();
    }

    @Override
    public void reset() {

        int depth = DEFAULT_DEPTH;
        int steepness = DEFAULT_STEEPNESS;
        int bendErosion = DEFAULT_BEND_EROSION;
        int smoothWater = 0;
        java.util.List<MaterialRule> rules = new java.util.ArrayList<>();
        boolean conquest = false;
        boolean cut = false;
        int cutAngle = 20;
        boolean falls = false;
        int fallDepth = 4;
        boolean conquestFall = false;
        boolean banks = false;
        int bankThickness = 2;
        java.util.List<MaterialRule> bankRules = new java.util.ArrayList<>();
        int layersUpTo = 30;
        int verticalFrom = 60;
        boolean vertical = true;

        if (layer != null) {
            nameField.setText(layer.getName());
            chosenColour = colourOf(layer);
            colourPicked = false;
            showColour();
        }

        if (context != null && layer != null) {

            Dimension dimension = context.getDimension();

            ExporterSettings existing =
                    dimension.getLayerSettings(layer);

            if (existing instanceof RiverLayersSettings) {
                RiverLayersSettings settings =
                        (RiverLayersSettings) existing;

                depth = settings.getRiverDepth();
                steepness = settings.getRiverSteepness();
                bendErosion = settings.getBendErosion();
                smoothWater = settings.getSmoothWater();
                rules = settings.getMaterialRules();
                conquest = settings.isConquestLayers();
                banks = settings.isLayeredBanks();
                bankRules = settings.getLayeredBankRules();
                bankThickness = settings.getLayeredBankThickness();
                cut = settings.isCutIntoTerrain();
                cutAngle = settings.getCutAngleDegrees();
                falls = settings.isWaterfalls();
                fallDepth = settings.getWaterfallDepth();
                conquestFall = settings.isConquestWaterfall();
                layersUpTo = settings.getLayersUpToDegrees();
                verticalFrom = settings.getVerticalSlabsFromDegrees();
                vertical = settings.isUseVerticalLayers();
            }
        }

        depthSlider.setValue(depth);
        steepnessSlider.setValue(steepness);
        bendErosionSlider.setValue(bendErosion);
        smoothWaterSlider.setValue(smoothWater);

        ruleModel.clear();
        for (MaterialRule rule : rules) {
            ruleModel.addElement(rule);
        }

        conquestBox.setSelected(conquest);
        cutBox.setSelected(cut);
        cutAngleSpinner.setValue(cutAngle);
        waterfallBox.setSelected(falls);
        waterfallDepthSpinner.setValue(fallDepth);
        conquestFallBox.setSelected(conquestFall);
        fallUpdate.run();
        banksBox.setSelected(banks);
        bankRuleModel.clear();
        for (MaterialRule rule : bankRules) {
            bankRuleModel.addElement(rule);
        }
        if (bankRules.isEmpty()) {
            // With no bank materials listed, this number is how far the
            // layered bank reaches.
            loadingBankRule = true;
            try {
                bankRuleDistanceSpinner.setValue(Math.max(1, Math.min(32,
                        bankThickness)));
            } finally {
                loadingBankRule = false;
            }
        }
        layersUpToSpinner.setValue(layersUpTo);
        verticalFromSpinner.setValue(verticalFrom);
        verticalBox.setSelected(vertical);
    }

    @Override
    public void commit() {

        if (context == null || layer == null) {
            return;
        }

        applyNameAndColour();

        RiverLayersSettings settings = new RiverLayersSettings(layer);

        settings.setRiverDepth(depthSlider.getValue());
        settings.setRiverSteepness(steepnessSlider.getValue());
        settings.setBendErosion(bendErosionSlider.getValue());
        settings.setSmoothWater(smoothWaterSlider.getValue());
        settings.setMaterialRules(rules());
        settings.setConquestLayers(conquestBox.isSelected());
        settings.setCutIntoTerrain(cutBox.isSelected());
        settings.setLayeredBanks(banksBox.isSelected());
        settings.setLayeredBankRules(bankRules());
        try {
            bankRuleDistanceSpinner.commitEdit();
        } catch (java.text.ParseException e) {
            // Keep the last valid number.
        }
        if (bankRules().isEmpty()) {
            settings.setLayeredBankThickness(
                    ((Number) bankRuleDistanceSpinner.getValue()).intValue());
        }
        settings.setCutAngleDegrees(
                ((Number) cutAngleSpinner.getValue()).intValue());
        settings.setWaterfalls(waterfallBox.isSelected());
        settings.setWaterfallDepth(
                ((Number) waterfallDepthSpinner.getValue()).intValue());
        settings.setConquestWaterfall(conquestFallBox.isSelected());
        settings.setLayersUpToDegrees(
                ((Number) layersUpToSpinner.getValue()).intValue());
        settings.setVerticalSlabsFromDegrees(
                ((Number) verticalFromSpinner.getValue()).intValue());
        settings.setUseVerticalLayers(verticalBox.isSelected());

        context.getDimension().setLayerSettings(layer, settings);
    }

    @Override
    public ExporterSettings getSettings() {

        RiverLayersSettings settings = new RiverLayersSettings(layer);

        settings.setRiverDepth(depthSlider.getValue());
        settings.setRiverSteepness(steepnessSlider.getValue());
        settings.setBendErosion(bendErosionSlider.getValue());
        settings.setSmoothWater(smoothWaterSlider.getValue());
        settings.setMaterialRules(rules());
        settings.setConquestLayers(conquestBox.isSelected());
        settings.setCutIntoTerrain(cutBox.isSelected());
        settings.setLayeredBanks(banksBox.isSelected());
        settings.setLayeredBankRules(bankRules());
        try {
            bankRuleDistanceSpinner.commitEdit();
        } catch (java.text.ParseException e) {
            // Keep the last valid number.
        }
        if (bankRules().isEmpty()) {
            settings.setLayeredBankThickness(
                    ((Number) bankRuleDistanceSpinner.getValue()).intValue());
        }
        settings.setCutAngleDegrees(
                ((Number) cutAngleSpinner.getValue()).intValue());
        settings.setWaterfalls(waterfallBox.isSelected());
        settings.setWaterfallDepth(
                ((Number) waterfallDepthSpinner.getValue()).intValue());
        settings.setConquestWaterfall(conquestFallBox.isSelected());
        settings.setLayersUpToDegrees(
                ((Number) layersUpToSpinner.getValue()).intValue());
        settings.setVerticalSlabsFromDegrees(
                ((Number) verticalFromSpinner.getValue()).intValue());
        settings.setUseVerticalLayers(verticalBox.isSelected());

        return settings;
    }

    @Override
    public boolean isCommitAvailable() {
        return true;
    }
}
