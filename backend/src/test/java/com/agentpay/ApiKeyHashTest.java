package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApiKeyHashTest {
    @Test
    void producesStableLowercaseSha256Hash() {
        assertThat(ApiKeyHash.sha256("demo-test-agent-key"))
                .isEqualTo("880bf4dc4c8d1d7ee83df026826ab78502f9a79542b06f15e6e82051a417cd9f");
    }
}
