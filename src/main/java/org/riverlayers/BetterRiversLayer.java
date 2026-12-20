package org.riverlayers;

import java.io.Serial;

/**
 * The river layer that is offered when adding a new layer, so it is listed
 * as "Better Rivers". Worlds saved earlier keep using RiverLayersLayer, which
 * does the same job, so they still open.
 */
public class BetterRiversLayer extends RiverLayersLayer {

    public BetterRiversLayer() {
        super();
    }

    @Serial
    private static final long serialVersionUID = 1L;
}
