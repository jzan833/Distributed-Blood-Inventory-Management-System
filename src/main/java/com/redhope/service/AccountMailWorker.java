package com.redhope.service;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AccountMailWorker {
    private final AccountMailQueue queue;
    private final JdbcTemplate jdbc;
    private final JavaMailSender mail;
    private final EmailTemplateService templates;
    private final String from,fromName,baseUrl;
    private final boolean enabled;
    public AccountMailWorker(AccountMailQueue queue,JdbcTemplate jdbc,JavaMailSender mail,EmailTemplateService templates,
            @Value("${spring.mail.from.address}") String from,@Value("${spring.mail.from.name:Redhope}") String fromName,
            @Value("${redhope.public-base-url:}") String baseUrl,
            @Value("${redhope.notifications.worker-enabled:false}") boolean enabled) {
        this.queue=queue;this.jdbc=jdbc;this.mail=mail;this.templates=templates;this.from=from;this.fromName=fromName;this.baseUrl=baseUrl;this.enabled=enabled;
    }
    @Scheduled(fixedDelayString="${redhope.notifications.poll-ms:30000}")
    public void poll() {
        if (!enabled) return;
        queue.recoverInterrupted();
        for (long id:jdbc.queryForList("SELECT id FROM account_mail_outbox WHERE delivery_state='PENDING' ORDER BY id LIMIT 20",Long.class)) deliver(id);
    }
    public void deliver(long id) {
        var claim=queue.claim(id);if (claim==null) return;
        jakarta.mail.internet.MimeMessage message;
        try {
            var payload=queue.payload(claim);boolean recovery=claim.purpose().equals("EMAIL_RECOVERY"),setup=claim.purpose().equals("PASSWORD_SETUP"),my=claim.language().equals("my");
            String base=AccountMailService.trustedBaseUrl(baseUrl);
            String url=base+(recovery?"/account/recovery#id=":"/account/password#id=")+claim.userId()+
                    (recovery?"":"&purpose="+(setup?"setup":"reset"))+"&token="+payload.token();
            String purpose=recovery?(my?"ပြန်လည်ရယူမည့် အီးမေးလ်ကို အတည်ပြုပါ":"Confirm your recovery email"):
                    setup?(my?"စကားဝှက် သတ်မှတ်ပါ":"Set your Redhope password"):(my?"စကားဝှက် ပြန်သတ်မှတ်ပါ":"Reset your Redhope password");
            String expiry=(my?"လင့်ခ်သက်တမ်းကုန်ချိန် (UTC): ":"Link expires at (UTC): ")+claim.expiresAt().atOffset(ZoneOffset.UTC);
            String next=my?"ဤလုပ်ဆောင်ချက်ကို သင်မတောင်းဆိုထားပါက အီးမေးလ်ကို လျစ်လျူရှုပါ။":"If you did not request this action, ignore this email.";
            String html=templates.render("email/notification",Map.of("language",claim.language(),"purpose",purpose,"status",expiry,"nextStep",next,
                    "url",url,"button",my?"ဆက်လုပ်ရန်":"Continue","phone","","settingsUrl","","settingsLabel","",
                    "logoUrl",base+"/images/brand/mark.svg"));
            message=mail.createMimeMessage();var helper=new MimeMessageHelper(message,true,StandardCharsets.UTF_8.name());
            helper.setFrom(new jakarta.mail.internet.InternetAddress(from,fromName,StandardCharsets.UTF_8.name()));helper.setTo(payload.address());helper.setSubject(purpose+" · Redhope");
            helper.setText(purpose+"\n"+expiry+"\n"+next+"\n"+url,html);
            message.setHeader("X-RedHope-Account-Mail-ID",Long.toString(id));
        } catch (Exception ex) { queue.failed(claim,false,"PREPARATION_FAILED");return; }
        try { mail.send(message); }
        catch (Exception ex) { queue.failed(claim,true,MailFailureCode.classify(ex));return; }
        queue.sent(claim);
    }
}
