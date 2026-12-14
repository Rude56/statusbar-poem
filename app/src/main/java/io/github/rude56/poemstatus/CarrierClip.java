package io.github.rude56.poemstatus;

/** Shared by both carrier renderers. Discovery and selection stay type-specific. */
interface CarrierClip {
    /** Deselect text when the current clip band is retired. */
    void clear();

    /** Also release discovery caches when the scanned host is retired. */
    void reset();

    void invalidateSelected();
}
