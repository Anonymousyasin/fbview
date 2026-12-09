package com.veqxoo.fbview;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Port of fbforge/tempmail.py: mail.tm -> inboxes.com -> guerrillamail
public final class TempMail {

    public static final class Box {
        public String provider = "";
        public String email = "";
        public String password = "";
        public String token = "";
        public String sid = "";
        public final List<String> seen = new ArrayList<>();

        public JSONObject toJson() {
            try {
                JSONObject out = new JSONObject();
                out.put("provider", provider);
                out.put("email", email);
                out.put("password", password);
                out.put("token", token);
                out.put("sid", sid);
                out.put("seen", new JSONArray(seen));
                return out;
            } catch (Exception exc) {
                return new JSONObject();
            }
        }

        public static Box fromJson(JSONObject in) {
            Box box = new Box();
            box.provider = in.optString("provider", "");
            box.email = in.optString("email", "");
            box.password = in.optString("password", "");
            box.token = in.optString("token", "");
            box.sid = in.optString("sid", "");
            JSONArray seen = in.optJSONArray("seen");
            if (seen != null) {
                for (int i = 0; i < seen.length(); i++) {
                    box.seen.add(seen.optString(i));
                }
            }
            return box;
        }
    }

    private static final Pattern CODE = Pattern.compile("(?<!\\d)(\\d{5,8})(?!\\d)");
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String DEFAULT_SENDER = "facebook";
    private static final Random RNG = new Random();

    private TempMail() {
    }

    // ---------- providers ----------

