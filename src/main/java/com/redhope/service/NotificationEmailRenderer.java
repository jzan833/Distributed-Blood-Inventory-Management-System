package com.redhope.service;

import java.net.URI;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class NotificationEmailRenderer {
    public record Email(String subject, String text, String html) {}
    private final EmailTemplateService templates;
    private final String baseUrl;
    public NotificationEmailRenderer(EmailTemplateService templates, @Value("${redhope.public-base-url:}") String baseUrl) {
        this.templates=templates; this.baseUrl=baseUrl;
    }
    public Email render(NotificationOutboxService.Item item) {
        URI uri;
        try { uri=URI.create(baseUrl); } catch (RuntimeException ex) { throw new IllegalStateException("Trusted public base URL required."); }
        if (uri.getHost()==null || uri.getUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null ||
                !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())))
            throw new IllegalStateException("Trusted HTTPS or loopback public base URL required.");
        String base=baseUrl.replaceAll("/$", ""); boolean my="my".equals(item.language());
        String purpose = switch(item.kind()) {
            case REQUEST -> my ? "သွေးတောင်းခံမှု အခြေအနေ" : "Blood request update";
            case DONATION -> my ? "သွေးလှူချိန်းဆိုမှု အခြေအနေ" : "Donation appointment update";
            case URGENT -> my ? "အရေးပေါ် သွေးလိုအပ်ချက်" : "Urgent blood need";
            case REMINDER -> my ? "သွေးလှူဒါန်းမှု သတိပေးချက်" : "Donation reminder";
            case SUPPORT -> my ? "အကူအညီတောင်းခံမှု အကြောင်းပြန်ချက်" : "Support response available";
        };
        String next = my ? "အခြေအနေနှင့် ဆက်လုပ်ရန်အဆင့်များကို ကြည့်ရန် အကောင့်ဝင်ပါ။ ဆေးရုံ၏ ဆေးဘက်ဆိုင်ရာအတည်ပြုချက် လိုအပ်ပါသည်။" :
                "Sign in to view the status, action time and next steps. Hospital staff determine medical eligibility.";
        if (item.kind()==NotificationOutboxService.Kind.URGENT) next=my ?
                "ထုတ်ပြန်ချက်ကို ဖွင့်၍ လက်ရှိလိုအပ်ချက်အတွက် ဆေးရုံကို ဆက်သွယ်ပါ။ သက်တမ်းကုန် သို့မဟုတ် ပိတ်ပြီးဖြစ်နိုင်ပါသည်။ ဆေးဘက်ဆိုင်ရာသင့်လျော်မှုကို ဆေးရုံက ဆုံးဖြတ်ပါမည်။" :
                "Open the announcement and contact the hospital to confirm current needs. It may have expired or closed. Hospital staff determine medical eligibility.";
        if (item.kind()==NotificationOutboxService.Kind.REMINDER) next=my ?
                "နောက်ဆုံးသွေးလှူခဲ့သည့် မှတ်တမ်းအရ ၄ လပြည့်ပါပြီ။ ထပ်မံလှူလိုပါက ဆေးရုံသို့ ဆက်သွယ်ပါ။ လှူဒါန်းရန် သင့်မသင့်ကို ဆေးရုံက ဆုံးဖြတ်ပါမည်။" :
                "Four months have passed since your last recorded donation. Contact the hospital if you would like to donate again. Hospital staff determine medical eligibility.";
        String status = statusText(item, my);
        String phone = item.phone()==null ? "" : (my ? "ဆေးရုံဖုန်း: " : "Hospital phone: ")+item.phone();
        String settings = item.optional() ? base+"/user/notification-settings" : "";
        String text=purpose+"\n"+status+"\n"+next+"\n"+base+item.path()+"\n"+phone+
                (settings.isEmpty()?"":"\n"+(my?"အသိပေးချက် ဆက်တင်များ: ":"Notification settings: ")+settings);
        String html=templates.render("email/notification",Map.of("language",item.language(),"purpose",purpose,
                "status",status,"nextStep",next,"url",base+item.path(),"button",my?"အခြေအနေကြည့်ရန်":"View update",
                "phone",phone,"settingsUrl",settings,"settingsLabel",my?"အသိပေးချက် ဆက်တင်များ":"Notification settings",
                "logoUrl",base+"/images/brand/mark.svg"));
        return new Email(purpose+" · Redhope",text,html);
    }
    public static String statusText(NotificationOutboxService.Item item, boolean my) {
        String code=item.status(); String base=code.split(":")[0];
        if (code.equals("LEGACY_RETIRED")) return my?"ယခင်အသိပေးချက်သည် အကျုံးမဝင်တော့ပါ။ လက်ရှိလိုအပ်ချက်များကို ကြည့်ပါ။":"This legacy alert is retired. View current hospital announcements.";
        if (!my) return code.replace('_',' ').replace(':',' ');
        String value=switch(base) {
            case "PENDING" -> "ဆေးရုံစစ်ဆေးရန် စောင့်ဆိုင်းနေသည်";
            case "INFORMATION_REQUESTED" -> "ထပ်မံအချက်အလက် လိုအပ်ပါသည်";
            case "ALTERNATIVE_PROPOSED" -> "ဆေးရုံအဆိုပြုရက်ကို လက်ခံရန် စောင့်ဆိုင်းနေသည်";
            case "APPROVED" -> "ဆေးရုံမှ အတည်ပြုပြီး";
            case "REJECTED" -> "ဆေးရုံမှ ငြင်းပယ်ထားသည်";
            case "CANCELLED" -> "ပယ်ဖျက်ပြီး";
            case "COMPLETED" -> "ပြီးဆုံးမှု မှတ်တမ်းတင်ပြီး";
            case "PUBLISHED" -> "သွေးလိုအပ်ချက် အသစ်ရှိပါသည်";
            case "REMINDER" -> "သွေးလှူလိုပါက ဆေးရုံနှင့် ဆက်သွယ်ပါ";
            case "RESPONSE_AVAILABLE", "HOSPITAL_RESPONSE_AVAILABLE" -> "အကြောင်းပြန်ချက်ကို အကောင့်ဝင်၍ ကြည့်ပါ";
            default -> "အခြေအနေ အသစ်ရှိပါသည်";
        };
        if (code.endsWith(":FAILED")) value+=" — ဆေးရုံစစ်ဆေးမှု မအောင်မြင်ပါ။ လမ်းညွှန်မှုအတွက် ဆေးရုံကို ဆက်သွယ်ပါ။";
        else if (code.endsWith(":AWAITING")) value+=" — အသုံးပြုနိုင်မှု စစ်ဆေးရန် စောင့်ဆိုင်းနေသည်";
        else if (code.endsWith(":PASSED")) value+=" — အသုံးပြုနိုင်မှု စစ်ဆေးပြီး";
        return value;
    }
}
