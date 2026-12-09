package com.veqxoo.fbview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

public class MainActivity extends Activity implements AutoCreator.Listener {

    private static final String HOME = "https://mbasic.facebook.com/";
    private static final String FACEBOOK_URL = "https://www.facebook.com/";
    private static final String MESSENGER_URL = "https://www.messenger.com/";
    private static final String PREFS = "fbview";
    private static final String KEY_COOKIE = "cookie";
    private static final String KEY_FIRST = "auto_first";
    private static final String KEY_LAST = "auto_last";
    private static final String KEY_PASSWORD = "auto_password";
    private static final String KEY_DAY = "auto_day";
    private static final String KEY_MONTH = "auto_month";
    private static final String KEY_YEAR = "auto_year";
    private static final String KEY_SEX = "auto_sex";
    private static final String KEY_LANGUAGE = "auto_language";
    private static final String KEY_RANDOM = "auto_random";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private WebView web;
    private EditText cookieInput;
    private TextView statusText;
    private TextView reloadAction;
    private TextView exportAction;
    private View editorPanel;
    private View editorRule;
    private SharedPreferences prefs;

    private View autoDim;
    private View autoPanel;
    private EditText autoFirst;
    private EditText autoLast;
    private EditText autoPassword;
    private EditText autoDay;
    private EditText autoMonth;
    private EditText autoYear;
    private TextView autoMale;
    private TextView autoFemale;
    private TextView autoLanguage;
    private TextView autoEmail;
    private TextView autoStage;
    private TextView autoRandomToggle;
    private TextView autoRandomButton;
    private TextView autoStatusChip;

    private AutoCreator autoCreator;
    private String mobileUa = "";
    private String sex = "1";
    private boolean autoRandom = false;

