package com.redhope.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Plain text only: Thymeleaf th:text escapes it; no user-authored HTML is accepted. */
public class PublicContentForm {
    @NotBlank @Size(max=100) private String slug;
    @NotBlank private String contentType;
    @NotBlank @Size(max=200) private String titleEn;
    @NotBlank @Size(max=200) private String titleMy;
    @NotBlank @Size(max=500) private String summaryEn;
    @NotBlank @Size(max=500) private String summaryMy;
    @NotBlank @Size(max=12000) private String bodyEn;
    @NotBlank @Size(max=12000) private String bodyMy;
    @Size(max=200) private String sourceName;
    @Size(max=1000) private String sourceUrl;
    private boolean published;
    private Integer displayOrder=100;
    public String getSlug(){return slug;} public void setSlug(String v){slug=v;}
    public String getContentType(){return contentType;} public void setContentType(String v){contentType=v;}
    public String getTitleEn(){return titleEn;} public void setTitleEn(String v){titleEn=v;}
    public String getTitleMy(){return titleMy;} public void setTitleMy(String v){titleMy=v;}
    public String getSummaryEn(){return summaryEn;} public void setSummaryEn(String v){summaryEn=v;}
    public String getSummaryMy(){return summaryMy;} public void setSummaryMy(String v){summaryMy=v;}
    public String getBodyEn(){return bodyEn;} public void setBodyEn(String v){bodyEn=v;}
    public String getBodyMy(){return bodyMy;} public void setBodyMy(String v){bodyMy=v;}
    public String getSourceName(){return sourceName;} public void setSourceName(String v){sourceName=v;}
    public String getSourceUrl(){return sourceUrl;} public void setSourceUrl(String v){sourceUrl=v;}
    public boolean isPublished(){return published;} public void setPublished(boolean v){published=v;}
    public Integer getDisplayOrder(){return displayOrder;} public void setDisplayOrder(Integer v){displayOrder=v;}
}
