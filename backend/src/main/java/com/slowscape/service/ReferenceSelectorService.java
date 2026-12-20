package com.slowscape.service;

import com.slowscape.model.VideoAsset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * r2v 参考图自动挑选服务 — 在生成 r2v 视频前，从素材库自动挑选
 * 与起始图/描述互补的参考图，让画面在两张图之间自然过渡。
 *
 * 策略（按可用性逐级降级）：
 * 1. 用户已提供 >=2 张 → 尊重用户选择，原样返回。
 * 2. 用户 1 张（起始图）+ prompt → 用 prompt 文本做向量相似度搜索，从库中选互补的过渡景。
 * 3. 用户 0 张 → 自动挑起始图 + 互补过渡景（均来自素材库）。
 * 4. 向量服务不可用 → 退化为按场景标签互补 / 随机不同景。
 */
@Service
public class ReferenceSelectorService {
    private static final Logger log = LoggerFactory.getLogger(ReferenceSelectorService.class);

    private final LibraryService library;
    private final EmbeddingService embedding;
    private final ConfigService config;

    public ReferenceSelectorService(LibraryService library, EmbeddingService embedding, ConfigService config) {
        this.library = library;
        this.embedding = embedding;
        this.config = config;
    }

    public boolean isEnabled() {
        return "true".equalsIgnoreCase(config.get("feature.r2v.auto-select", "true"));
    }

    /** 主入口：返回最终用于 r2v 提交的参考图列表（poster URL）。 */
    public List<String> selectForR2V(String prompt, List<String> userRefs) {
        if (!isEnabled()) return clean(userRefs);

        List<String> refs = clean(userRefs);
        if (refs.size() >= 2) {
            log.info("[RefSelect] 用户已提供 {} 张参考图，尊重原选择", refs.size());
            return refs;
        }

        if (refs.size() == 1) {
            String end = pickComplementary(refs.get(0), prompt);
            if (end != null && !end.equals(refs.get(0))) {
                List<String> enriched = new ArrayList<>(refs);
                enriched.add(end);
                log.info("[RefSelect] 自动补全过渡参考图: start={}, end={}", refs.get(0), end);
                return enriched;
            }
            return refs; // 没挑到，退化为单图（i2v 行为）
        }

        // 0 张：从库挑起止
        String start = pickStart(prompt);
        if (start == null) return List.of();
        List<String> chosen = new ArrayList<>();
        chosen.add(start);
        String end = pickComplementary(start, prompt);
        if (end != null && !end.equals(start)) chosen.add(end);
        log.info("[RefSelect] 自动挑选起止参考图: start={}, end={}", start, end);
        return chosen;
    }

    /** 给前端预览用：返回 AI 将使用的起止参考图 + 理由 + 建议 prompt。 */
    public Map<String, Object> preview(String prompt) {
        List<String> chosen = selectForR2V(prompt, List.of());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("start", chosen.isEmpty() ? null : chosen.get(0));
        r.put("end", chosen.size() > 1 ? chosen.get(1) : null);
        r.put("references", chosen);
        r.put("strategy", embedding.isConfigured() ? "semantic-with-local-fallback" : "local-scene-match");
        r.put("reason", chosen.size() > 1
                ? "基于素材库挑选起始景与互补过渡景，让画面在参考图之间自然演变"
                : "素材库暂无足够素材，将使用单图生成");
        r.put("suggested_prompt", buildR2VPrompt(prompt));
        return r;
    }

    private String pickStart(String prompt) {
        List<VideoAsset> items = library.allItems();
        if (items.isEmpty()) return null;
        if (embedding.isConfigured() && prompt != null && !prompt.isBlank()) {
            String p = embedding.searchByText(prompt, null);
            if (p != null) return p;
        }
        return items.stream().sorted(Comparator.<VideoAsset>comparingInt(a -> localScore(a,prompt)).reversed()
                .thenComparing(VideoAsset::getPoster)).findFirst().map(VideoAsset::getPoster).orElse(null);
    }

    private String pickComplementary(String startPoster, String prompt) {
        VideoAsset startAsset = library.getByPoster(startPoster);
        String startVideoId = startAsset != null ? startAsset.getVideo_id() : null;

        String concept;
        if (prompt != null && !prompt.isBlank()) {
            concept = prompt;
        } else if (startAsset != null && startAsset.getKey_elements() != null && !startAsset.getKey_elements().isEmpty()) {
            concept = "从" + String.join("、", startAsset.getKey_elements()) + "缓缓过渡到另一季节的同一类风景";
        } else {
            concept = "舒缓自然风景";
        }

        if (embedding.isConfigured()) {
            String match = embedding.searchByText(concept, startVideoId);
            if (match != null && !match.equals(startPoster)) return match;
        }

        // Stay within the requested scene where possible; deterministic ties make previews repeatable.
        return library.allItems().stream().filter(a -> !a.getPoster().equals(startPoster))
                .sorted(Comparator.<VideoAsset>comparingInt(a -> localScore(a,concept)
                        + (startAsset != null && sharesScene(a,startAsset) ? 5 : 0)).reversed()
                        .thenComparing(VideoAsset::getPoster))
                .findFirst().map(VideoAsset::getPoster).orElse(null);
    }

    private static boolean sharesScene(VideoAsset a,VideoAsset b) {
        return a.getScene_tags()!=null && b.getScene_tags()!=null
                && a.getScene_tags().stream().anyMatch(b.getScene_tags()::contains);
    }
    static int localScore(VideoAsset a,String prompt) {
        String text=java.text.Normalizer.normalize(prompt==null?"":prompt,java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Map<String,List<String>> scenes=Map.of(
            "rainy_forest",List.of("雨","林","森","苔","竹","forest","rain"),
            "dusk_coast",List.of("海","岸","浪","滩","coast","sea","ocean"),
            "snowy_pine",List.of("雪","松","霜","snow","pine"),
            "misty_wheat",List.of("麦","田","草","原","wheat","field"));
        int score=0;
        for(var entry:scenes.entrySet()) if(a.getScene_tags()!=null && a.getScene_tags().contains(entry.getKey()))
            for(String term:entry.getValue()) if(text.contains(term)) score+=10;
        if(a.getKey_elements()!=null) for(String element:a.getKey_elements()) if(text.contains(element.toLowerCase(Locale.ROOT))) score+=3;
        return score;
    }

    /** 构造 r2v 专用过渡 prompt（供 preview 与 provider 共用语义）。 */
    public String buildR2VPrompt(String raw) {
        String empty = config.get("prompt.happyhorse.empty", "舒缓宁静的风景，缓慢推移");
        String suffix = config.get("prompt.happyhorse.suffix", "，舒缓宁静、缓慢流动、自然过渡、电影感");
        String r2vSuffix = config.get("prompt.happyhorse.r2v.suffix", "，画面在参考图之间缓缓自然过渡、同一景有机生长");
        String base = (raw == null || raw.isBlank()) ? empty : raw.trim();
        return (base + r2vSuffix).substring(0, Math.min(200,(base + r2vSuffix).length()));
    }

    private static List<String> clean(List<String> refs) {
        if (refs == null) return new ArrayList<>();
        return refs.stream().filter(Objects::nonNull).filter(r -> !r.isBlank()).collect(Collectors.toList());
    }
}
