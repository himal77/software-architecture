package com.tradewind.ch14;

import com.tradewind.ch14.ThreatModel.Stride;
import com.tradewind.ch14.ThreatModel.Threat;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThreatModelTest {
    final ThreatModel model = ThreatModel.tradewind();

    @Test
    void everyThreatPointsAtARealTestMethod() throws Exception {
        for (Threat t : model.threats()) {
            String[] ref = t.provingTest().split("#");
            Class<?> c = Class.forName("com.tradewind.ch14." + ref[0]);
            // Reflection, not string matching: renaming a test without updating the model must fail the build.
            assertThat(c.getDeclaredMethod(ref[1]).isAnnotationPresent(org.junit.jupiter.api.Test.class))
                    .as("%s must be a @Test", t.provingTest()).isTrue();
        }
    }

    @Test
    void threatWithoutMitigationOrTestCannotBeRecorded() {
        assertThatThrownBy(() -> new Threat("Api", Stride.SPOOFING, "x", " ", "A#b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Threat("Api", Stride.SPOOFING, "x", "y", "no-test")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void coversSeveralComponentsAndReportsStrideGaps() {
        assertThat(model.components()).contains("Auth API", "Order API", "Audit Store", "Key Management");
        // The gap report is the output a threat-modelling session acts on.
        assertThat(model.uncovered("Audit Store")).contains(Stride.SPOOFING, Stride.DENIAL_OF_SERVICE)
                .doesNotContain(Stride.REPUDIATION, Stride.TAMPERING);
        assertThat(model.uncovered("Auth API")).containsExactlyInAnyOrder(Stride.REPUDIATION, Stride.ELEVATION_OF_PRIVILEGE);
    }
}
