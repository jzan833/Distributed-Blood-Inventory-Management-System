package com.redhope.service;

/** Classifies exception types only. Never retain SMTP text, addresses, credentials, links or message bodies. */
public final class MailFailureCode {
    private MailFailureCode() {}
    public static String classify(Throwable failure) {
        return classify(failure,0);
    }
    private static String classify(Throwable failure,int depth) {
        if (failure==null || depth>12) return "SMTP_OUTCOME_UNCERTAIN";
        if (failure instanceof org.springframework.mail.MailAuthenticationException || failure instanceof jakarta.mail.AuthenticationFailedException) return "SMTP_AUTHENTICATION";
        if (failure instanceof java.net.SocketTimeoutException) return "SMTP_TIMEOUT";
        if (failure instanceof java.net.UnknownHostException) return "SMTP_DNS";
        if (failure instanceof java.net.ConnectException) return "SMTP_CONNECT";
        if (failure instanceof javax.net.ssl.SSLException) return "SMTP_TLS";
        try {
            Object value=failure.getClass().getMethod("getReturnCode").invoke(failure);
            if (value instanceof Integer code && code>=400 && code<=599) {
                String diagnostic=failure.getMessage()==null?"":failure.getMessage().toLowerCase(java.util.Locale.ROOT);
                if (diagnostic.contains("too many") || diagnostic.contains("rate limit") || diagnostic.contains("per second") || diagnostic.contains("per minute")) return "SMTP_RATE_LIMIT";
                if (diagnostic.contains("quota") || diagnostic.contains("monthly limit")) return "SMTP_QUOTA";
                return "SMTP_RESPONSE_"+code;
            }
        } catch (ReflectiveOperationException ignored) { }
        if (failure instanceof org.springframework.mail.MailSendException sent) {
            for (Exception exception:sent.getFailedMessages().values()) {
                String code=classify(exception,depth+1);
                if (!code.equals("SMTP_OUTCOME_UNCERTAIN")) return code;
            }
        }
        String nested=classify(failure.getCause(),depth+1);
        if (!nested.equals("SMTP_OUTCOME_UNCERTAIN")) return nested;
        if (failure instanceof jakarta.mail.MessagingException messaging && messaging.getNextException()!=failure)
            return classify(messaging.getNextException(),depth+1);
        return nested;
    }
}
