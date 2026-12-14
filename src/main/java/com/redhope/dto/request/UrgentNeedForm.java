package com.redhope.dto.request;

import com.redhope.enums.BloodType;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

/** Only draft input is bindable; lifecycle, ownership and recipient data are server controlled. */
public class UrgentNeedForm {
    private BloodType bloodType;
    private Integer quantity;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) private LocalDate neededDate;
    private String message;
    private String scope = "REGION";
    private Integer validityHours = 24;
    public BloodType getBloodType() { return bloodType; }
    public void setBloodType(BloodType value) { bloodType=value; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer value) { quantity=value; }
    public LocalDate getNeededDate() { return neededDate; }
    public void setNeededDate(LocalDate value) { neededDate=value; }
    public String getMessage() { return message; }
    public void setMessage(String value) { message=value; }
    public String getScope() { return scope; }
    public void setScope(String value) { scope=value; }
    public Integer getValidityHours() { return validityHours; }
    public void setValidityHours(Integer value) { validityHours=value; }
}
