package org.riverlayers.editors;

import org.riverlayers.BankLayersLayer;
import org.riverlayers.BankLayersSettings;
import org.riverlayers.MaterialRule;
import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.MixedMaterial;
import org.pepsoft.worldpainter.Platform;
import org.pepsoft.worldpainter.layers.AbstractLayerEditor;
import org.pepsoft.worldpainter.layers.LayerEditor;
import org.pepsoft.worldpainter.layers.exporters.ExporterSettings;

import javax.swing.*;
import java.awt.*;

/**
 * The settings of a "Bank layers" layer: the bank materials, how far out
 * they reach and the slope gradient. The river layer the bank layer is
 * painted next to builds the banks from these.
 */
public class BankLayersLayerEditor extends AbstractLayerEditor<BankLayersLayer> {

    // The layer's own name and colour.
    private final JTextField nameField = new JTextField(20);
    private final JButton colourButton = new JButton("Colour...");
    private Color chosenColour = new Color(232, 163, 61);
    // Only change the layer's colour if one was picked here.
    private boolean colourPicked = false;

    private RiverLayersLayerEditor.MaterialPicker bankRulePicker;
    private final DefaultListModel<MaterialRule> bankRuleModel =
            new DefaultListModel<>();
    private final JList<MaterialRule> bankRuleList =
            new JList<>(bankRuleModel);
    private final JSpinner bankRuleDistanceSpinner =
            new JSpinner(new SpinnerNumberModel(2, 1, 32, 1));
    private boolean loadingBankRule;
    private final JCheckBox gradientBox =
            new JCheckBox("Slope gradient to the terrain");

    public BankLayersLayerEditor(Platform platform) {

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

        gradientBox.setToolTipText("Instead of one flat shelf of layers, "
                + "the top of the bank climbs in a smooth slope of layers "
                + "from the water's layers beside the river to the "
                + "terrain's own height at the outer edge of the bank, so "
                + "the bank meets the ground there. The reach is the "
                + "furthest material below.");

        JPanel north = new JPanel(new BorderLayout(5, 5));
        north.add(header, BorderLayout.NORTH);
        north.add(gradientBox, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);
        add(buildBankMaterials(platform), BorderLayout.CENTER);

        showColour();
    }

    /** The bank material and the list of extra ones by distance from the water. */
    private JPanel buildBankMaterials(Platform platform) {

        bankRulePicker = new RiverLayersLayerEditor.MaterialPicker(platform);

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
                spinnerValue(bankRuleDistanceSpinner));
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
    private static Color colourOf(BankLayersLayer layer) {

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
    private static boolean setColourOf(BankLayersLayer layer, Color colour) {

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
    public BankLayersLayer createLayer() {
        return new BankLayersLayer();
    }

    @Override
    public void setLayer(BankLayersLayer layer) {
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

        int thickness = 2;
        boolean gradient = false;
        java.util.List<MaterialRule> rules = new java.util.ArrayList<>();

        if (layer != null) {
            nameField.setText(layer.getName());
            chosenColour = colourOf(layer);
            colourPicked = false;
            showColour();
        }

        if (context != null && layer != null) {

            Dimension dimension = context.getDimension();
            ExporterSettings existing = dimension.getLayerSettings(layer);

            if (existing instanceof BankLayersSettings) {
                BankLayersSettings settings = (BankLayersSettings) existing;
                thickness = settings.getThickness();
                gradient = settings.isSlopeGradient();
                rules = settings.getRules();
            }
        }

        gradientBox.setSelected(gradient);
        bankRuleModel.clear();
        for (MaterialRule rule : rules) {
            bankRuleModel.addElement(rule);
        }
        if (rules.isEmpty()) {
            // With no bank materials listed, this number is how far the
            // bank reaches.
            loadingBankRule = true;
            try {
                bankRuleDistanceSpinner.setValue(Math.max(1,
                        Math.min(32, thickness)));
            } finally {
                loadingBankRule = false;
            }
        }
    }

    @Override
    public void commit() {

        if (context == null || layer == null) {
            return;
        }

        applyNameAndColour();
        context.getDimension().setLayerSettings(layer, getSettings());
    }

    @Override
    public ExporterSettings getSettings() {

        BankLayersSettings settings = new BankLayersSettings(layer);

        settings.setSlopeGradient(gradientBox.isSelected());
        settings.setRules(bankRules());
        try {
            bankRuleDistanceSpinner.commitEdit();
        } catch (java.text.ParseException e) {
            // Keep the last valid number.
        }
        if (bankRules().isEmpty()) {
            settings.setThickness(
                    spinnerValue(bankRuleDistanceSpinner));
        }

        return settings;
    }

    @Override
    public boolean isCommitAvailable() {
        return true;
    }

    /** The title WorldPainter's layer dialog shows while this editor is in it. */
    private static final String DIALOG_TITLE = "Bank layer settings";

    /**
     * WorldPainter titles every layer's dialog "Edit Layer Settings"; once
     * this editor is in its dialog, the dialog takes this layer's own title.
     */
    @Override
    public void addNotify() {
        super.addNotify();
        javax.swing.SwingUtilities.invokeLater(() -> {
            java.awt.Window window =
                    javax.swing.SwingUtilities.getWindowAncestor(this);
            if (window instanceof java.awt.Dialog) {
                ((java.awt.Dialog) window).setTitle(DIALOG_TITLE);
            } else if (window instanceof java.awt.Frame) {
                ((java.awt.Frame) window).setTitle(DIALOG_TITLE);
            }
        });
    }

    /**
     * A spinner's value, including a number typed into it but not yet
     * confirmed: a spinner only takes typed text once it loses focus, so
     * pressing OK straight after typing would otherwise keep the old value.
     */
    private static int spinnerValue(JSpinner spinner) {
        try {
            spinner.commitEdit();
        } catch (java.text.ParseException e) {
            // Not a number: keep the last good value.
        }
        return ((Number) spinner.getValue()).intValue();
    }
}
