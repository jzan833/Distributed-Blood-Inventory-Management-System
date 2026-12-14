package com.redhope.controller;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
public class UiLanguageController {
    /** Fetch labels in place so switching language never serializes or reloads a clinical form. */
    @GetMapping("/ui/language")
    @ResponseBody
    public ResponseEntity<Map<String, String>> labels(Locale locale) {
        String language = locale.getLanguage().equals("en") ? "en" : "my";
        ResourceBundle bundle = ResourceBundle.getBundle("messages", Locale.forLanguageTag(language),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        Map<String, String> labels = new LinkedHashMap<>();
        bundle.keySet().stream().sorted().forEach(key -> labels.put(key, bundle.getString(key)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(labels);
    }
}
