package io.github.rude56.poemstatus;

import java.util.List;

/** Latest icon inventory reported by the live SystemUI process. A partial scan is explicit. */
public record IconInventoryReport(List<String> keys, boolean complete, int visitedViews,
                                  String truncationReason) {
    public IconInventoryReport {
        keys = keys == null ? List.of() : List.copyOf(keys);
        visitedViews = Math.max(0, visitedViews);
        truncationReason = truncationReason == null ? "" : truncationReason;
        if (complete) truncationReason = "";
    }
}
