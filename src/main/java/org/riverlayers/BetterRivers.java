package org.riverlayers;

import java.io.Serial;

/**
 * The river layer that is offered when adding a new layer. WorldPainter
 * labels the menu entry from this class's name. It does the same job as
 * RiverLayersLayer, which stays so worlds saved earlier still open.
 */
public class BetterRivers extends RiverLayersLayer {

    public BetterRivers() {
        super();
    }

    @Serial
    private static final long serialVersionUID = 1L;
}
