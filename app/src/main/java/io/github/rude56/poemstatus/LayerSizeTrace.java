package io.github.rude56.poemstatus;

import android.graphics.Matrix;
import android.view.View;

import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Scoped to a manual recording. View transforms exclude final compositor/display scaling. */
final class LayerSizeTrace {
    private final Consumer<String> output;
    private final WeakHashMap<Object, Integer> layerNumbers = new WeakHashMap<>();
    private int nextId, lastId, lastText, lastX, lastY;
    private Matrix matrix;
    private final float[] axes = new float[4];

    LayerSizeTrace(Consumer<String> output) { this.output = output; }

    void sample(View view, float textPx) {
        if (!view.isAttachedToWindow()) return;
        try {
            if (matrix == null) matrix = new Matrix();
            matrix.reset();
            view.transformMatrixToGlobal(matrix);
            // Transform unit vectors rather than comparing bounding boxes: translation
            // and rotation alone must never be reported as magnification.
            axes[0] = axes[3] = 1f;
            axes[1] = axes[2] = 0f;
            matrix.mapVectors(axes);
        } catch (RuntimeException unavailable) {
            record(view, textPx, Float.NaN, 0f, 0f, Float.NaN);
            return;
        }
        record(view, textPx, axes[0], axes[1], axes[2], axes[3]);
    }

    void record(Object layer, float textPx, float xx, float xy, float yx, float yy) {
        Integer id = layerNumbers.get(layer);
        if (id == null) {
            id = ++nextId;
            layerNumbers.put(layer, id);
        }
        int text = quantize(textPx, 100);
        int x = quantize(Math.hypot(xx, xy), 1000);
        int y = quantize(Math.hypot(yx, yy), 1000);
        if (lastId == id && lastText == text && lastX == x && lastY == y) return;
        lastId = id;
        lastText = text;
        lastX = x;
        lastY = y;
        output.accept("LAYER id=" + id + " textPx=" + value(text, 100)
                + " viewScaleX=" + value(x, 1000) + " viewScaleY=" + value(y, 1000));
    }

    private static int quantize(double value, int units) {
        return Double.isFinite(value) && value >= 0 && value <= Integer.MAX_VALUE / units
                ? (int) Math.round(value * units) : -1;
    }

    private static String value(int rounded, int units) {
        return rounded < 0 ? "unknown" : Float.toString((float) rounded / units);
    }
}
