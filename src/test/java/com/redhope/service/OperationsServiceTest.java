package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;

class OperationsServiceTest {
    @Test void pendingConnectionRejectsMissingConfirmationBeforeWriting() {
        var service = new HospitalService(null,null,null,null,null);
        var actor = new User();
        actor.setStatus(UserStatus.ACTIVE);
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        assertThrows(IllegalArgumentException.class, () -> service.connectPending(1,"admin@example.test"," ",actor));
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN);
        actor.setHospitalId(1L);
        assertThrows(AccessDeniedException.class, () -> service.connectPending(1,"admin@example.test","confirmed",actor));
    }

    @Test void reportScopeAndPeriod() {
        var service = new OperationsService(null,null,null);
        var actor = new User();
        actor.setStatus(UserStatus.ACTIVE);
        var kind = OperationsService.ReportKind.REQUESTS;
        for (var role : new Role[]{Role.ROLE_USER,Role.ROLE_HOSPITAL_ADMIN}) {
            actor.setRole(role);
            assertThrows(AccessDeniedException.class, () -> service.reports(actor,kind,null,null,null,null,0));
        }
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        var date = java.time.LocalDate.of(2026,12,14);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.reports(actor,kind,null,null,date,date.minusDays(1),0));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.reports(actor,kind,null,null,null,null,-1));
    }

    @Test void stockBoundaries() {
        for (int units : new int[]{0,2,3,4})
            assertEquals(units < 3, new OperationsService.Stock("A+",units,0,3).alert());
        assertTrue(new OperationsService.Stock("A+",0,0,0).alert());
    }

    @Test void scopeRequiresRoleAndAssignment() {
        User actor = new User();
        actor.setStatus(UserStatus.ACTIVE);
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN);
        assertThrows(AccessDeniedException.class, () -> OperationsService.require(actor, Role.ROLE_HOSPITAL_ADMIN));
        actor.setHospitalId(42L);
        OperationsService.require(actor, Role.ROLE_HOSPITAL_ADMIN);
        assertThrows(AccessDeniedException.class, () -> OperationsService.require(actor, Role.ROLE_SUPER_ADMIN));
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        assertThrows(AccessDeniedException.class, () -> OperationsService.require(actor, Role.ROLE_HOSPITAL_ADMIN));
    }
}
