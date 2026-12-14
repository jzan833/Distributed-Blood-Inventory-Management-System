package com.redhope.controller;

import com.redhope.dto.request.UrgentNeedForm;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.repository.UserRepository;
import com.redhope.service.*;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class UrgentNeedController {
    private final UrgentNeedService needs;
    private final UserRepository users;
    private final LocationService locations;
    public UrgentNeedController(UrgentNeedService needs,UserRepository users,LocationService locations) { this.needs=needs;this.users=users;this.locations=locations; }
    private User actor(Principal principal) {
        if(principal==null) throw new AccessDeniedException("Sign in first.");
        return users.findByEmail(principal.getName()).orElseThrow(()->new AccessDeniedException("Account unavailable."));
    }
    @GetMapping("/urgent-needs")
    public String active(Model model) { model.addAttribute("needs",needs.active());return "urgent/public-list"; }
    @GetMapping("/urgent-needs/{id}")
    public String detail(@PathVariable long id,Model model) {
        var n=needs.publicNeed(id);model.addAttribute("need",n);model.addAttribute("status",n.statusAt(needs.now()));return "urgent/detail";
    }
    @GetMapping("/hospital/urgent-needs")
    public String own(Principal p,Model model) { model.addAttribute("needs",needs.own(actor(p)));model.addAttribute("now",needs.now());return "urgent/hospital-list"; }
    @GetMapping("/hospital/urgent-needs/new")
    public String form(Model model) { model.addAttribute("form",new UrgentNeedForm());model.addAttribute("bloodTypes",BloodType.values());return "urgent/form"; }
    @PostMapping("/hospital/urgent-needs")
    public String draft(@ModelAttribute("form") UrgentNeedForm form,BindingResult binding,Principal p,Model model) {
        if(!binding.hasErrors()) {
            try { return "redirect:/hospital/urgent-needs/"+needs.draft(form,actor(p))+"/review"; }
            catch(IllegalArgumentException ex) { binding.reject("invalid",ex.getMessage()); }
        }
        model.addAttribute("bloodTypes",BloodType.values());return "urgent/form";
    }
    @GetMapping("/hospital/urgent-needs/{id}/review")
    public String review(@PathVariable long id,Principal p,Model model) { model.addAttribute("need",needs.review(id,actor(p)));return "urgent/review"; }
    @PostMapping("/hospital/urgent-needs/{id}/publish")
    public String publish(@PathVariable long id,Principal p,RedirectAttributes flash) { return action(id,p,flash,"publish"); }
    @PostMapping("/hospital/urgent-needs/{id}/resend")
    public String resend(@PathVariable long id,Principal p,RedirectAttributes flash) { return action(id,p,flash,"resend"); }
    @PostMapping("/hospital/urgent-needs/{id}/close")
    public String close(@PathVariable long id,Principal p,RedirectAttributes flash) { return action(id,p,flash,"close"); }
    private String action(long id,Principal p,RedirectAttributes flash,String action) {
        try {
            switch(action) { case "publish" -> needs.publish(id,actor(p));case "resend" -> needs.resend(id,actor(p));case "close" -> needs.close(id,actor(p));default -> throw new IllegalArgumentException(); }
            flash.addFlashAttribute("successMessage","Saved / သိမ်းဆည်းပြီး");
        } catch(IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage",ex.getMessage()); }
        return "redirect:/hospital/urgent-needs";
    }
    @PostMapping("/user/saved-hospitals/{id}")
    public String saveHospital(Principal principal, @PathVariable long id, @RequestParam boolean save) {
        locations.saveFacility(actor(principal), id, save);
        return "redirect:/user/dashboard#saved-hospitals";
    }

    @GetMapping("/user/alert-profile")
    public String donor(Principal p,Model model) { model.addAttribute("profile",actor(p));model.addAttribute("bloodTypes",BloodType.values());return "urgent/profile"; }
    @PostMapping("/user/alert-profile")
    public String donor(Principal p,@RequestParam(defaultValue="") String bloodType,@RequestParam(defaultValue="") String region,@RequestParam(defaultValue="") String township,
            @RequestParam(required=false) String fullName, @RequestParam(required=false) String phone,
            @RequestParam(required=false) String city, RedirectAttributes flash) {
        try {
            locations.profile(actor(p),bloodType,region,township,fullName,phone,city);
            flash.addFlashAttribute("successMessage","Profile saved / အချက်အလက် သိမ်းပြီး"); }
        catch(IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage",ex.getMessage()); }
        return "redirect:/user/alert-profile";
    }
    @GetMapping("/admin/hospitals/{id}/location")
    public String location(@PathVariable long id,Model model) { model.addAttribute("hospitalId",id);return "urgent/location"; }
    @PostMapping("/admin/hospitals/{id}/location")
    public String location(@PathVariable long id,Principal p,@RequestParam String region,@RequestParam String township,RedirectAttributes flash) {
        try { locations.hospital(actor(p),id,region,township);flash.addFlashAttribute("successMessage","Checked hospital location saved."); }
        catch(IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage",ex.getMessage()); }
        return "redirect:/admin/hospitals/"+id+"/location";
    }
    @ExceptionHandler(AccessDeniedException.class) @ResponseStatus(HttpStatus.FORBIDDEN)
    public String denied() { return "error/403"; }
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class) @ResponseStatus(HttpStatus.NOT_FOUND)
    public String missing() { return "error/404"; }
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST) @ResponseBody
    public String invalid() { return "Invalid announcement or location input."; }
}
