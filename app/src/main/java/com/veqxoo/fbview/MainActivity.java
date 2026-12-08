package com.veqxoo.fbview;

import android.app.Activity;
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

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class MainActivity extends Activity {

    private static final String HOME = "https://www.facebook.com/";
    private static final String PREFS = "fbview";
    private static final String KEY_COOKIE = "cookie";
    private static final String[] HOSTS = {
            "https://www.facebook.com",
            "https://m.facebook.com",
            "https://mbasic.facebook.com",
            "https://web.facebook.com"
    };
    private static final String[] MESSENGER_HOSTS = {
            "https://www.messenger.com",
            "https://m.messenger.com"
    };

    private WebView web;
    private EditText cookieInput;
    private TextView statusText;
    private View editorPanel;
    private View editorRule;

    private final List<String[]> cookies = new ArrayList<>();
    private boolean pendingSession = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);

        web = findViewById(R.id.webView);
        cookieInput = findViewById(R.id.cookieInput);
        statusText = findViewById(R.id.statusText);
        editorPanel = findViewById(R.id.editorPanel);
        editorRule = findViewById(R.id.editorRule);

        CookieManager manager = CookieManager.getInstance();
        manager.setAcceptCookie(true);
        manager.setAcceptThirdPartyCookies(web, true);

        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        settings.setUserAgentString(settings.getUserAgentString().replace("; wv", "").replace(" wv", ""));

        web.setBackgroundColor(Color.rgb(242, 235, 221));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if (scheme != null && !scheme.equals("http") && !scheme.equals("https")) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                String lower = url == null ? "" : url.toLowerCase();
                boolean confirm = lower.contains("confirmemail") || lower.contains("confirm_email");
                boolean login = lower.contains("/login") || lower.contains("checkpoint") || lower.contains("two_step");
                if (confirm) {
                    setStatus("email confirmation required", true);
                    pendingSession = false;
                } else if (login) {
                    if (pendingSession) {
                        setStatus("cookie rejected · session needs verification", true);
                    }
                    pendingSession = false;
                } else if (pendingSession && (lower.startsWith("https://mbasic.facebook.com")
                        || lower.startsWith("https://www.facebook.com")
                        || lower.startsWith("https://m.facebook.com"))) {
                    setStatus("session loaded", false);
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

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        cookieInput.setText(prefs.getString(KEY_COOKIE, ""));

        findViewById(R.id.loadButton).setOnClickListener(v -> applyAndLoad());
        findViewById(R.id.clearButton).setOnClickListener(v -> clearSession());
        findViewById(R.id.sessionToggle).setOnClickListener(v -> toggleEditor());

        if (!cookieInput.getText().toString().trim().isEmpty()) {
            applyAndLoad();
        } else {
            setStatus("paste a cookie", false);
        }
    }

    private void toggleEditor() {
        boolean show = editorPanel.getVisibility() != View.VISIBLE;
        editorPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        editorRule.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            hideKeyboard();
        }
    }

    private void applyAndLoad() {
        hideKeyboard();
        String raw = cookieInput.getText().toString().trim();
        if (raw.isEmpty()) {
            setStatus("paste a cookie first", true);
            return;
        }
        List<String[]> parsed;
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
        for (String[] pair : parsed) {
            if (pair[0].equals("c_user")) {
                userId = pair[1];
            }
            if (pair[0].equals("xs")) {
                hasXs = true;
            }
        }
        if (userId.isEmpty() || !hasXs) {
            setStatus("need c_user and xs", true);
            return;
        }

        final String uid = userId;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_COOKIE, raw).apply();
        CookieManager manager = CookieManager.getInstance();
        manager.removeAllCookies(removed -> {
            manager.flush();
            for (String[] pair : parsed) {
                String name = pair[0];
                String value = pair[1];
                String domain = pair.length > 2 ? pair[2] : ".facebook.com";
                String[] targets = domain.contains("messenger.com") ? MESSENGER_HOSTS : HOSTS;
                for (String host : targets) {
                    manager.setCookie(host, name + "=" + value + "; Path=/; Secure");
                }
            }
            manager.flush();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                String jar = manager.getCookie("https://www.facebook.com");
                if (jar == null || !jar.contains("c_user=")) {
                    setStatus("webview refused the cookie", true);
                    return;
                }
                setStatus("loading uid " + uid, false);
                pendingSession = true;
                web.stopLoading();
                web.clearHistory();
                web.loadUrl(HOME);
            }, 350);
        });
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
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_COOKIE).apply();
        setStatus("cleared", false);
    }

    private void setStatus(String text, boolean bad) {
        statusText.setText(text);
        statusText.setTextColor(getColor(bad ? R.color.clay : R.color.muted));
    }

    private void hideKeyboard() {
        InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(cookieInput.getWindowToken(), 0);
        }
    }

    private List<String[]> parse(String raw) throws Exception {
        cookies.clear();
        if (raw.startsWith("[")) {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                addJsonCookie(item);
            }
        } else if (raw.startsWith("{")) {
            JSONObject object = new JSONObject(raw);
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.get(key);
                if (value instanceof JSONObject) {
                    addJsonCookie((JSONObject) value);
                } else if (value != null) {
                    add(key, String.valueOf(value), domainOf(null));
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
                add(key, value, ".facebook.com");
            }
        }
        return cookies;
    }

    private void addJsonCookie(JSONObject item) {
        String name = item.optString("name", "");
        String value = item.optString("value", "");
        String domain = item.optString("domain", null);
        add(name, value, domainOf(domain));
    }

    private void add(String name, String value, String domain) {
        if (name == null || value == null) {
            return;
        }
        String key = name.trim();
        if (!key.matches("[A-Za-z0-9_\\-]+")) {
            return;
        }
        String lower = key.toLowerCase();
        if (lower.equals("path") || lower.equals("domain") || lower.equals("expires")
                || lower.equals("max-age") || lower.equals("secure") || lower.equals("httponly")
                || lower.equals("samesite") || lower.equals("priority") || lower.equals("version")) {
            return;
        }
        cookies.add(new String[]{key, value.trim(), domain});
    }

    private String domainOf(String domain) {
        if (domain == null || domain.trim().isEmpty()) {
            return ".facebook.com";
        }
        String clean = domain.trim();
        if (clean.contains("facebook.com")) {
            return ".facebook.com";
        }
        if (clean.contains("messenger.com")) {
            return ".messenger.com";
        }
        return clean.startsWith(".") ? clean : "." + clean;
    }

    @Override
    public void onBackPressed() {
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
}
