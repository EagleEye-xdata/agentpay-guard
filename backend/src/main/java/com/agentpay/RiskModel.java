package com.agentpay;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A small explainable risk model. It is deliberately a one-way control: it can turn
 * an otherwise allowed payment into a user review, but it can never override a rule.
 */
@Component
public class RiskModel {
    private static final String[] REASONS = {
            "amount is much higher than usual", "first payment to this shop",
            "many payments in the last 10 minutes", "late-night payment"};

    private final double[] mean;
    private final double[] scale;
    private final double[] weights;
    private final double bias;
    private final double askAt;

    public RiskModel() throws IOException {
        try (InputStream in = new ClassPathResource("risk-model.json").getInputStream()) {
            JsonNode json = JsonMapper.shared().readTree(in);
            mean = numbers(json.get("mean"));
            scale = numbers(json.get("scale"));
            weights = numbers(json.get("weights"));
            bias = json.get("bias").asDouble();
            askAt = json.get("askAt").asDouble();
        }
        if (mean.length != 4 || scale.length != 4 || weights.length != 4) {
            throw new IllegalStateException("risk-model.json must contain four feature coefficients");
        }
    }

    public Risk score(double amountRupees, double usualRupees, boolean newShop,
                      long paymentsLast10Minutes, int hour) {
        double safeAmount = Math.max(amountRupees, 0.01);
        double safeUsual = Math.max(usualRupees, 0.01);
        double ratio = Math.min(Math.max(Math.log(safeAmount / safeUsual), -3), 4);
        double[] features = {
                ratio,
                newShop ? 1 : 0,
                Math.log1p(Math.max(0, paymentsLast10Minutes)),
                hour < 5 ? 1 : 0};

        double sum = bias;
        List<String> reasons = new ArrayList<>();
        for (int i = 0; i < features.length; i++) {
            double points = weights[i] * (features[i] - mean[i]) / scale[i];
            sum += points;
            if (points > 0.5) reasons.add(REASONS[i]);
        }
        double risk = 1 / (1 + Math.exp(-sum));
        return new Risk(risk, risk >= askAt,
                reasons.isEmpty() ? "unusual combination" : String.join(", ", reasons));
    }

    private static double[] numbers(JsonNode array) {
        double[] out = new double[array.size()];
        for (int i = 0; i < out.length; i++) out[i] = array.get(i).asDouble();
        return out;
    }

    public record Risk(double score, boolean askUser, String reasons) {
    }
}
