package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.redhope.dto.request.UrgentNeedForm;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.access.AccessDeniedException;

/** Pure service tests, fixed clock, no Spring configuration/database/SMTP. */
class UrgentNeedServiceTest {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    UserRepository users=mock(UserRepository.class);
    HospitalRepository hospitals=mock(HospitalRepository.class);
    NotificationOutboxService outbox=mock(NotificationOutboxService.class);
    LocalDateTime now=LocalDateTime.of(2030,1,2,12,0);
    Clock clock=Clock.fixed(now.toInstant(ZoneOffset.UTC),ZoneOffset.UTC);
    UrgentNeedService service=new UrgentNeedService(jdbc,users,hospitals,outbox,clock);
    Hospital hospital=new Hospital();User admin=new User();
    UrgentNeedService.Need need(String state,LocalDateTime expires,LocalDateTime last,int sequence,String scope) {
        return new UrgentNeedService.Need(7,3,"Synthetic hospital","5550100","Synthetic address",BloodType.O_POSITIVE,2,now.toLocalDate(),"Public message",scope,"Region A","Township A",24,state,now.minusHours(7),expires,last,sequence);
    }
    @BeforeEach void setup() {
        hospital.setId(3L);hospital.setRegion("Region A");hospital.setTownship("Township A");
        admin.setId(1L);admin.setRole(Role.ROLE_HOSPITAL_ADMIN);admin.setHospitalId(3L);
        when(users.findById(1L)).thenReturn(Optional.of(admin));
        when(users.findLockedById(1L)).thenReturn(Optional.of(admin));
        when(hospitals.findLockedById(3L)).thenReturn(Optional.of(hospital));
    }
    void row(UrgentNeedService.Need n) {
        when(jdbc.query(contains("WHERE n.id=? AND n.hospital_id=?"),org.mockito.ArgumentMatchers.<RowMapper<UrgentNeedService.Need>>any(),eq(7L),eq(3L))).thenReturn(List.of(n));
    }
    @Test void exactExpiryAndClosedLinksRemainDistinct() {
        var n=need("PUBLISHED",now,now.minusHours(6),1,"REGION");
        assertEquals("PUBLISHED",n.statusAt(now.minusNanos(1)));assertEquals("EXPIRED",n.statusAt(now));
        assertEquals("EXPIRED",n.statusAt(now.plusNanos(1)));
        assertEquals("CLOSED",need("CLOSED",now.minusDays(1),now.minusDays(2),1,"REGION").statusAt(now));
    }
    @Test void exactTypeRegionTownshipNeverFallsBackToCityOrBloodCompatibility() {
        var region=need("PUBLISHED",now.plusDays(1),now,1,"REGION");User donor=new User();
        donor.setCity("Region A");donor.setBloodType(BloodType.O_POSITIVE);assertFalse(UrgentNeedService.matches(region,donor));
        donor.setRegion(" region a ");assertTrue(UrgentNeedService.matches(region,donor));
        var township=need("PUBLISHED",now.plusDays(1),now,1,"TOWNSHIP");assertFalse(UrgentNeedService.matches(township,donor));
        donor.setTownship(" township a ");assertTrue(UrgentNeedService.matches(township,donor));
        donor.setRegion("Region B");assertFalse(UrgentNeedService.matches(township,donor));donor.setRegion("Region A");
        donor.setBloodType(null);assertFalse(UrgentNeedService.matches(region,donor));
        donor.setBloodType(BloodType.O_NEGATIVE);assertFalse(UrgentNeedService.matches(region,donor));
        donor.setBloodType(BloodType.O_POSITIVE);donor.setStatus(UserStatus.BANNED);assertFalse(UrgentNeedService.matches(region,donor));
        donor.setStatus(UserStatus.ACTIVE);donor.setRole(Role.ROLE_HOSPITAL_ADMIN);assertFalse(UrgentNeedService.matches(region,donor));
    }
    @Test void sixHourBoundaryRejectsBeforeAndAcceptsAtAndAfter() {
        row(need("PUBLISHED",now.plusDays(1),now.minusHours(6).plusNanos(1000),1,"REGION"));
        assertThrows(IllegalArgumentException.class,()->service.resend(7,admin));verify(jdbc,never()).update(anyString(),any(Object[].class));
        row(need("PUBLISHED",now.plusDays(1),now.minusHours(6),1,"REGION"));service.resend(7,admin);
        verify(jdbc).update("UPDATE urgent_needs SET last_sent_at=?,send_sequence=? WHERE id=?",now,2,7L);
        row(need("PUBLISHED",now.plusDays(1),now.minusHours(6).minusSeconds(1),2,"REGION"));service.resend(7,admin);
        verify(jdbc).update("UPDATE urgent_needs SET last_sent_at=?,send_sequence=? WHERE id=?",now,3,7L);
    }
    @Test void expiredAndClosedNeedsCannotBeResentOrReopened() {
        for(var n:List.of(need("PUBLISHED",now,now.minusHours(8),1,"REGION"),need("CLOSED",now.plusDays(1),now.minusHours(8),1,"REGION"))) {
            row(n);assertThrows(IllegalArgumentException.class,()->service.resend(7,admin));service.publish(7,admin);
        }
        verifyNoInteractions(outbox);verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void repeatedPublishFromAnotherServiceInstanceDoesNotEnqueue() {
        row(need("PUBLISHED",now.plusDays(1),now,1,"REGION"));service.publish(7,admin);
        new UrgentNeedService(jdbc,users,hospitals,outbox,clock).publish(7,admin);
        verifyNoInteractions(outbox);verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void crossHospitalInactiveAccountAndSuspensionFailBeforeWriting() {
        assertThrows(AccessDeniedException.class,()->service.publish(7,admin));
        admin.setRole(Role.ROLE_USER);assertThrows(AccessDeniedException.class,()->service.publish(7,admin));
        admin.setRole(Role.ROLE_HOSPITAL_ADMIN);hospital.setStatus(HospitalStatus.SUSPENDED);
        assertThrows(AccessDeniedException.class,()->service.publish(7,admin));verifyNoInteractions(outbox);
    }
    @Test void draftPersists24HourDefaultAndExplicitOverrideWithoutPublication() throws Exception {
        var connection=mock(java.sql.Connection.class);var statement=mock(java.sql.PreparedStatement.class);
        when(connection.prepareStatement(anyString(),eq(java.sql.Statement.RETURN_GENERATED_KEYS))).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class),any(KeyHolder.class))).thenAnswer(inv->{
            inv.<PreparedStatementCreator>getArgument(0).createPreparedStatement(connection);
            inv.<KeyHolder>getArgument(1).getKeyList().add(Map.of("id",7L));return 1;
        });
        var form=new UrgentNeedForm();form.setBloodType(BloodType.O_POSITIVE);form.setQuantity(2);form.setNeededDate(now.toLocalDate());form.setMessage("Public message");
        assertEquals(7,service.draft(form,admin));verify(statement).setObject(9,24);
        form.setValidityHours(48);form.setScope("TOWNSHIP");assertEquals(7,service.draft(form,admin));verify(statement).setObject(9,48);verify(statement).setObject(8,"Township A");verifyNoInteractions(outbox);
    }
    @Test void invalidDraftInputAndMissingCheckedLocationDoNotWrite() {
        var form=new UrgentNeedForm();assertThrows(IllegalArgumentException.class,()->service.draft(form,admin));
        form.setBloodType(BloodType.O_POSITIVE);form.setQuantity(1);form.setNeededDate(now.toLocalDate());form.setMessage("Message");
        form.setValidityHours(0);assertThrows(IllegalArgumentException.class,()->service.draft(form,admin));
        form.setValidityHours(24);form.setMessage("x".repeat(501));assertThrows(IllegalArgumentException.class,()->service.draft(form,admin));
        form.setMessage("Message");form.setNeededDate(now.minusDays(1).toLocalDate());assertThrows(IllegalArgumentException.class,()->service.draft(form,admin));
        form.setNeededDate(now.toLocalDate());hospital.setRegion(null);assertThrows(IllegalArgumentException.class,()->service.draft(form,admin));
        verify(jdbc,never()).update(any(PreparedStatementCreator.class),any(KeyHolder.class));
    }
    @Test void optOutSuppressesDashboardMatchingBeforeQueryingNeeds() {
        when(outbox.preferences(admin)).thenReturn(new NotificationOutboxService.Preferences(false,false,"en"));
        assertTrue(service.matching(admin).isEmpty());verifyNoInteractions(jdbc);
    }
    @Test void legacyRequestIdentifiersCannotBecomeAnnouncementLinksOrPublicationKeys() {
        assertFalse(NotificationOutboxService.publicationKey("legacy-urgent:7",7));
        assertFalse(NotificationOutboxService.publicationKey("urgent:8:1",7));assertFalse(NotificationOutboxService.publicationKey("urgent:7:0",7));
        assertTrue(NotificationOutboxService.publicationKey("urgent:7:1",7));
        var retired=new NotificationOutboxService.Item(1,NotificationOutboxService.Kind.URGENT,7,"LEGACY_RETIRED",null,"en",now,null,"PENDING");
        assertEquals("/urgent-needs",retired.path());assertTrue(NotificationEmailRenderer.statusText(retired,false).contains("retired"));
    }
}
