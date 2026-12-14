package com.redhope.controller;

import com.redhope.entity.User;
import com.redhope.repository.UserRepository;
import com.redhope.service.BloodRequestService;
import com.redhope.service.RequestEvidenceService;
import java.security.Principal;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class RequestEvidenceController {
    private final RequestEvidenceService evidence;
    private final BloodRequestService requests;
    private final UserRepository users;
    public RequestEvidenceController(RequestEvidenceService evidence, BloodRequestService requests, UserRepository users) {
        this.evidence = evidence; this.requests = requests; this.users = users;
    }
    private User actor(Principal principal) {
        if (principal == null) throw new AccessDeniedException("Sign in first.");
        return users.findByEmail(principal.getName()).orElseThrow(() -> new AccessDeniedException("Account unavailable."));
    }
    @GetMapping({"/user/requests/{id}/evidence/file", "/hospital/requests/{id}/evidence/file"})
    public ResponseEntity<byte[]> download(@PathVariable Long id, Principal principal) {
        return attachment(evidence.download(id, actor(principal)));
    }
    @GetMapping("/user/requests/{id}/evidence/sample")
    public ResponseEntity<byte[]> sample(@PathVariable Long id, Principal principal) {
        requests.getVisibleRequest(id, actor(principal));
        return attachment(RequestEvidenceService.fixtureBytes());
    }
    @PostMapping("/user/requests/{id}/evidence/upload")
    public String upload(@PathVariable Long id, Principal principal, @RequestParam MultipartFile file, RedirectAttributes flash) {
        try { evidence.upload(id, actor(principal), file); flash.addFlashAttribute("successMessage", "Synthetic file stored privately."); }
        catch (IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage", ex.getMessage()); }
        return "redirect:/user/requests/" + id;
    }
    @PostMapping("/user/requests/{id}/evidence/delete")
    public String delete(@PathVariable Long id, Principal principal, RedirectAttributes flash) {
        try { evidence.deleteSynthetic(id, actor(principal)); flash.addFlashAttribute("successMessage", "Synthetic file removed from live storage; request history retained. Backups may retain copies."); }
        catch (IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage", ex.getMessage()); }
        return "redirect:/user/requests/" + id;
    }
    private ResponseEntity<byte[]> attachment(byte[] bytes) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "attachment; filename=synthetic-evidence.txt")
                .contentType(MediaType.TEXT_PLAIN).body(bytes);
    }
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Void> denied() { return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build(); }
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Void> missing() { return ResponseEntity.notFound().header("Cache-Control", "no-store").build(); }
}