    private static Box createMailTm() throws Exception {
        String base = "https://api.mail.tm";
        JSONObject domains = request(base + "/domains", null, null, "GET");
        JSONArray items = flattenArray(domains);
        List<String> usable = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) {
                continue;
            }
            if (item.optBoolean("isActive", true) && !item.optBoolean("isPrivate", false)) {
                String domain = item.optString("domain", "");
                if (!domain.isEmpty()) {
                    usable.add(domain);
                }
            }
        }
        if (usable.isEmpty()) {
            throw new IllegalStateException("mail.tm has no public domain");
        }
        String domain = usable.get(RNG.nextInt(usable.size()));
        String email = slug(10) + (10 + RNG.nextInt(90)) + "@" + domain;
        String password = password(18);

        JSONObject reg = new JSONObject();
        reg.put("address", email);
        reg.put("password", password);
        request(base + "/accounts", reg.toString(), null, "POST");

        JSONObject login = new JSONObject();
        login.put("address", email);
        login.put("password", password);
        JSONObject token = request(base + "/token", login.toString(), null, "POST");

        Box box = new Box();
        box.provider = "mail.tm";
        box.email = email;
        box.password = password;
        box.token = token.optString("token", "");
        if (box.token.isEmpty()) {
            throw new IllegalStateException("mail.tm returned no token");
        }
        return box;
    }

    private static String pollMailTm(Box box, String sender, long timeoutMs) {
        String base = "https://api.mail.tm";
        long deadline = System.currentTimeMillis() + timeoutMs;
        String bearer = "{\"Authorization\":\"Bearer " + box.token + "\"}";
        while (System.currentTimeMillis() < deadline) {
            try {
                JSONObject data = request(base + "/messages?page=1",
                        null, headerMap(bearer), "GET");
                JSONArray items = flattenArray(data);
                for (int i = 0; i < items.length(); i++) {
                    JSONObject msg = items.optJSONObject(i);
                    if (msg == null) {
                        continue;
                    }
                    String mid = msg.optString("id", "");
                    if (mid.isEmpty() || box.seen.contains(mid)) {
                        continue;
                    }
                    box.seen.add(mid);
                    JSONObject full = request(base + "/messages/" + mid,
                            null, headerMap(bearer), "GET");
                    String blob = full.optString("from", "") + " "
                            + full.optString("subject", "") + " "
                            + full.optString("intro", "") + " "
                            + full.optString("text", "") + " "
                            + full.optString("html", "");
                    String code = codeFrom(blob, sender);
                    if (!code.isEmpty()) {
                        return code;
                    }
                }
            } catch (Exception ignored) {
            }
            sleep(500);
        }
        return "";
    }

    private static Box createInboxes() throws Exception {
        String base = "https://inboxes.com/api/v2";
        JSONObject data = request(base + "/inbox", "{}", null, "POST");
        String email = data.optString("inbox", "");
        if (email.isEmpty()) {
            email = data.optString("email", "");
        }
        if (email.isEmpty()) {
            throw new IllegalStateException("inboxes.com returned no address");
        }
        Box box = new Box();
        box.provider = "inboxes.com";
        box.email = email;
        return box;
    }

    private static String pollInboxes(Box box, String sender, long timeoutMs) {
        String base = "https://inboxes.com/api/v2";
        long deadline = System.currentTimeMillis() + timeoutMs;
        String encoded = URLEncoder.encode(box.email, StandardCharsets.UTF_8).replace("%40", "@");
        while (System.currentTimeMillis() < deadline) {
            try {
                JSONObject data = request(base + "/inbox/" + encoded, null, null, "GET");
                JSONArray items = flattenArray(data);
                for (int i = 0; i < items.length(); i++) {
                    JSONObject msg = items.optJSONObject(i);
                    if (msg == null) {
                        continue;
                    }
                    String mid = msg.optString("id", msg.optString("uid", ""));
                    if (mid.isEmpty() || box.seen.contains(mid)) {
                        continue;
                    }
                    box.seen.add(mid);
                    String blob = msg.toString();
                    if (msg.optString("content", "").isEmpty()
                            && msg.optString("body", "").isEmpty()) {
                        try {
                            String quoted = URLEncoder.encode(mid, StandardCharsets.UTF_8);
                            blob += request(base + "/message/" + quoted, null, null, "GET");
                        } catch (Exception ignored) {
                        }
                    }
                    String code = codeFrom(blob, sender);
                    if (!code.isEmpty()) {
                        return code;
                    }
                }
            } catch (Exception ignored) {
            }
            sleep(500);
        }
        return "";
    }

    private static Box createGuerrilla() throws Exception {
        String base = "https://api.guerrillamail.com/ajax.php"
                + "?f=get_email_address&ip=127.0.0.1&agent=fbforge";
        JSONObject data = request(base, null, null, "GET");
        String email = data.optString("email_addr", "");
        String sid = data.optString("sid_token", "");
        if (email.isEmpty() || sid.isEmpty()) {
            throw new IllegalStateException("guerrillamail returned no mailbox");
        }
        Box box = new Box();
        box.provider = "guerrillamail";
        box.email = email;
        box.sid = sid;
        return box;
    }

    private static String pollGuerrilla(Box box, String sender, long timeoutMs) {
        String base = "https://api.guerrillamail.com/ajax.php";
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                JSONObject data = request(base + "?f=check_email&seq=0&sid_token=" + box.sid,
                        null, null, "GET");
                JSONArray items = flattenArray(data);
                for (int i = 0; i < items.length(); i++) {
                    JSONObject msg = items.optJSONObject(i);
                    if (msg == null) {
                        continue;
                    }
                    String mid = msg.optString("mail_id", "");
                    if (mid.isEmpty() || box.seen.contains(mid)) {
                        continue;
                    }
                    box.seen.add(mid);
                    JSONObject full = request(
                            base + "?f=fetch_email&email_id=" + mid + "&sid_token=" + box.sid,
                            null, null, "GET");
                    String code = codeFrom(full.toString(), sender);
                    if (!code.isEmpty()) {
                        return code;
                    }
                }
            } catch (Exception ignored) {
            }
            sleep(800);
        }
        return "";
    }

    // ---------- public ----------

    public static Box create() throws Exception {
        List<String> errors = new ArrayList<>();
        try {
            return createMailTm();
        } catch (Exception exc) {
            errors.add("mail.tm: " + exc.getClass().getSimpleName());
        }
        try {
            return createInboxes();
        } catch (Exception exc) {
            errors.add("inboxes.com: " + exc.getClass().getSimpleName());
        }
        try {
            return createGuerrilla();
        } catch (Exception exc) {
            errors.add("guerrillamail: " + exc.getClass().getSimpleName());
        }
        throw new IllegalStateException("no tempmail provider available (" + join(errors) + ")");
    }

    public static String readCode(Box box, long timeoutMs) {
        if (box == null || box.email == null || box.email.isEmpty()) {
            return "";
        }
        return readCode(box, timeoutMs, DEFAULT_SENDER);
    }

    public static String readCode(Box box, long timeoutMs, String sender) {
        if (box == null) {
            return "";
        }
        switch (box.provider) {
            case "mail.tm":
                return pollMailTm(box, sender, timeoutMs);
            case "inboxes.com":
                return pollInboxes(box, sender, timeoutMs);
            case "guerrillamail":
                return pollGuerrilla(box, sender, timeoutMs);
            default:
                return "";
        }
    }

    // ---------- helpers ----------

    private static JSONObject request(String url, String body, JSONObject headers, String method)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept", "application/json, text/plain, */*");
        if (headers != null) {
            for (java.util.Iterator<String> keys = headers.keys(); keys.hasNext(); ) {
                String key = keys.next();
                conn.setRequestProperty(key, headers.optString(key));
            }
        }
        if (body != null && !body.isEmpty()) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder raw = new StringBuilder();
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    raw.append(line);
                }
            }
        }
        conn.disconnect();
        String text = raw.toString().trim();
        if (status >= 400) {
            throw new IllegalStateException("http " + status + ": " + text);
        }
        if (text.isEmpty()) {
            return new JSONObject();
        }
        if (text.startsWith("{") || text.startsWith("[")) {
            try {
                return text.startsWith("{") ? new JSONObject(text) : wrap(new JSONArray(text));
            } catch (Exception ignored) {
            }
        }
        JSONObject plain = new JSONObject();
        plain.put("raw", text);
        return plain;
    }

    private static JSONObject wrap(JSONArray array) throws Exception {
        JSONObject out = new JSONObject();
        out.put("items", array);
        return out;
    }

    private static JSONObject headerMap(String json) {
        try {
            return new JSONObject(json);
        } catch (Exception exc) {
            return new JSONObject();
        }
    }

    private static JSONArray flattenArray(JSONObject value) {
        if (value == null) {
            return new JSONArray();
        }
        for (String key : new String[]{"hydra:member", "items", "msgs", "messages", "emails", "list"}) {
            JSONArray found = value.optJSONArray(key);
            if (found != null) {
                return found;
            }
        }
        return new JSONArray();
    }

    private static String htmlText(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replaceAll("(?is)<script.*?</script>|<style.*?</style>", " ");
        text = text.replaceAll("<[^>]+>", " ");
        return text.replaceAll("\\s+", " ");
    }

    private static String codeFrom(String text, String sender) {
        String clean = htmlText(text);
        String low = clean.toLowerCase(java.util.Locale.US);
        if (sender != null && !sender.isEmpty() && !low.contains(sender.toLowerCase(java.util.Locale.US))) {
            return "";
        }
        Matcher match = CODE.matcher(clean);
        return match.find() ? match.group(1) : "";
    }

    private static String slug(int n) {
        String alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            out.append(alphabet.charAt(RNG.nextInt(alphabet.length())));
        }
        return out.toString();
    }

    private static String password(int n) {
        String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!@#$%";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            out.append(alphabet.charAt(RNG.nextInt(alphabet.length())));
        }
        return out.toString();
    }

    private static String join(List<String> values) {
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(value);
        }
        return out.toString();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException exc) {
            Thread.currentThread().interrupt();
        }
    }
}
