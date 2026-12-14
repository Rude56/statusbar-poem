package io.github.rude56.poemstatus;

import org.junit.Test;
import static org.junit.Assert.*;

public class CarrierIdentityTest {
    @Test public void recognizesAospAndVerifiedNativeResourceWithoutModelChecks() {
        assertTrue(CarrierIdentity.nativeText("com.android.keyguard.CarrierText", ""));
        assertTrue(CarrierIdentity.nativeText("android.widget.TextView", "keyguard_carrier_text"));
        assertTrue(CarrierIdentity.nativeText("android.widget.TextView", "carrier_text"));
    }

    @Test public void virtualResourceIdentityRequiresExactSystemUiNamespace() {
        assertTrue(CarrierIdentity.resourceId("com.android.systemui:id/carrier_text"));
        assertTrue(CarrierIdentity.resourceId("com.android.systemui:id/keyguard_carrier_text"));
        assertFalse(CarrierIdentity.resourceId(null));
        assertFalse(CarrierIdentity.resourceId("carrier_text"));
        assertFalse(CarrierIdentity.resourceId("com.vendor:id/carrier_text"));
        assertFalse(CarrierIdentity.resourceId("com.android.systemui:id/carrier_text_background"));
    }

    @Test public void rejectsContainersShadeLabelsAndFuzzyMatches() {
        assertFalse(CarrierIdentity.nativeText("com.vendor.CarrierTextContainer", "keyguard_header"));
        assertFalse(CarrierIdentity.nativeText("android.widget.TextView", "shade_carrier_group"));
        assertFalse(CarrierIdentity.nativeText("android.widget.TextView", "carrier_text_background"));
        assertFalse(CarrierIdentity.nativeText("android.widget.TextView", "emergency_call"));
    }
}
