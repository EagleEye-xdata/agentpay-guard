package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RiskModelTest {
    private final RiskModel model = new RiskModel();

    RiskModelTest() throws Exception {
    }

    @Test
    void ordinaryPaymentIsLowRisk() {
        RiskModel.Risk risk = model.score(450, 450, false, 0, 14);
        assertThat(risk.askUser()).isFalse();
        assertThat(risk.score()).isLessThan(0.0558);
    }

    @Test
    void unusualPaymentProducesExplainableReviewReasons() {
        RiskModel.Risk risk = model.score(450, 450, true, 10, 2);
        assertThat(risk.askUser()).isTrue();
        assertThat(risk.reasons()).contains("first payment to this shop")
                .contains("many payments in the last 10 minutes")
                .contains("late-night payment");
    }
}
