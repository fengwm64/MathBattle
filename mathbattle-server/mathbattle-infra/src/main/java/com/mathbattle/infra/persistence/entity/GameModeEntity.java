package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("game_mode")
public class GameModeEntity {
    @TableId
    private Integer id;
    private String modeName;
    private String description;
    private Integer difficulty;
    private String allowedFormatsJson;
    private String requiredCapabilitiesJson;
    private String recipeCode;
    private String recipeParamsJson;
    private Integer minHumanMs;
    private Integer questionCount;
    private Boolean enabled;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getModeName() { return modeName; }
    public void setModeName(String modeName) { this.modeName = modeName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getDifficulty() { return difficulty; }
    public void setDifficulty(Integer difficulty) { this.difficulty = difficulty; }
    public String getAllowedFormatsJson() { return allowedFormatsJson; }
    public void setAllowedFormatsJson(String allowedFormatsJson) { this.allowedFormatsJson = allowedFormatsJson; }
    public String getRequiredCapabilitiesJson() { return requiredCapabilitiesJson; }
    public void setRequiredCapabilitiesJson(String requiredCapabilitiesJson) { this.requiredCapabilitiesJson = requiredCapabilitiesJson; }
    public String getRecipeCode() { return recipeCode; }
    public void setRecipeCode(String recipeCode) { this.recipeCode = recipeCode; }
    public String getRecipeParamsJson() { return recipeParamsJson; }
    public void setRecipeParamsJson(String recipeParamsJson) { this.recipeParamsJson = recipeParamsJson; }
    public Integer getMinHumanMs() { return minHumanMs; }
    public void setMinHumanMs(Integer minHumanMs) { this.minHumanMs = minHumanMs; }
    public Integer getQuestionCount() { return questionCount; }
    public void setQuestionCount(Integer questionCount) { this.questionCount = questionCount; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
}
