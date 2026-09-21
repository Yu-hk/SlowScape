package com.slowscape.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 提交给供应商前的最低限度硬拦截。统一全角/大小写并移除分隔符，避免用空格、标点或零宽字符绕过。
 * 面向公网时仍应在这一层前后接入专业内容安全服务。
 */
@Service
public class PromptSafetyService {
    private static final Set<String> DEFAULT_BLOCKED = Set.of(
            "暴力", "血腥", "色情", "裸体", "裸露", "虐杀", "肢解", "porn"
    );
    private final Set<String> blockedTerms = new LinkedHashSet<>();

    public PromptSafetyService(@Value("${slowscape.safety.blocked-terms:}") String extraTerms) {
        DEFAULT_BLOCKED.stream().map(PromptSafetyService::normalize).forEach(blockedTerms::add);
        Arrays.stream(extraTerms.split(","))
                .map(String::trim).filter(term -> !term.isEmpty())
                .map(PromptSafetyService::normalize).forEach(blockedTerms::add);
    }

    public boolean isBlocked(String prompt) {
        String normalized = normalize(prompt);
        return !normalized.isEmpty() && blockedTerms.stream().anyMatch(normalized::contains);
    }

    static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Z}\\p{P}\\p{S}\\p{C}_]+", "");
    }
}
