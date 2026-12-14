package com.redhope.service;

import com.redhope.entity.*;
import com.redhope.enums.Role;
import com.redhope.repository.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Deliberately accepts ONLY one exact public test fixture, not arbitrary files bearing
 * a synthetic label. Real intake requires a separately reviewed hospital policy.
 * Database BLOBs share transactional durability and backups with request records.
 */
@Service
@Transactional
public class RequestEvidenceService {
    public static final String FILE_NAME = "synthetic-evidence.txt";
    public static final String FIXTURE = "REDHOPE SYNTHETIC TEST EVIDENCE\nNo patient information. Not medical evidence.\n";
    private static final int MAX_BYTES = 4096;
    private final BloodRequestService visibility;
    private final BloodRequestRepository requests;
    private final HospitalRepository hospitals;
    private final RequestEvidenceRepository evidence;
    private final RequestEventRepository events;
    private final boolean enabled;

    public RequestEvidenceService(BloodRequestService visibility, BloodRequestRepository requests,
            HospitalRepository hospitals, RequestEvidenceRepository evidence, RequestEventRepository events,
            @Value("${redhope.requests.synthetic-evidence-enabled:false}") boolean enabled) {
        this.visibility = visibility; this.requests = requests; this.hospitals = hospitals;
        this.evidence = evidence; this.events = events; this.enabled = enabled;
    }

    public void upload(Long id, User actor, MultipartFile file) {
        BloodRequest request = ownedLocked(id, actor);
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES ||
                !FILE_NAME.equals(file.getOriginalFilename()) || !"text/plain".equals(file.getContentType()))
            throw invalidFile();
        byte[] bytes;
        try (var input = file.getInputStream()) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        } catch (IOException ex) { throw invalidFile(); }
        if (!Arrays.equals(bytes, fixtureBytes())) throw invalidFile();
        if (evidence.findByRequestId(id).isPresent())
            throw new IllegalArgumentException("A test file is already attached. Remove it before uploading again.");
        RequestEvidence row = new RequestEvidence(); row.setRequest(request); row.setContent(bytes);
        evidence.saveAndFlush(row);
        request.setSyntheticEvidence(true);
        requests.saveAndFlush(request);
        record(request, actor, "SYNTHETIC_EVIDENCE_ATTACHED");
    }

    @Transactional(readOnly = true)
    public boolean hasStoredFile(Long id, User actor) {
        visibility.getVisibleRequest(id, actor);
        return evidence.findByRequestId(id).isPresent();
    }

    @Transactional(readOnly = true)
    public byte[] download(Long id, User actor) {
        visibility.getVisibleRequest(id, actor); // authorize before fetching private bytes
        return evidence.findByRequestId(id).orElseThrow(() -> new IllegalArgumentException("No stored test file.")).getContent();
    }

    /** Synthetic fixture removal only; not an implementation of medical retention/secure erasure. */
    public void deleteSynthetic(Long id, User actor) {
        BloodRequest request = ownedLocked(id, actor);
        var row = evidence.findByRequestId(id).orElseThrow(() -> new IllegalArgumentException("No stored test file."));
        evidence.delete(row); evidence.flush();
        request.setSyntheticEvidence(false);
        requests.saveAndFlush(request);
        record(request, actor, "SYNTHETIC_EVIDENCE_REMOVED");
    }

    public static byte[] fixtureBytes() { return FIXTURE.getBytes(StandardCharsets.UTF_8); }

    private BloodRequest ownedLocked(Long id, User actor) {
        visibility.getVisibleRequest(id, actor);
        if (actor.getRole() != Role.ROLE_USER) throw new AccessDeniedException("Only the requester may manage test files.");
        if (!enabled) throw new AccessDeniedException("Synthetic file testing is disabled. Real evidence intake is unavailable.");
        Long hospitalId = requests.findHospitalId(id).orElseThrow(() -> new IllegalArgumentException("Request not found."));
        hospitals.findLockedById(hospitalId).orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        BloodRequest request = requests.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Request not found."));
        if (!request.getRequester().getId().equals(actor.getId())) throw new AccessDeniedException("Private request.");
        return request;
    }

    private void record(BloodRequest request, User actor, String action) {
        RequestEvent event = new RequestEvent(); event.setRequest(request); event.setActor(actor);
        event.setStatus(request.getStatus()); event.setAction(action);
        event.setReason("Synthetic test file operation; no patient information."); events.save(event);
    }
    private IllegalArgumentException invalidFile() {
        return new IllegalArgumentException("Only the unchanged synthetic-evidence.txt sample (text/plain, at most 4096 bytes) is accepted. Real medical files are blocked.");
    }
}
