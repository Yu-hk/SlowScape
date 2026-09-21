package com.slowscape.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.List;

/** 生成请求的明确契约；供应商参数只允许服务端支持的值。 */
public class GenerateRequest {
    @NotBlank(message = "景色描述不能为空")
    @Size(max = 200, message = "景色描述过长（最多 200 字）")
    private String prompt;

    @Min(value = 5, message = "时长最少 5 秒")
    @Max(value = 15, message = "时长最多 15 秒")
    private int duration = 10;

    @Pattern(regexp = "480p|720p|1080p", message = "不支持的分辨率")
    private String resolution = "720p";

    @JsonProperty("quality_tier")
    @Pattern(regexp = "draft|standard|premium", message = "不支持的品质档")
    private String qualityTier = "standard";

    @JsonProperty("aspect_ratio")
    @Pattern(regexp = "16:9|9:16|1:1", message = "不支持的画面比例")
    private String aspectRatio = "16:9";

    @Size(max = 2, message = "参考图最多 2 张")
    private List<@NotBlank String> references = new ArrayList<>();

    public String getPrompt() { return prompt; }
    public void setPrompt(String value) { this.prompt = value; }
    public int getDuration() { return duration; }
    public void setDuration(int value) { this.duration = value; }
    public String getResolution() { return resolution; }
    public void setResolution(String value) { this.resolution = value; }
    public String getQualityTier() { return qualityTier; }
    public void setQualityTier(String value) { this.qualityTier = value; }
    public String getAspectRatio() { return aspectRatio; }
    public void setAspectRatio(String value) { this.aspectRatio = value; }
    public List<String> getReferences() { return references == null ? List.of() : references; }
    public void setReferences(List<String> value) { this.references = value; }
}
