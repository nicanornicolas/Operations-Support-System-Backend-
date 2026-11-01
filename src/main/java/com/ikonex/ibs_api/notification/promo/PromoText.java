package com.ikonex.ibs_api.notification.promo;

/** Phone numbers and SMS lengths for promotions. */
public final class PromoText {

    /** SQL that turns a stored phone number into 2547XXXXXXXX / 2541XXXXXXXX, or NULL; %s is the column. */
    public static final String NORMALISE_SQL = """
            (CASE WHEN regexp_replace(%1$s, '\\D', '', 'g') ~ '^254[17][0-9]{8}$' THEN regexp_replace(%1$s, '\\D', '', 'g')
                  WHEN regexp_replace(%1$s, '\\D', '', 'g') ~ '^0[17][0-9]{8}$' THEN '254' || substr(regexp_replace(%1$s, '\\D', '', 'g'), 2)
                  WHEN regexp_replace(%1$s, '\\D', '', 'g') ~ '^[17][0-9]{8}$' THEN '254' || regexp_replace(%1$s, '\\D', '', 'g')
                  ELSE NULL END)""";

    /** GSM 03.38 basic characters; anything else (emoji, curly quotes) makes the SMS Unicode. */
    private static final String GSM = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?"
            + "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
    /** Extension characters: allowed in GSM but count twice. */
    private static final String GSM_EXT = "^{}\\[~]|€";

    private PromoText() {
    }

    /** A Kenyan mobile number as 2547XXXXXXXX or 2541XXXXXXXX; null when it is not one. */
    public static String normalise(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("\\D", "");
        if (d.matches("^254[17]\\d{8}$")) return d;
        if (d.matches("^0[17]\\d{8}$")) return "254" + d.substring(1);
        if (d.matches("^[17]\\d{8}$")) return "254" + d;
        return null;
    }

    /** 2547XXXXXXXX as 07XXXXXXXX, as customers dial it. */
    public static String local(String normalised) {
        return normalised != null && normalised.startsWith("254") ? "0" + normalised.substring(3) : normalised;
    }

    /** How many SMS the text is billed as: 160/153 GSM characters, or 70/67 when Unicode. */
    public static int parts(String text) {
        if (text == null || text.isEmpty()) return 0;
        int units = 0;
        boolean unicode = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (GSM.indexOf(c) >= 0) units++;
            else if (GSM_EXT.indexOf(c) >= 0) units += 2;
            else { unicode = true; break; }
        }
        if (unicode) {
            int length = text.length(); // UCS-2 counts UTF-16 units: an emoji takes two
            return length <= 70 ? 1 : (int) Math.ceil(length / 67.0);
        }
        return units <= 160 ? 1 : (int) Math.ceil(units / 153.0);
    }
}
