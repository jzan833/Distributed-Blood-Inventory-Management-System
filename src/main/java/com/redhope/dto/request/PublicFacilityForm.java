package com.redhope.dto.request;

import jakarta.validation.constraints.*;
import org.springframework.format.annotation.NumberFormat;

/** Super-admin verified public-directory input; it never binds hospital status or stock. */
public class PublicFacilityForm {
    @NotBlank @Size(max=255) private String name;
    @Size(max=100) private String city;
    @NotBlank @Size(max=100) private String region;
    @NotBlank @Size(max=100) private String township;
    @NotBlank @Size(max=500) private String address;
    @NotBlank @Pattern(regexp="[+0-9() .-]{3,30}") private String phone;
    @DecimalMin("-90.0") @DecimalMax("90.0") @Digits(integer=2,fraction=6) private java.math.BigDecimal latitude;
    @DecimalMin("-180.0") @DecimalMax("180.0") @Digits(integer=3,fraction=6) private java.math.BigDecimal longitude;
    @NotBlank private String verificationMethod="OFFICIAL_SOURCE";
    @Size(max=200) private String sourceName;
    @Size(max=1000) private String sourceUrl;
    @NotBlank @Size(max=500) private String verificationNote;
    private boolean partner;
    private Long partnerHospitalId;
    @Size(max=500) private String partnerConfirmationNote;
    private boolean archived;
    public String getName(){return name;} public void setName(String v){name=v;}
    public String getCity(){return city;} public void setCity(String v){city=v;}
    public String getRegion(){return region;} public void setRegion(String v){region=v;}
    public String getTownship(){return township;} public void setTownship(String v){township=v;}
    public String getAddress(){return address;} public void setAddress(String v){address=v;}
    public String getPhone(){return phone;} public void setPhone(String v){phone=v;}
    public java.math.BigDecimal getLatitude(){return latitude;} public void setLatitude(java.math.BigDecimal v){latitude=v;}
    public java.math.BigDecimal getLongitude(){return longitude;} public void setLongitude(java.math.BigDecimal v){longitude=v;}
    public String getVerificationMethod(){return verificationMethod;} public void setVerificationMethod(String v){verificationMethod=v;}
    public String getSourceName(){return sourceName;} public void setSourceName(String v){sourceName=v;}
    public String getSourceUrl(){return sourceUrl;} public void setSourceUrl(String v){sourceUrl=v;}
    public String getVerificationNote(){return verificationNote;} public void setVerificationNote(String v){verificationNote=v;}
    public boolean isPartner(){return partner;} public void setPartner(boolean v){partner=v;}
    public Long getPartnerHospitalId(){return partnerHospitalId;} public void setPartnerHospitalId(Long v){partnerHospitalId=v;}
    public String getPartnerConfirmationNote(){return partnerConfirmationNote;} public void setPartnerConfirmationNote(String v){partnerConfirmationNote=v;}
    public boolean isArchived(){return archived;} public void setArchived(boolean v){archived=v;}
}
