package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.redhope.dto.request.*;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Validation boundaries without a Spring context, database or network access. */
class PublicInformationServiceTest {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);UserRepository users=mock(UserRepository.class);HospitalRepository hospitals=mock(HospitalRepository.class);
    PublicInformationService content=new PublicInformationService(jdbc,users,Clock.systemUTC());
    PublicDirectoryService directory=new PublicDirectoryService(jdbc,users,hospitals,Clock.systemUTC());
    User admin(){var u=new User();u.setId(1L);u.setRole(Role.ROLE_SUPER_ADMIN);u.setStatus(UserStatus.ACTIVE);return u;}
    @Test void sourceAndContentRulesFailClosed(){
        assertEquals("https://example.org/path",PublicInformationService.safeSource(" https://example.org/path "));
        for(String invalid:List.of("http://example.org","javascript:alert(1)","https://user:pass@example.org","https:///path"))assertThrows(IllegalArgumentException.class,()->PublicInformationService.safeSource(invalid));
        var f=new PublicContentForm();f.setSlug("bad slug");f.setContentType("GUIDE");f.setTitleEn("A");f.setTitleMy("B");f.setSummaryEn("A");f.setSummaryMy("B");f.setBodyEn("Text");f.setBodyMy("စာ");f.setSourceName("Official");f.setSourceUrl("http://source.example");
        assertThrows(AccessDeniedException.class,()->content.save(null,f,admin()));
        when(users.findLockedById(1L)).thenReturn(Optional.of(admin()));
        assertThrows(IllegalArgumentException.class,()->content.save(null,f,admin()));verify(jdbc,never()).update(startsWith("INSERT INTO public_content"),any(Object[].class));
        f.setSlug("checked-guide");f.setSourceUrl("https://source.example");f.setContentType("UNKNOWN");assertThrows(IllegalArgumentException.class,()->content.save(null,f,admin()));
        f.setContentType("ANNOUNCEMENT");f.setSourceUrl("javascript:alert(1)");assertThrows(IllegalArgumentException.class,()->content.save(null,f,admin()));
        f.setSourceUrl(null);f.setDisplayOrder(-1);assertThrows(IllegalArgumentException.class,()->content.save(null,f,admin()));
    }
    @Test void directoryNeedsCompletedVerificationAndPairedCoordinates(){
        var f=new PublicFacilityForm();f.setName("Facility");f.setRegion("Region");f.setTownship("Township");f.setAddress("Address");f.setPhone("5550100");f.setVerificationMethod("OFFICIAL_SOURCE");f.setVerificationNote("Checked");
        assertThrows(AccessDeniedException.class,()->directory.save(null,f,admin()));when(users.findLockedById(1L)).thenReturn(Optional.of(admin()));
        assertThrows(IllegalArgumentException.class,()->directory.save(null,f,admin()));f.setSourceName("Official");f.setSourceUrl("https://official.example/facility");f.setLatitude(new java.math.BigDecimal("16.800000"));
        assertThrows(IllegalArgumentException.class,()->directory.save(null,f,admin()));f.setLongitude(new java.math.BigDecimal("96.100000"));
        f.setPartner(true);f.setPartnerHospitalId(5L);f.setPartnerConfirmationNote("Agreement verified");Hospital h=new Hospital();h.setId(5L);h.setStatus(HospitalStatus.SUSPENDED);when(hospitals.findLockedById(5L)).thenReturn(Optional.of(h));
        assertThrows(IllegalArgumentException.class,()->directory.save(null,f,admin()));verify(jdbc,never()).update(startsWith("INSERT INTO public_facilities"),any(Object[].class));
    }
    @Test void deviceCoordinatesAreExplicitPairedFiniteAndRangeChecked(){
        assertThrows(IllegalArgumentException.class,()->directory.search(null,null,null,1.0,null));
        assertThrows(IllegalArgumentException.class,()->directory.search(null,null,null,91.0,0.0));
        assertThrows(IllegalArgumentException.class,()->directory.search(null,null,null,Double.NaN,0.0));
    }
    @Test void directoryAndContentSearchTreatSqlWildcardsLiterally(){
        assertEquals("%50!%!_!!%",PublicDirectoryService.literalLike("50%_!"));
        assertEquals("%50!%!_!!%",PublicInformationService.literalLike("50%_!"));
    }
    @Test void emptyDatabaseNeverFallsBackToStaticFacilities(){
        assertTrue(directory.search(null,null,null,null,null).isEmpty());
        assertTrue(directory.gallery().isEmpty());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->directory.publicFacility(-3));
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void syntheticNotesHideOrdinaryNamedFixturesWithoutDeletingAdminRecords(){
        var fixture=new PublicDirectoryService.Facility(11,"Clinic 123","Test city","Test region","Test township","Synthetic address","5550100",null,null,"OFFICIAL_SOURCE","Synthetic source","https://www.who.int/","Synthetic test record",LocalDateTime.now(),"PUBLISHED",null,null,null,null);
        doReturn(List.of(fixture)).when(jdbc).query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),any(Object[].class));
        assertTrue(directory.search("Test region",null,null,null,null).isEmpty());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->directory.publicFacility(11));
        when(users.findLockedById(1L)).thenReturn(Optional.of(admin()));
        doReturn(List.of(fixture)).when(jdbc).query(anyString(),any(org.springframework.jdbc.core.RowMapper.class));
        assertEquals(11,directory.adminList(admin()).getFirst().id());
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
}
