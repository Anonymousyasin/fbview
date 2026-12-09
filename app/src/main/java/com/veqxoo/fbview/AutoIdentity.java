package com.veqxoo.fbview;

import java.security.SecureRandom;
import java.util.Locale;

// Port of fbforge/identity.py: random persona for signup
public final class AutoIdentity {

    public static final String[] FEMALE = {
            "maya", "sofia", "elena", "aurelia", "camila", "isabela", "nadia", "lucia",
            "amara", "priya", "chiara", "marisol", "talia", "noemi", "esme", "daniela",
            "renata", "bianca", "adriana", "greta", "ines", "leila", "yasmin", "naomi",
            "vivian", "monica", "carmen", "dalia", "freya", "hazel", "iris", "june",
    };

    public static final String[] MALE = {
            "marcus", "diego", "tomas", "andre", "rafael", "mateo", "elias", "jonas",
            "luca", "nikolai", "omar", "santiago", "victor", "wesley", "xavier", "adrian",
            "bruno", "cesar", "darius", "emil", "felix", "gabriel", "hugo", "ivan",
            "julian", "karim", "leon", "milan", "noah", "oscar", "pablo", "quentin",
    };

    public static final String[] LAST = {
            "navaro", "delgado", "moretti", "hayes", "okafor", "silva", "kowalski", "reyes",
            "haddad", "vance", "mendoza", "castellanos", "lindqvist", "abara", "petrov",
            "mcclain", "ferrante", "santoro", "blackwood", "voss", "kimura", "alcazar",
            "duarte", "serrano", "calloway", "ishikawa", "marchetti", "valdez", "rourke",
            "salazar", "tanaka", "vecchio",
    };

    public static final String[] LANGUAGES = {
            "English (default)",
            "Spanish",
            "Portuguese (Brasil)",
            "Indonesian",
            "Arabic",
            "French (France)",
            "Hindi",
            "Bengali",
            "Russian",
            "Turkish",
            "Vietnamese",
            "Thai",
            "Japanese",
            "Korean",
            "German",
            "Italian",
            "Polish",
            "Filipino",
            "Urdu",
            "Persian",
    };

    // locale codes matched by index to LANGUAGES
    public static final String[] LOCALES = {
            "en_US", "es_LA", "pt_BR", "id_ID", "ar_AR", "fr_FR", "hi_IN", "bn_IN",
            "ru_RU", "tr_TR", "vi_VN", "th_TH", "ja_JP", "ko_KR", "de_DE", "it_IT",
            "pl_PL", "fil_PH", "ur_PK", "fa_IR",
    };

    private static final SecureRandom RNG = new SecureRandom();
    private static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijklmnopqrstuvwxyz";
    private static final String DIGITS = "0123456789";
    private static final String SPECIAL = "!@#$%^&*";

    public String first = "";
    public String last = "";
    public String password = "";
    public String day = "";
    public String month = "";
    public String year = "";
    public String sex = "1"; // "1" female, "2" male
    public String language = "English (default)";

    public AutoIdentity() {
    }

    public String fullName() {
        return (first + " " + last).trim();
    }

    public String locale() {
        for (int i = 0; i < LANGUAGES.length && i < LOCALES.length; i++) {
            if (LANGUAGES[i].equals(language)) {
                return LOCALES[i];
            }
        }
        return "en_US";
    }

    public String genderLabel() {
        return "1".equals(sex) ? "Female" : "Male";
    }

    public static AutoIdentity random() {
        AutoIdentity id = new AutoIdentity();
        id.sex = RNG.nextBoolean() ? "1" : "2";
        String[] pool = "1".equals(id.sex) ? FEMALE : MALE;
        id.first = capitalize(pool[RNG.nextInt(pool.length)]);
        id.last = capitalize(LAST[RNG.nextInt(LAST.length)]);
        id.day = String.valueOf(1 + RNG.nextInt(28));
        id.month = String.valueOf(1 + RNG.nextInt(12));
        id.year = String.valueOf(1984 + RNG.nextInt(2001 - 1984 + 1));
        id.password = defaultPassword(id.first);
        id.language = LANGUAGES[RNG.nextInt(LANGUAGES.length)];
        return id;
    }

    public static String defaultPassword(String first) {
        String core = first == null || first.isEmpty() ? "User" : first;
        return capitalize(core) + "@" + (10 + RNG.nextInt(90));
    }

    public static String randomPassword(int length) {
        int size = Math.max(8, length);
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < size - 3; i++) {
            body.append(LOWER.charAt(RNG.nextInt(LOWER.length())));
        }
        body.append(UPPER.charAt(RNG.nextInt(UPPER.length())));
        body.append(DIGITS.charAt(RNG.nextInt(DIGITS.length())));
        body.append(SPECIAL.charAt(RNG.nextInt(SPECIAL.length())));
        char[] chars = body.toString().toCharArray();
        for (int i = chars.length - 1; i > 0; i--) {
            int j = RNG.nextInt(i + 1);
            char tmp = chars[i];
            chars[i] = chars[j];
            chars[j] = tmp;
        }
        return new String(chars);
    }

    public static String capitalize(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.substring(0, 1).toUpperCase(Locale.US) + trimmed.substring(1);
    }
}
