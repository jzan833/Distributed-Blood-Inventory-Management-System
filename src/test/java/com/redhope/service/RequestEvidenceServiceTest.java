package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.io.*;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;

/** Real visibility rules, mocked persistence; no database or network. */
class RequestEvidenceServiceTest {
    BloodRequestRepository requests = mock(BloodRequestRepository.class);
    HospitalRepository hospitals = mock(HospitalRepository.class);
    RequestEvidenceRepository rows = mock(RequestEvidenceRepository.class);
    RequestEventRepository events = mock(RequestEventRepository.class);
    BloodRequestService visibility = new BloodRequestService(requests, hospitals, mock(BloodInventoryRepository.class),
            mock(ApplicationEventPublisher.class), mock(NotificationService.class), events, true);
    RequestEvidenceService service = new RequestEvidenceService(visibility, requests, hospitals, rows, events, true);
    User owner = new User(); User admin = new User(); Hospital hospital = new Hospital(); BloodRequest request = new BloodRequest();
    @BeforeEach void setup() {
        owner.setId(1L); admin.setId(2L); admin.setRole(Role.ROLE_HOSPITAL_ADMIN); admin.setHospitalId(3L);
        hospital.setId(3L); request.setId(4L); request.setRequester(owner); request.setHospital(hospital);
        when(requests.findDetailedById(4L)).thenReturn(Optional.of(request));
        when(requests.findHospitalId(4L)).thenReturn(Optional.of(3L));
        when(hospitals.findLockedById(3L)).thenReturn(Optional.of(hospital));
        when(requests.findLockedById(4L)).thenReturn(Optional.of(request));
    }
    MockMultipartFile fixture() {
        return new MockMultipartFile("file", RequestEvidenceService.FILE_NAME, "text/plain", RequestEvidenceService.fixtureBytes());
    }
    RequestEvidence stored() {
        var row = new RequestEvidence(); row.setRequest(request); row.setContent(RequestEvidenceService.fixtureBytes());
        when(rows.findByRequestId(4L)).thenReturn(Optional.of(row)); return row;
    }
    @Test void uploadPersistsBoundedBytesAndGenericTimelineWithoutChangingStatusOrStock() {
        service.upload(4L, owner, fixture());
        var capture = org.mockito.ArgumentCaptor.forClass(RequestEvidence.class);
        verify(rows).saveAndFlush(capture.capture());
        assertArrayEquals(RequestEvidenceService.fixtureBytes(), capture.getValue().getContent());
        assertSame(request, capture.getValue().getRequest()); assertTrue(request.isSyntheticEvidence());
        assertEquals(RequestStatus.PENDING, request.getStatus()); verify(events).save(any());
    }
    @Test void onlyRequesterAndRelevantHospitalCanReadAndNoBytesAreFetchedBeforeAuthorization() {
        stored(); assertArrayEquals(RequestEvidenceService.fixtureBytes(), service.download(4L, owner));
        assertArrayEquals(RequestEvidenceService.fixtureBytes(), service.download(4L, admin));
        clearInvocations(rows);
        User outsider = new User(); outsider.setId(99L);
        User otherHospital = new User(); otherHospital.setRole(Role.ROLE_HOSPITAL_ADMIN); otherHospital.setHospitalId(99L);
        User superAdmin = new User(); superAdmin.setRole(Role.ROLE_SUPER_ADMIN);
        for (User denied : new User[]{outsider, otherHospital, superAdmin}) {
            assertThrows(AccessDeniedException.class, () -> service.download(4L, denied));
            assertThrows(AccessDeniedException.class, () -> service.hasStoredFile(4L, denied));
        }
        assertThrows(AccessDeniedException.class, () -> service.download(4L, null));
        owner.setStatus(UserStatus.BANNED); assertThrows(AccessDeniedException.class, () -> service.download(4L, owner));
        verifyNoInteractions(rows);
    }
    @Test void disabledGateRejectsWritesEvenExactFixtureButExistingPrivateFileRemainsReadable() {
        var disabled = new RequestEvidenceService(visibility, requests, hospitals, rows, events, false);
        assertThrows(AccessDeniedException.class, () -> disabled.upload(4L, owner, fixture()));
        assertThrows(AccessDeniedException.class, () -> disabled.deleteSynthetic(4L, owner));
        verifyNoInteractions(rows, events);
        stored(); assertArrayEquals(RequestEvidenceService.fixtureBytes(), disabled.download(4L, owner));
    }
    @Test void rejectsEmptyOversizeWrongMimeTraversalAndRenamedMedicalContentWithoutWrites() {
        for (var file : new MockMultipartFile[]{
                new MockMultipartFile("file", "synthetic-evidence.txt", "text/plain", new byte[0]),
                new MockMultipartFile("file", "synthetic-evidence.txt", "text/plain", new byte[4097]),
                new MockMultipartFile("file", "synthetic-evidence.txt", "application/pdf", RequestEvidenceService.fixtureBytes()),
                new MockMultipartFile("file", "../synthetic-evidence.txt", "text/plain", RequestEvidenceService.fixtureBytes()),
                new MockMultipartFile("file", "<script>.txt", "text/plain", RequestEvidenceService.fixtureBytes()),
                new MockMultipartFile("file", "synthetic-evidence.txt", "text/plain", "Synthetic fake medical file".getBytes()),
                new MockMultipartFile("file", "synthetic-evidence.txt", "text/plain", (RequestEvidenceService.FIXTURE + "extra").getBytes())}) {
            assertThrows(IllegalArgumentException.class, () -> service.upload(4L, owner, file));
        }
        assertThrows(IllegalArgumentException.class, () -> service.upload(4L, owner, null));
        verifyNoInteractions(rows, events); verify(requests, never()).saveAndFlush(any());
    }
    @Test void validatesActualStreamNotOnlyDeclaredSizeAndDoesNotLeakIoErrors() {
        var lying = new MockMultipartFile("file", RequestEvidenceService.FILE_NAME, "text/plain", new byte[]{1}) {
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[5000]); }
        };
        assertThrows(IllegalArgumentException.class, () -> service.upload(4L, owner, lying));
        var broken = new MockMultipartFile("file", RequestEvidenceService.FILE_NAME, "text/plain", new byte[]{1}) {
            @Override public InputStream getInputStream() throws IOException { throw new IOException("private file path"); }
        };
        var error = assertThrows(IllegalArgumentException.class, () -> service.upload(4L, owner, broken));
        assertFalse(error.getMessage().contains("private file path")); verifyNoInteractions(rows, events);
    }
    @Test void duplicateCannotOverwritePrivateFile() {
        stored(); assertThrows(IllegalArgumentException.class, () -> service.upload(4L, owner, fixture()));
        verify(rows, never()).saveAndFlush(any()); verifyNoInteractions(events);
    }
    @Test void syntheticDeletionRetainsRequestAndHistoryAndClearsEvidenceMarker() {
        var row = stored(); request.setSyntheticEvidence(true); service.deleteSynthetic(4L, owner);
        verify(rows).delete(row); verify(rows).flush(); verify(requests).saveAndFlush(request);
        assertFalse(request.isSyntheticEvidence()); assertEquals(RequestStatus.PENDING, request.getStatus());
        verify(events).save(any()); verify(requests, never()).delete(any());
    }
    @Test void hospitalCannotUploadOrDeleteAndMissingFilesFailClosed() {
        assertThrows(AccessDeniedException.class, () -> service.upload(4L, admin, fixture()));
        assertThrows(AccessDeniedException.class, () -> service.deleteSynthetic(4L, admin));
        verifyNoInteractions(rows);
        assertThrows(IllegalArgumentException.class, () -> service.download(4L, owner));
        assertThrows(IllegalArgumentException.class, () -> service.deleteSynthetic(4L, owner));
        verify(rows, never()).delete(any());
    }
    @Test void deletingFixturePreventsEvidenceRequiredApprovalBeforeStockIsRead() {
        stored(); request.setEvidenceRequired(true); service.deleteSynthetic(4L, owner);
        assertThrows(IllegalArgumentException.class, () -> visibility.approveRequest(4L, hospital, admin, "Synthetic review"));
        assertEquals(RequestStatus.PENDING, request.getStatus());
    }
}
