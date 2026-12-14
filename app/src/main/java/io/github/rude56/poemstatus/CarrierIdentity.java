package io.github.rude56.poemstatus;

/** Explicit semantic identities; displayed strings and fuzzy class-name matches are never evidence. */
final class CarrierIdentity {
    private CarrierIdentity() {}

    static boolean resourceId(String id) {
        return "com.android.systemui:id/carrier_text".equals(id)
                || "com.android.systemui:id/keyguard_carrier_text".equals(id);
    }

    static boolean nativeText(String className, String resource) {
        return "com.android.keyguard.CarrierText".equals(className)
                || "carrier_text".equals(resource)
                || "keyguard_carrier_text".equals(resource);
    }
}
