package com.slowscape.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PromptSafetyServiceTest {
    private final PromptSafetyService safety = new PromptSafetyService("自定义禁词");

    @Test
    void normalizesWhitespacePunctuationFullWidthAndCase() {
        assertThat(safety.isBlocked("血  腥场景")).isTrue();
        assertThat(safety.isBlocked("ＰＯＲＮ 内容")).isTrue();
        assertThat(safety.isBlocked("裸-露画面")).isTrue();
        assertThat(safety.isBlocked("自定义 禁词")).isTrue();
    }

    @Test
    void allowsOrdinaryLandscapePrompts() {
        assertThat(safety.isBlocked("雨后森林，水珠从叶尖落下")).isFalse();
    }
}
