package com.redhope.controller;

import com.redhope.dto.request.*;
import com.redhope.entity.User;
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
import org.springframework.http.MediaType;
import jakarta.validation.Valid;

@Controller
public class PublicInformationController {
    public record Coordinates(Double latitude,Double longitude) {}
    public record NearbyFacility(long id,String name,String region,String township,String address,String phone,String mapUrl,String sourceName,String sourceUrl,String status,Double distanceKm,String verificationMethod,java.time.LocalDateTime verifiedAt) {}
    private final PublicDirectoryService directory;private final PublicInformationService content;private final UserRepository users;
    public PublicInformationController(PublicDirectoryService directory,PublicInformationService content,UserRepository users){this.directory=directory;this.content=content;this.users=users;}
    private User actor(Principal p){if(p==null)throw new AccessDeniedException("Sign in first.");return users.findByEmail(p.getName()).orElseThrow(()->new AccessDeniedException("Account unavailable."));}

    @GetMapping("/hospitals")
    public String directory(@RequestParam(required=false)String region,@RequestParam(required=false)String township,
            @RequestParam(required=false)String q,@RequestParam(required=false)Double lat,@RequestParam(required=false)Double lon,
            @RequestParam(required=false)String locationError,Model model){
        var facilities = directory.search(region,township,q,lat,lon);
        boolean unfiltered = region == null && township == null && q == null && lat == null && lon == null;
        model.addAttribute("governmentFacilities",unfiltered ? facilities : directory.gallery());
        model.addAttribute("facilities",facilities);model.addAttribute("region",region);model.addAttribute("township",township);model.addAttribute("query",q);
        model.addAttribute("nearby",lat!=null&&lon!=null);model.addAttribute("locationError",locationError);return "urgent/directory";
    }
    @GetMapping("/hospitals/{id}")
    public String facility(@PathVariable long id, Model model, jakarta.servlet.http.HttpServletRequest request) {
        model.addAttribute("canSave", request.isUserInRole("USER"));
        model.addAttribute("facility", directory.publicFacility(id));
        return "urgent/facility";
    }
    @PostMapping(value="/api/public/hospitals/nearby",consumes=MediaType.APPLICATION_JSON_VALUE,produces=MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody public java.util.List<NearbyFacility> nearby(@RequestBody Coordinates coordinates){
        if(coordinates==null||coordinates.latitude()==null||coordinates.longitude()==null)throw new IllegalArgumentException("Location permission did not return coordinates.");
        if(!Double.isFinite(coordinates.latitude())||!Double.isFinite(coordinates.longitude())||coordinates.latitude()<-90||coordinates.latitude()>90||coordinates.longitude()<-180||coordinates.longitude()>180)throw new IllegalArgumentException("Location coordinates are out of range.");
        return directory.search(null,null,null,coordinates.latitude(),coordinates.longitude()).stream().map(f->new NearbyFacility(f.id(),f.name(),f.region(),f.township(),f.address(),f.phone(),f.mapUrl(),f.sourceName(),f.sourceUrl(),f.displayStatus(),f.distanceKm(),f.verificationMethod(),f.verifiedAt())).toList();
    }
    @GetMapping("/directory-policy") public String policy(){return "urgent/directory-policy";}
    @GetMapping("/health-information") public String health(@RequestParam(required=false)String q,@RequestParam(required=false)String type,Model model){model.addAttribute("items",content.published(type,q));model.addAttribute("query",q);model.addAttribute("type",type);return "public/health-list";}
    @GetMapping("/health-information/{slug}") public String guide(@PathVariable String slug,Model model){model.addAttribute("item",content.publicHealthItem(slug));return "public/health-detail";}
    @GetMapping("/announcements") public String announcements(Model model){model.addAttribute("items",content.published("ANNOUNCEMENT",null));return "public/announcement-list";}
    @GetMapping("/announcements/{slug}") public String announcement(@PathVariable String slug,Model model){model.addAttribute("item",content.publicItem(slug,"ANNOUNCEMENT"));return "public/health-detail";}

    @GetMapping("/admin/directory") public String adminDirectory(Principal p,Model model){User a=actor(p);model.addAttribute("actor",a);model.addAttribute("facilities",directory.adminList(a));return "admin/public-directory";}
    @GetMapping("/admin/directory/new") public String newFacility(Principal p,Model model){User a=actor(p);model.addAttribute("actor",a);model.addAttribute("form",new PublicFacilityForm());model.addAttribute("partners",directory.partnerOptions(a));return "admin/public-facility-form";}
    @GetMapping("/admin/directory/{id}/edit") public String editFacility(@PathVariable long id,Principal p,Model model){User a=actor(p);model.addAttribute("actor",a);model.addAttribute("form",directory.editForm(id,a));model.addAttribute("facilityId",id);model.addAttribute("partners",directory.partnerOptions(a));return "admin/public-facility-form";}
    @PostMapping("/admin/directory") public String createFacility(@Valid @ModelAttribute("form")PublicFacilityForm form,BindingResult binding,Principal p,Model model){return saveFacility(null,form,binding,p,model);}
    @PostMapping("/admin/directory/{id}") public String updateFacility(@PathVariable long id,@Valid @ModelAttribute("form")PublicFacilityForm form,BindingResult binding,Principal p,Model model){return saveFacility(id,form,binding,p,model);}
    private String saveFacility(Long id,PublicFacilityForm form,BindingResult binding,Principal p,Model model){
        User a=actor(p);if(binding.hasErrors()){facilityForm(model,a,id);return "admin/public-facility-form";}
        try{long saved=directory.save(id,form,a);return "redirect:/admin/directory/"+saved+"/edit?success";}
        catch(IllegalArgumentException e){binding.reject("facility.invalid",e.getMessage());facilityForm(model,a,id);return "admin/public-facility-form";}
    }
    private void facilityForm(Model model,User a,Long id){model.addAttribute("actor",a);model.addAttribute("facilityId",id);model.addAttribute("partners",directory.partnerOptions(a));}

    @GetMapping("/admin/public-content") public String adminContent(Principal p,Model model){User a=actor(p);model.addAttribute("actor",a);model.addAttribute("items",content.adminList(a));return "admin/public-content";}
    @GetMapping("/admin/public-content/new") public String newContent(Principal p,Model model){model.addAttribute("actor",actor(p));model.addAttribute("form",new PublicContentForm());return "admin/public-content-form";}
    @GetMapping("/admin/public-content/{id}/edit") public String editContent(@PathVariable long id,Principal p,Model model){User a=actor(p);model.addAttribute("actor",a);model.addAttribute("form",content.editForm(id,a));model.addAttribute("contentId",id);return "admin/public-content-form";}
    @PostMapping("/admin/public-content") public String createContent(@Valid @ModelAttribute("form")PublicContentForm form,BindingResult binding,Principal p,Model model){return saveContent(null,form,binding,p,model);}
    @PostMapping("/admin/public-content/{id}") public String updateContent(@PathVariable long id,@Valid @ModelAttribute("form")PublicContentForm form,BindingResult binding,Principal p,Model model){return saveContent(id,form,binding,p,model);}
    private String saveContent(Long id,PublicContentForm form,BindingResult binding,Principal p,Model model){User a=actor(p);if(binding.hasErrors()){model.addAttribute("actor",a);model.addAttribute("contentId",id);return "admin/public-content-form";}
        try{content.save(id,form,a);return "redirect:/admin/public-content?success";}catch(IllegalArgumentException e){binding.reject("content.invalid",e.getMessage());model.addAttribute("actor",a);model.addAttribute("contentId",id);return "admin/public-content-form";}}
    @PostMapping("/admin/public-content/{id}/archive") public String archive(@PathVariable long id,Principal p,RedirectAttributes flash){content.archive(id,actor(p));flash.addFlashAttribute("successMessage","Removed from public content.");return "redirect:/admin/public-content";}

    @ExceptionHandler(AccessDeniedException.class) @ResponseStatus(HttpStatus.FORBIDDEN) public String denied(){return "error/403";}
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class) @ResponseStatus(HttpStatus.NOT_FOUND) public String missing(){return "error/404";}
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST) @ResponseBody public String invalid(){return "Invalid public information request.";}
}
