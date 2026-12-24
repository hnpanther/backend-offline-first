package com.hnp.backendofflinefirst.ui;

import org.springframework.stereotype.Component;

/**
 * What a failed delivery to another system says on the panel. The dispatchers store a short technical
 * code; every table, Excel file and timeline words it here, with the code kept for whoever has to
 * look the failure up. Templates call it as {@code @deliveryErrors.toFa}.
 */
@Component("deliveryErrors")
public class DeliveryErrorText {

    public String toFa(String error) {
        return wordingOf(error);
    }

    /** Null stays null, so a caller can fall back to the status code or a dash. */
    public static String wordingOf(String error) {
        if (error == null || error.isBlank()) {
            return null;
        }
        return switch (error) {
            case "ConnectException" -> "اتصال به سامانهٔ مقصد برقرار نشد (ConnectException)";
            case "HttpTimeoutException", "HttpConnectTimeoutException" ->
                    "سامانهٔ مقصد در زمان تعیین‌شده پاسخ نداد (" + error + ")";
            case "SSLHandshakeException", "SSLException" ->
                    "ارتباط امن (TLS) با سامانهٔ مقصد برقرار نشد (" + error + ")";
            case "IOException", "SocketException", "EOFException" ->
                    "ارتباط با سامانهٔ مقصد میانهٔ کار قطع شد (" + error + ")";
            case "No webhook endpoint configured." -> "گیرنده‌ای تعریف نشده بود.";
            case "Endpoint deleted before delivery." -> "گیرنده پیش از ارسال حذف شد.";
            // The target policy's refusals already have their Persian wording; anything else is a
            // status line or a sentence that is Persian already.
            default -> error.startsWith("Webhook ") ? ErrorTranslator.toFa(error) : error;
        };
    }
}