    private final List<Cookie> cookies = new ArrayList<>();
    private boolean pendingSession = false;
    private String pendingUid = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);

        web = findViewById(R.id.webView);
        cookieInput = findViewById(R.id.cookieInput);
        statusText = findViewById(R.id.statusText);
        reloadAction = findViewById(R.id.reloadAction);
        exportAction = findViewById(R.id.exportAction);
        editorPanel = findViewById(R.id.editorPanel);
        editorRule = findViewById(R.id.editorRule);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        autoCreator = new AutoCreator();

        bindAutoViews();
        restoreAutoPrefs();
        wireAutoUi();

        CookieManager manager = CookieManager.getInstance();
        manager.setAcceptCookie(true);
        manager.setAcceptThirdPartyCookies(web, true);

        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setSaveFormData(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        settings.setUserAgentString(
                settings.getUserAgentString().replace("; wv", "").replace(" wv", ""));

        web.setBackgroundColor(Color.rgb(242, 235, 221));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if (scheme == null) {
                    return false;
                }
                if (!scheme.equals("http") && !scheme.equals("https")) {
                    openExternal(uri);
                    return true;
                }
                String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.US);
                if (host.endsWith("facebook.com") || host.endsWith("fb.com")
                        || host.endsWith("messenger.com") || host.endsWith("fbcdn.net")) {
                    return false;
                }
                openExternal(uri);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                installWindowOpenShim(view);
                autoCreator.onPageFinished(url);
                String lower = url == null ? "" : url.toLowerCase(Locale.US);
                boolean confirm = lower.contains("confirmemail") || lower.contains("confirm_email");
                boolean login = lower.contains("/login") || lower.contains("checkpoint")
                        || lower.contains("two_step") || lower.contains("two-factor");
                if (confirm) {
                    setStatus("email confirmation required", true);
                    pendingSession = false;
                } else if (login) {
                    if (pendingSession) {
                        setStatus("cookie rejected · session needs verification", true);
                    }
                    pendingSession = false;
                } else if (pendingSession) {
                    setStatus("session loaded · uid " + pendingUid, false);
                    pendingSession = false;
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    setStatus("network error · " + error.getDescription(), true);
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("ok", (dialog, which) -> result.confirm())
                        .setOnCancelListener(dialog -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("ok", (dialog, which) -> result.confirm())
                        .setNegativeButton("cancel", (dialog, which) -> result.cancel())
                        .setOnCancelListener(dialog -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                     JsPromptResult result) {
                EditText field = new EditText(MainActivity.this);
                field.setText(defaultValue == null ? "" : defaultValue);
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setView(field)
                        .setPositiveButton("ok", (dialog, which) -> result.confirm(field.getText().toString()))
                        .setNegativeButton("cancel", (dialog, which) -> result.cancel())
                        .setOnCancelListener(dialog -> result.cancel())
                        .show();
                return true;
            }
        });

        cookieInput.setText(prefs.getString(KEY_COOKIE, ""));

        findViewById(R.id.loadButton).setOnClickListener(v -> applyAndLoad());
        findViewById(R.id.clearButton).setOnClickListener(v -> clearSession());
        findViewById(R.id.sessionToggle).setOnClickListener(v -> toggleEditor());
        reloadAction.setOnClickListener(v -> reloadPage());
        exportAction.setOnClickListener(v -> exportCookies());

        if (!cookieInput.getText().toString().trim().isEmpty()) {
            applyAndLoad();
        } else {
            setStatus("paste a cookie", false);
        }
    }

    // ---------- auto new ui ----------

    private void bindAutoViews() {
        autoDim = findViewById(R.id.autoDim);
        autoPanel = findViewById(R.id.autoPanel);
        autoFirst = findViewById(R.id.autoFirst);
        autoLast = findViewById(R.id.autoLast);
        autoPassword = findViewById(R.id.autoPassword);
        autoDay = findViewById(R.id.autoDay);
        autoMonth = findViewById(R.id.autoMonth);
        autoYear = findViewById(R.id.autoYear);
        autoMale = findViewById(R.id.autoMale);
        autoFemale = findViewById(R.id.autoFemale);
        autoLanguage = findViewById(R.id.autoLanguage);
        autoEmail = findViewById(R.id.autoEmail);
        autoStage = findViewById(R.id.autoStage);
        autoRandomToggle = findViewById(R.id.autoRandomToggle);
        autoRandomButton = findViewById(R.id.autoRandom);
        autoStatusChip = findViewById(R.id.autoStatusChip);
    }

    private void wireAutoUi() {
        findViewById(R.id.autoNewChip).setOnClickListener(v -> openAutoPanel());
        autoDim.setOnClickListener(v -> closeAutoPanel());
        findViewById(R.id.autoClose).setOnClickListener(v -> closeAutoPanel());
        autoRandomButton.setOnClickListener(v -> {
            fillFields(AutoIdentity.random());
            paintGender();
        });
        autoRandomToggle.setOnClickListener(v -> {
            autoRandom = !autoRandom;
            prefs.edit().putBoolean(KEY_RANDOM, autoRandom).apply();
            paintRandomToggle();
        });
        autoMale.setOnClickListener(v -> {
            sex = "2";
            paintGender();
        });
        autoFemale.setOnClickListener(v -> {
            sex = "1";
            paintGender();
        });
        autoLanguage.setOnClickListener(v -> pickLanguage());
        findViewById(R.id.autoSave).setOnClickListener(v -> saveAndStart());
    }

    private void openAutoPanel() {
        if (autoCreator.isRunning()) {
            return;
        }
        if (autoRandom) {
            fillFields(AutoIdentity.random());
        }
        autoEmail.setText(prefs.getString("auto_email_hint", getString(R.string.auto_email_pending)));
        paintGender();
        autoDim.setVisibility(View.VISIBLE);
        autoPanel.setVisibility(View.VISIBLE);
    }

    private void closeAutoPanel() {
        autoDim.setVisibility(View.GONE);
        autoPanel.setVisibility(View.GONE);
    }

    private void paintGender() {
        boolean female = "1".equals(sex);
        autoFemale.setBackgroundColor(getColor(female ? R.color.clay : R.color.paper));
        autoFemale.setTextColor(getColor(female ? R.color.bone : R.color.ink));
        autoMale.setBackgroundColor(getColor(female ? R.color.paper : R.color.clay));
        autoMale.setTextColor(getColor(female ? R.color.ink : R.color.bone));
    }

    private void paintRandomToggle() {
        autoRandomToggle.setText(autoRandom ? R.string.auto_random_on : R.string.auto_random_off);
    }

    private void pickLanguage() {
        String[] items = AutoIdentity.LANGUAGES;
        int current = 0;
        String value = autoLanguage.getText().toString();
        for (int i = 0; i < items.length; i++) {
            if (items[i].equals(value)) {
                current = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.auto_language)
                .setSingleChoiceItems(items, current, (dialog, which) -> {
                    autoLanguage.setText(items[which]);
                    dialog.dismiss();
                })
                .show();
    }

    private void restoreAutoPrefs() {
        sex = prefs.getString(KEY_SEX, "1");
        autoRandom = prefs.getBoolean(KEY_RANDOM, false);
        autoFirst.setText(prefs.getString(KEY_FIRST, ""));
        autoLast.setText(prefs.getString(KEY_LAST, ""));
        autoPassword.setText(prefs.getString(KEY_PASSWORD, ""));
        autoDay.setText(prefs.getString(KEY_DAY, ""));
        autoMonth.setText(prefs.getString(KEY_MONTH, ""));
        autoYear.setText(prefs.getString(KEY_YEAR, ""));
        autoLanguage.setText(prefs.getString(KEY_LANGUAGE, getString(R.string.auto_language_default)));
        paintRandomToggle();
        paintGender();
        if (autoFirst.getText().toString().isEmpty()) {
            fillFields(AutoIdentity.random());
            paintGender();
        }
    }

    private void fillFields(AutoIdentity id) {
        autoFirst.setText(id.first);
        autoLast.setText(id.last);
        autoPassword.setText(id.password);
        autoDay.setText(id.day);
        autoMonth.setText(id.month);
        autoYear.setText(id.year);
        sex = id.sex;
        autoLanguage.setText(id.language);
    }

    private AutoIdentity collectIdentity() {
        AutoIdentity id = new AutoIdentity();
        id.first = AutoIdentity.capitalize(autoFirst.getText().toString());
        id.last = AutoIdentity.capitalize(autoLast.getText().toString());
        id.password = autoPassword.getText().toString().trim();
        id.day = autoDay.getText().toString().trim();
        id.month = autoMonth.getText().toString().trim();
        id.year = autoYear.getText().toString().trim();
        id.sex = sex;
        id.language = autoLanguage.getText().toString();
        if (id.first.isEmpty()) {
            id.first = "Marilyn";
        }
        if (id.last.isEmpty()) {
            id.last = "Oconnell";
        }
        if (id.password.isEmpty()) {
            id.password = AutoIdentity.defaultPassword(id.first);
        }
        if (id.day.isEmpty()) {
            id.day = "13";
        }
        if (id.month.isEmpty()) {
            id.month = "1";
        }
        if (id.year.isEmpty()) {
            id.year = "1989";
        }
        return id;
    }

    private void saveAndStart() {
        AutoIdentity id = collectIdentity();
        prefs.edit()
                .putString(KEY_FIRST, id.first)
                .putString(KEY_LAST, id.last)
                .putString(KEY_PASSWORD, id.password)
                .putString(KEY_DAY, id.day)
                .putString(KEY_MONTH, id.month)
                .putString(KEY_YEAR, id.year)
                .putString(KEY_SEX, id.sex)
                .putString(KEY_LANGUAGE, id.language)
                .apply();
        closeAutoPanel();
        hideKeyboard();
        editorPanel.setVisibility(View.GONE);
        editorRule.setVisibility(View.GONE);
        autoEmail.setText(getString(R.string.auto_email_pending));
        autoStage.setText(getString(R.string.auto_stage_idle));
        autoStatusChip.setText(R.string.auto_idle);
        CookieManager jar = CookieManager.getInstance();
        jar.removeAllCookies(removed -> {
            jar.flush();
            web.clearCache(true);
            mobileUa = web.getSettings().getUserAgentString();
            web.getSettings().setUserAgentString(DESKTOP_UA);
            autoCreator.start(web, id, this);
        });
    }

    // ---------- AutoCreator.Listener ----------

    @Override
    public void onStage(String stage, boolean bad) {
        autoStage.setText(stage);
        autoStage.setTextColor(getColor(bad ? R.color.clay : R.color.muted));
        autoStatusChip.setText(bad ? "error" : "running");
        setStatus(stage, bad);
    }

    @Override
    public void onTempMail(String email) {
        autoEmail.setText(email);
        prefs.edit().putString("auto_email_hint", email).apply();
    }

    @Override
    public void onCode(String code) {
        setStatus("code " + code, false);
    }

    @Override
    public void onLanded() {
        restoreUa();
        autoStatusChip.setText("done");
        exportCookies();
        String completed = mergeCookies(
                CookieManager.getInstance().getCookie(FACEBOOK_URL),
                CookieManager.getInstance().getCookie("https://mbasic.facebook.com/"),
                CookieManager.getInstance().getCookie(MESSENGER_URL));
        if (!completed.isEmpty()) {
            cookieInput.setText(completed);
            prefs.edit().putString(KEY_COOKIE, completed).apply();
        }
        setStatus("account created · session loaded", false);
    }

    @Override
    public void onFailed(String reason) {
        restoreUa();
        autoStatusChip.setText(reason.length() > 28 ? reason.substring(0, 28) : reason);
        setStatus(reason, true);
    }

    private void restoreUa() {
        if (!mobileUa.isEmpty()) {
            web.getSettings().setUserAgentString(mobileUa);
        }
    }

    // ---------- existing webview plumbing ----------

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception ignored) {
        }
    }

    // window.open has no popup target here, so route it into the main frame
    private void installWindowOpenShim(WebView view) {
        view.evaluateJavascript(
                "(function(){try{if(window.__fbviewShim)return;window.__fbviewShim=true;"
                        + "var original=window.open;"
                        + "window.open=function(u){if(u){window.location.href=u;return window;}"
                        + "return original.apply(window,arguments);};}catch(e){}})();",
                null);
    }

    private void toggleEditor() {
        boolean show = editorPanel.getVisibility() != View.VISIBLE;
        editorPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        editorRule.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            hideKeyboard();
        }
    }

    private void hideEditor() {
        editorPanel.setVisibility(View.GONE);
        editorRule.setVisibility(View.GONE);
    }

    private void applyAndLoad() {
        hideKeyboard();
        hideEditor();
        String raw = cookieInput.getText().toString().trim();
        if (raw.isEmpty()) {
            setStatus("paste a cookie first", true);
            return;
        }
        List<Cookie> parsed;
        try {
            parsed = parse(raw);
        } catch (Exception exc) {
            setStatus("bad cookie format", true);
            return;
        }
        if (parsed.isEmpty()) {
            setStatus("no cookies found", true);
            return;
        }

        String userId = "";
        boolean hasXs = false;
        for (Cookie cookie : parsed) {
            if (!cookie.forFacebook()) {
                continue;
            }
            if (cookie.name.equals("c_user")) {
                userId = cookie.value;
            }
            if (cookie.name.equals("xs")) {
                hasXs = true;
            }
        }
        if (userId.isEmpty() || !hasXs) {
            setStatus("need c_user and xs", true);
            return;
        }

        final String uid = userId;
        prefs.edit().putString(KEY_COOKIE, raw).apply();
        CookieManager manager = CookieManager.getInstance();
        manager.removeAllCookies(removed -> {
            manager.flush();
            for (Cookie cookie : parsed) {
                manager.setCookie(
                        cookie.forMessenger() ? MESSENGER_URL : FACEBOOK_URL,
                        cookie.toHeader());
            }
            manager.flush();
            new Handler(Looper.getMainLooper()).postDelayed(() -> startSession(uid), 350);
        });
    }

    private void startSession(String uid) {
        CookieManager manager = CookieManager.getInstance();
        String jar = manager.getCookie(FACEBOOK_URL);
        if (jar == null || !jar.contains("c_user=") || !jar.contains("xs=")) {
            setStatus("webview refused the cookie", true);
            return;
        }
        pendingUid = uid;
        pendingSession = true;
        setStatus("loading uid " + uid, false);
        web.stopLoading();
        web.clearHistory();
        web.loadUrl(HOME);
    }

    private void reloadPage() {
        String current = web.getUrl();
        if (current == null || current.startsWith("about:")) {
            web.loadUrl(HOME);
        } else {
            web.reload();
        }
    }

    private void exportCookies() {
        String merged = mergeCookies(
                CookieManager.getInstance().getCookie(FACEBOOK_URL),
                CookieManager.getInstance().getCookie("https://mbasic.facebook.com/"),
                CookieManager.getInstance().getCookie(MESSENGER_URL));
        if (merged.isEmpty()) {
            setStatus("nothing to export", true);
            return;
        }
        cookieInput.setText(merged);
        prefs.edit().putString(KEY_COOKIE, merged).apply();
        setStatus("cookies exported to the field", false);
    }

    private String mergeCookies(String... headers) {
        Map<String, String> merged = new LinkedHashMap<>();
        for (String header : headers) {
            if (header == null) {
                continue;
            }
            for (String part : header.split(";")) {
                String piece = part.trim();
                int split = piece.indexOf('=');
                if (split <= 0) {
                    continue;
                }
                merged.put(piece.substring(0, split).trim(), piece.substring(split + 1).trim());
            }
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : merged.entrySet()) {
            if (out.length() > 0) {
                out.append("; ");
            }
            out.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return out.toString();
    }

    private void clearSession() {
        CookieManager manager = CookieManager.getInstance();
        manager.removeAllCookies(null);
        manager.flush();
        WebStorage.getInstance().deleteAllData();
        web.clearCache(true);
        web.clearHistory();
        web.loadUrl("about:blank");
        cookieInput.setText("");
        pendingSession = false;
        pendingUid = "";
        prefs.edit().remove(KEY_COOKIE).apply();
        setStatus("cleared", false);
    }

    private void setStatus(String text, boolean bad) {
        statusText.setText(text);
        statusText.setTextColor(getColor(bad ? R.color.clay : R.color.muted));
    }

    private void hideKeyboard() {
        InputMethodManager manager =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(cookieInput.getWindowToken(), 0);
        }
    }

    private List<Cookie> parse(String raw) throws Exception {
        cookies.clear();
        Map<String, Cookie> unique = new LinkedHashMap<>();
        if (raw.startsWith("[")) {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                addCookie(unique, fromJson(array.getJSONObject(i)));
            }
        } else if (raw.startsWith("{")) {
            JSONObject object = new JSONObject(raw);
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.get(key);
                if (value instanceof JSONObject) {
                    addCookie(unique, fromJson((JSONObject) value));
                } else if (value != null) {
                    addCookie(unique, new Cookie(key, String.valueOf(value), ".facebook.com", "/",
                            true, false, 0));
                }
            }
        } else {
            String normalized = raw.replace('\n', ';').replace('\r', ';');
            for (String part : normalized.split(";")) {
                String piece = part.trim();
                if (piece.isEmpty()) {
                    continue;
                }
                int split = piece.indexOf('=');
                if (split <= 0) {
                    continue;
                }
                String key = piece.substring(0, split).trim();
                String value = piece.substring(split + 1).trim();
                addCookie(unique, new Cookie(key, value, ".facebook.com", "/", true, false, 0));
            }
        }
        cookies.addAll(unique.values());
        return cookies;
    }

    private Cookie fromJson(JSONObject item) {
        String name = item.optString("name", "");
        String value = item.optString("value", "");
        String domain = item.optString("domain", ".facebook.com");
        String path = item.optString("path", "/");
        boolean secure = item.optBoolean("secure", true);
        boolean httpOnly = item.optBoolean("httpOnly", item.optBoolean("httponly", false));
        long expires = item.optLong("expires", item.optLong("expiry", 0));
        if (expires < 0 || expires > 9999999999999L) {
            expires = 0;
        } else if (expires > 0 && expires < 100000000000L) {
            expires *= 1000; // selenium and fbforge store expiry in seconds
        }
        return new Cookie(name, value, domain, path, secure, httpOnly, expires);
    }

    private void addCookie(Map<String, Cookie> unique, Cookie cookie) {
        if (cookie == null) {
            return;
        }
        Cookie clean = cookie.sanitized();
        if (clean == null) {
            return;
        }
        unique.put(clean.name + "|" + clean.domain, clean);
    }

    private static final class Cookie {
        final String name;
        final String value;
        final String domain;
        final String path;
        final boolean secure;
        final boolean httpOnly;
        final long expires;

        Cookie(String name, String value, String domain, String path,
               boolean secure, boolean httpOnly, long expires) {
            this.name = name == null ? "" : name.trim();
            this.value = value == null ? "" : value.trim();
            this.domain = domain == null ? "" : domain.trim();
            this.path = path == null || path.isEmpty() ? "/" : path.trim();
            this.secure = secure;
            this.httpOnly = httpOnly;
            this.expires = expires;
        }

        Cookie sanitized() {
            if (name.isEmpty() || value.isEmpty() || !name.matches("[A-Za-z0-9_\\-]+")) {
                return null;
            }
            String lower = name.toLowerCase(Locale.US);
            if (lower.equals("path") || lower.equals("domain") || lower.equals("expires")
                    || lower.equals("max-age") || lower.equals("secure")
                    || lower.equals("httponly") || lower.equals("samesite")
                    || lower.equals("priority") || lower.equals("version")) {
                return null;
            }
            if (!forFacebook() && !forMessenger()) {
                return null;
            }
            return new Cookie(name, value,
                    forMessenger() ? ".messenger.com" : ".facebook.com",
                    path, secure, httpOnly, expires);
        }

        boolean forFacebook() {
            return domain.contains("facebook.com") || domain.contains("fb.com");
        }

        boolean forMessenger() {
            return domain.contains("messenger.com");
        }

        String toHeader() {
            StringBuilder out = new StringBuilder();
            out.append(name).append('=').append(value);
            out.append("; Path=").append(path);
            if (!domain.isEmpty()) {
                out.append("; Domain=").append(domain);
            }
            if (secure) {
                out.append("; Secure");
            }
            if (expires > 0) {
                long now = System.currentTimeMillis();
                if (expires > now + 1000) {
                    SimpleDateFormat format =
                            new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US);
                    format.setTimeZone(TimeZone.getTimeZone("GMT"));
                    out.append("; Expires=").append(format.format(new Date(expires)));
                }
            }
            return out.toString();
        }
    }

    @Override
    public void onBackPressed() {
        if (autoPanel.getVisibility() == View.VISIBLE) {
            closeAutoPanel();
            return;
        }
        if (web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (autoCreator != null) {
            autoCreator.destroy();
        }
        if (web != null) {
            web.destroy();
        }
        super.onDestroy();
    }
}
