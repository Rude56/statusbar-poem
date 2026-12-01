package io.github.rude56.poemstatus;

import org.junit.Test;
import static org.junit.Assert.*;

public class PillProbeTest {
    @Test public void flymeDescribeMatchesExpectedLine() {
        PillProbe.Result r = new PillProbe.Result("flyme",
                "com.android.systemui.statusbar.policy.WiredChargingRippleController", 2009, false);
        assertEquals("PILL-PROBE known=flyme pillClass="
                        + "com.android.systemui.statusbar.policy.WiredChargingRippleController"
                        + " windowType=2009 region=no",
                r.describe());
    }
    @Test public void unknownFamilyHasNoWindowType() {
        PillProbe.Result r = new PillProbe.Result("unknown", null, 0, false);
        assertEquals("PILL-PROBE known=unknown pillClass=none windowType=statusbar region=no",
                r.describe());
    }
}
