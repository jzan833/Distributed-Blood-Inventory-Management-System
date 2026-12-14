package com.redhope;

import com.redhope.dto.request.BloodRequestDTO;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RequestDepartmentValidationTest {
    @Test void departmentFieldsAreIndependentAndOptionalButValidateSuppliedValues() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var dto = new BloodRequestDTO();
            assertTrue(validator.validateProperty(dto,"departmentOrOrganizationName").isEmpty());
            assertTrue(validator.validateProperty(dto,"departmentContactPhone").isEmpty());
            dto.setDepartmentOrOrganizationName("Ward A");
            assertTrue(validator.validateProperty(dto,"departmentOrOrganizationName").isEmpty());
            dto.setDepartmentContactPhone("+95 (1) 222-807");
            assertTrue(validator.validateProperty(dto,"departmentContactPhone").isEmpty());
            dto.setDepartmentContactPhone("not a phone");
            assertFalse(validator.validateProperty(dto,"departmentContactPhone").isEmpty());
            dto.setDepartmentOrOrganizationName("x".repeat(151));
            assertFalse(validator.validateProperty(dto,"departmentOrOrganizationName").isEmpty());
        }
    }
}
