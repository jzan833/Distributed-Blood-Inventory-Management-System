package com.redhope;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

class ErrorPageTemplateTest {
    private SpringTemplateEngine engine;

    @BeforeEach
    void setUp() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        resolver.setTemplateMode("HTML");
        resolver.setCacheable(false);

        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);

        engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        engine.setMessageSource(messages);
    }

    @Test
    void errorPagesRenderBilingualBrandingAndResponsiveAssets() throws Exception {
        assertErrorPage("error/403", "en", "Access Denied", true);
        assertErrorPage("error/403", "my", "ဝင်ရောက်ခွင့် မရှိပါ", true);
        assertErrorPage("error/404", "en", "Page Not Found", true);
        assertErrorPage("error/404", "my", "စာမျက်နှာ မတွေ့ပါ", true);
        assertErrorPage("error/500", "en", "Internal Server Error", false);
        assertErrorPage("error/500", "my", "ဆာဗာအတွင်း အမှားဖြစ်နေသည်", false);
    }

    private void assertErrorPage(String template, String language, String expectedTitle, boolean includesLogin) throws Exception {
        var context = new Context(Locale.forLanguageTag(language));
        String html = engine.process(template, context);

        assertTrue(html.contains("lang=\"" + language + "\""));
        assertTrue(html.contains("/images/brand/mark.svg"));
        assertTrue(html.contains("/css/error.css"));
        assertTrue(html.contains(">" + template.substring("error/".length()) + "</p>"));
        assertTrue(html.contains(expectedTitle));
        assertTrue(html.contains("href=\"/\""));
        assertEquals(includesLogin, html.contains("href=\"/login\""));
        assertFalse(html.contains("cdn.jsdelivr.net"));
        assertFalse(html.contains("cdnjs.cloudflare.com"));
        String code = template.substring("error/".length());
        writePreview("error-" + code + "-" + language + ".html", html);
    }

    @Test
    void renderBilingualMailClientPreviews() throws Exception {
        for (String language : new String[]{"en", "my"}) {
            var context = new Context(Locale.forLanguageTag(language));
            var accountVariables = Map.<String, Object>of(
                    "language", language,
                    "purpose", language.equals("my") ? "စကားဝှက် ပြန်သတ်မှတ်ရန်" : "Reset your Redhope password",
                    "status", language.equals("my") ? "လင့်ခ်သက်တမ်းကုန်ချိန် (UTC): 2026-12-14 12:00" : "Link expires at (UTC): 2026-12-14 12:00",
                    "nextStep", language.equals("my") ? "လင့်ခ်ကို အသုံးပြုပြီး စကားဝှက်အသစ် သတ်မှတ်ပါ။" : "Use the secure link to choose a new password.",
                    "url", "https://redhope.example/account/password#preview",
                    "button", language.equals("my") ? "ဆက်လုပ်ရန်" : "Continue",
                    "phone", "",
                    "settingsUrl", "",
                    "settingsLabel", "",
                    "logoUrl", "https://redhope.example/images/brand/mark.svg");
            context.setVariables(accountVariables);
            String account = engine.process("email/notification", context);
            assertTrue(account.contains(language.equals("my") ? "စကားဝှက် ပြန်သတ်မှတ်ရန်" : "Reset your Redhope password"));
            assertTrue(account.contains("name=\"viewport\""));
            assertTrue(account.contains("https://redhope.example/account/password#preview"));
            writePreview("account-email-" + language + ".html", localizePreviewLogo(account));

            var workflowVariables = new java.util.HashMap<String, Object>(accountVariables);
            workflowVariables.put("purpose", language.equals("my") ? "သွေးလှူရက်ချိန်း အခြေအနေ" : "Donation appointment update");
            workflowVariables.put("status", language.equals("my") ? "ဆေးရုံက ရက်ချိန်းကို အတည်ပြုပြီးပါပြီ။" : "Your hospital has confirmed the appointment.");
            workflowVariables.put("nextStep", language.equals("my") ? "ရက်ချိန်းအချက်အလက်ကို ကြည့်ရန် ဝင်ရောက်ပါ။" : "Sign in to see the appointment time and next steps.");
            workflowVariables.put("url", "https://redhope.example/user/donations/preview");
            workflowVariables.put("button", language.equals("my") ? "အခြေအနေကြည့်ရန်" : "View appointment");
            workflowVariables.put("phone", language.equals("my") ? "ဆေးရုံဖုန်း: +95 1 234 567" : "Hospital phone: +95 1 234 567");
            workflowVariables.put("settingsUrl", "https://redhope.example/user/notification-settings");
            workflowVariables.put("settingsLabel", language.equals("my") ? "အသိပေးချက် ဆက်တင်များ" : "Notification settings");
            context.setVariables(workflowVariables);
            String notification = engine.process("email/notification", context);
            assertTrue(notification.contains("Donation appointment update") || notification.contains("သွေးလှူရက်ချိန်း အခြေအနေ"));
            assertTrue(notification.contains("View appointment") || notification.contains("အခြေအနေကြည့်ရန်"));
            writePreview("workflow-email-" + language + ".html", localizePreviewLogo(notification));
        }
        writePreview("index.html", previewIndex());
    }

    private static void writePreview(String name, String content) throws Exception {
        Path output = Path.of("target", "email-error-preview");
        Files.createDirectories(output);
        Files.writeString(output.resolve(name), content, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String previewIndex() {
        StringBuilder links = new StringBuilder();
        for (String language : new String[]{"en", "my"}) {
            String label = language.equals("en") ? "English" : "မြန်မာ";
            links.append("<h2>").append(label).append("</h2><ul>");
            for (String code : new String[]{"403", "404", "500"}) {
                links.append("<li><a href=\"error-").append(code).append('-').append(language)
                        .append(".html\">").append(code).append(" error page</a></li>");
            }
            links.append("<li><a href=\"workflow-email-").append(language)
                    .append(".html\">Workflow notification email</a></li>");
            links.append("<li><a href=\"account-email-").append(language)
                    .append(".html\">Account email design</a></li></ul>");
        }
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Redhope email and error-page preview</title><style>"
                + "*{box-sizing:border-box}body{margin:0;background:#fff8f9;color:#29252b;font:16px/1.7 system-ui,'Myanmar Text',sans-serif}main{max-width:900px;margin:0 auto;padding:32px 20px}header{padding:24px 0;border-bottom:1px solid #eadfe2;color:#8c1930}h1{font-size:clamp(1.5rem,4vw,2.25rem);line-height:1.5}section{display:grid;grid-template-columns:repeat(auto-fit,minmax(245px,1fr));gap:16px}article{padding:20px;border:1px solid #eadfe2;border-radius:18px;background:white;box-shadow:0 12px 32px #6014260b}a{color:#8c1930;font-weight:650}li{margin:5px 0}small{color:#665d65}@media(max-width:480px){main{padding:20px 14px}}</style></head><body><main><header><strong>redhope.</strong><h1>Email and error-page preview</h1><p>Visual review of the current bilingual email and error-page templates.</p></header><section>"
                + links + "</section><p><small>Preview pages use synthetic text and a placeholder password link. No email is sent by opening this page.</small></p></main></body></html>";
    }

    private static String localizePreviewLogo(String html) {
        return html.replace("https://redhope.example/images/brand/mark.svg", "/images/brand/mark.svg");
    }
}
