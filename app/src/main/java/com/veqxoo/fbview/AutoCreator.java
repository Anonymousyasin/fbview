package com.veqxoo.fbview;

import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebView;

import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

// Drives the Facebook signup flow inside the WebView, mirroring fbforge/runner.py:
// fill form -> submit -> detect state -> read temp-mail OTP -> enter code -> capture session.
public final class AutoCreator {

    public interface Listener {
        void onStage(String stage, boolean bad);

        void onTempMail(String email);

        void onCode(String code);

        void onLanded();

        void onFailed(String reason);
    }

    private enum State {
        IDLE, LOADING, FILLING, SUBMITTED, WAITING_CODE, ENTERING_CODE, LANDED, FAILED
    }

    private static final String WWW_URL = "https://www.facebook.com/r.php?locale=";
    private static final String MBASIC_URL = "https://mbasic.facebook.com/reg/";
    private static final long CODE_TIMEOUT_MS = 240_000L;
    private static final long OVERALL_TIMEOUT_MS = 420_000L;
    private static final int OTP_ATTEMPTS = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService mailer = Executors.newSingleThreadExecutor();
    private final AtomicBoolean alive = new AtomicBoolean(true);

    private WebView web;
    private Listener listener;
    private AutoIdentity identity;
    private TempMail.Box box;
    private State state = State.IDLE;
    private long startedAt = 0;
    private int otpAttempts = 0;
    private int steps = 0;
    private int gateTries = 0;
    private boolean triedMbasic = false;
    private boolean waitingFinish = false;

    public boolean isRunning() {
        return state != State.IDLE && state != State.LANDED && state != State.FAILED;
    }

    public AutoIdentity identity() {
        return identity;
    }

    public String email() {
        return box == null ? "" : box.email;
    }

    public void start(WebView web, AutoIdentity identity, Listener listener) {
        this.web = web;
        this.identity = identity;
        this.listener = listener;
        this.box = null;
        this.otpAttempts = 0;
        this.steps = 0;
        this.gateTries = 0;
        this.triedMbasic = false;
        this.startedAt = System.currentTimeMillis();
        stage("creating temp mail...", false);
        state = State.LOADING;
        mailer.submit(() -> {
            try {
                TempMail.Box created = TempMail.create();
                main.post(() -> {
                    if (!alive.get()) {
                        return;
                    }
                    box = created;
                    listener.onTempMail(created.email);
                    stage("mailbox " + created.email, false);
                    loadSignup();
                });
            } catch (Exception exc) {
                main.post(() -> fail("temp mail: " + exc.getMessage()));
            }
        });
    }

    public void stop() {
        state = State.IDLE;
    }

    public void destroy() {
        alive.set(false);
        state = State.IDLE;
        mailer.shutdownNow();
    }

    private void loadSignup() {
        if (!alive.get()) {
            return;
        }
        state = State.LOADING;
        waitingFinish = true;
        String url = WWW_URL + identity.locale();
        stage("loading signup form", false);
        web.loadUrl(url);
    }

    public void onPageFinished(String url) {
        if (!alive.get() || !waitingFinish) {
            return;
        }
        waitingFinish = false;
        String lower = url == null ? "" : url.toLowerCase(Locale.US);
        main.postDelayed(() -> {
            if (!alive.get()) {
                return;
            }
            switch (state) {
                case LOADING:
                    if (lower.contains("/reg") || lower.contains("r.php")
                            || lower.contains("signup") || lower.contains("register")) {
                        beginPage();
                    } else {
                        checkState();
                    }
                    break;
                case SUBMITTED:
                case ENTERING_CODE:
                    checkState();
                    break;
                default:
                    break;
            }
        }, 700);
    }

    private void beginPage() {
        web.evaluateJavascript(PROBE_JS, value -> {
            if (!alive.get()) {
                return;
            }
            JSONObject probe = parse(value);
            if (probe.optBoolean("getStarted", false)) {
                openGate();
                return;
            }
            fillForm();
        });
    }

    private void openGate() {
        if (gateTries >= 4) {
            fail("signup gate stuck");
            return;
        }
        gateTries++;
        if (gateTries == 1) {
            stage("opening signup 1", false);
            web.evaluateJavascript(CLICK_GET_STARTED_JS, value -> {
                String href = "";
                try {
                    if (value != null && value.startsWith("\"")) {
                        href = (String) new org.json.JSONTokener(value).nextValue();
                    }
                } catch (Exception ignored) {
                }
                if (href.startsWith("http") && href.contains("facebook.com")) {
                    waitingFinish = true;
                    web.loadUrl(href);
                } else {
                    waitingFinish = true;
                    main.postDelayed(() -> {
                        if (alive.get()) {
                            waitingFinish = false;
                            checkState();
                        }
                    }, 3500);
                }
            });
            return;
        }
        String url;
        if (gateTries == 2) {
            url = MBASIC_URL + "?locale=" + identity.locale();
        } else if (gateTries == 3) {
            url = "https://m.facebook.com/reg/";
        } else {
            url = "https://www.facebook.com/reg/";
        }
        stage("opening signup " + gateTries, false);
        waitingFinish = true;
        state = State.LOADING;
        web.loadUrl(url);
    }

    private void fillForm() {
        state = State.FILLING;
        stage("filling identity", false);
        web.evaluateJavascript(fillWithMail(identity), value -> {
            if (!alive.get()) {
                return;
            }
            JSONObject result = parse(value);
            String missing = result.optString("missing", "");
            boolean anyFilled = result.optJSONArray("filled") != null
                    && result.optJSONArray("filled").length() > 0;
            if (!anyFilled && !triedMbasic) {
                triedMbasic = true;
                state = State.LOADING;
                waitingFinish = true;
                stage("retrying on mbasic", false);
                web.loadUrl(MBASIC_URL + "?locale=" + identity.locale());
                return;
            }
            if (!anyFilled) {
                fail("signup form unavailable: " + missing);
                return;
            }
            web.evaluateJavascript(SELECT_DOB_JS(identity), dobValue -> {
                if (!alive.get()) {
                    return;
                }
                web.evaluateJavascript(CLICK_SEX_JS(identity.sex), sexValue -> {
                    if (!alive.get()) {
                        return;
                    }
                    submit();
                });
            });
        });
    }

    private void submit() {
        stage("submitting form", false);
        web.evaluateJavascript(SUBMIT_JS, value -> {
            if (!alive.get()) {
                return;
            }
            state = State.SUBMITTED;
            waitingFinish = true;
            main.postDelayed(() -> {
                if (alive.get() && state == State.SUBMITTED) {
                    waitingFinish = false;
                    checkState();
                }
            }, 4000);
        });
    }

    private void checkState() {
        if (!alive.get()) {
            return;
        }
        if (landed()) {
            succeed();
            return;
        }
        if (System.currentTimeMillis() - startedAt > OVERALL_TIMEOUT_MS) {
            fail("timeout");
            return;
        }
        web.evaluateJavascript(PROBE_JS, value -> {
            if (!alive.get()) {
                return;
            }
            JSONObject probe = parse(value);
            String url = probe.optString("url", "").toLowerCase(Locale.US);
            boolean code = probe.optBoolean("code", false);
            boolean checkpoint = probe.optBoolean("checkpoint", false)
                    || url.contains("checkpoint");
            boolean captcha = probe.optBoolean("captcha", false);
            if (code || url.contains("confirmemail") || url.contains("confirm_email")
                    || url.contains("two_step") || url.contains("two_factor")) {
                if (state == State.WAITING_CODE) {
                    return;
                }
                if (otpAttempts >= OTP_ATTEMPTS) {
                    fail("otp rejected");
                    return;
                }
                otpAttempts++;
                requestCode();
                return;
            }
            if (checkpoint) {
                stage("checkpoint: identity verification", true);
                fail("checkpoint");
                return;
            }
            if (captcha) {
                fail("captcha blocked");
                return;
            }
            if (probe.optBoolean("error", false)) {
                fail("form error: " + probe.optString("alert", ""));
                return;
            }
            if (probe.optBoolean("getStarted", false)) {
                openGate();
                return;
            }
            if (state == State.SUBMITTED) {
                boolean hasForm = probe.optBoolean("form", false);
                if (hasForm) {
                    if (steps >= 6) {
                        fail("form stuck · fields not accepted");
                        return;
                    }
                    steps++;
                    stage("next step " + steps, false);
                    fillForm();
                    return;
                }
                stage("waiting for facebook", false);
                main.postDelayed(this::checkState, 2500);
            }
        });
    }

    private void requestCode() {
        state = State.WAITING_CODE;
        stage("waiting for email code", false);
        if (box == null) {
            fail("no mailbox");
            return;
        }
        final String mailbox = box.email;
        mailer.submit(() -> {
            String code = TempMail.readCode(box, CODE_TIMEOUT_MS);
            main.post(() -> {
                if (!alive.get() || state != State.WAITING_CODE) {
                    return;
                }
                if (code == null || code.isEmpty()) {
                    fail("no code arrived for " + mailbox);
                    return;
                }
                listener.onCode(code);
                enterCode(code);
            });
        });
    }

    private void enterCode(String code) {
        state = State.ENTERING_CODE;
        stage("entering code " + code, false);
        web.evaluateJavascript(FILL_OTP_JS(code), value -> {
            if (!alive.get()) {
                return;
            }
            state = State.SUBMITTED;
            waitingFinish = true;
            main.postDelayed(() -> {
                if (alive.get() && state == State.SUBMITTED) {
                    waitingFinish = false;
                    checkState();
                }
            }, 3000);
        });
    }

    private boolean landed() {
        try {
            String jar = CookieManager.getInstance().getCookie("https://www.facebook.com/");
            return jar != null && jar.contains("c_user=");
        } catch (Exception exc) {
            return false;
        }
    }

    private void succeed() {
        if (state == State.LANDED) {
            return;
        }
        state = State.LANDED;
        waitingFinish = false;
        stage("account created", false);
        listener.onLanded();
    }

    private void fail(String reason) {
        if (state == State.FAILED || state == State.LANDED) {
            return;
        }
        state = State.FAILED;
        waitingFinish = false;
        stage(reason, true);
        listener.onFailed(reason);
    }

    private void stage(String text, boolean bad) {
        if (listener != null) {
            listener.onStage(text, bad);
        }
    }

    private static JSONObject parse(String value) {
        try {
            if (value == null) {
                return new JSONObject();
            }
            String trimmed = value.trim();
            if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                trimmed = new org.json.JSONTokener(trimmed).nextValue().toString();
            }
            if (trimmed.startsWith("{")) {
                return new JSONObject(trimmed);
            }
        } catch (Exception ignored) {
        }
        return new JSONObject();
    }

    // ---------- injected scripts (ported from fbforge/stealth.py) ----------

    private static String js(String value) {
        return JSONObject.quote(value == null ? "" : value);
    }

    private static String FILL_JS(AutoIdentity id) {
        return "(() => {"
                + "const payload = {first:" + js(id.first) + ",last:" + js(id.last)
                + ",email:" + js("__EMAIL__") + ",email2:" + js("__EMAIL__")
                + ",password:" + js(id.password) + "};"
                + "const vis = (e) => !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length);"
                + "const usable = (e) => vis(e) && !e.disabled && !e.readOnly;"
                + "const findFirst = (selectors) => {for (const sel of selectors) {let list = [];"
                + "try { list = [...document.querySelectorAll(sel)]; } catch (e) { continue; }"
                + "const hit = list.find(usable); if (hit) return hit;} return null;};"
                + "const setValue = (el, value) => {if (!el) return false; try { el.focus(); } catch (e) {}"
                + "if (el.isContentEditable) {el.textContent = value; el.dispatchEvent(new InputEvent('input', {bubbles:true,inputType:'insertText',data:value})); return el.textContent === value;}"
                + "const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;"
                + "const desc = Object.getOwnPropertyDescriptor(proto, 'value');"
                + "if (desc && desc.set) desc.set.call(el, value); else el.value = value;"
                + "el.dispatchEvent(new InputEvent('input', {bubbles:true,inputType:'insertText',data:value}));"
                + "el.dispatchEvent(new Event('change', {bubbles:true}));"
                + "try { el.dispatchEvent(new FocusEvent('blur', {bubbles:true})); } catch (e) {}"
                + "return el.value === value;};"
                + "const result = {filled: [], missing: []};"
                + "const assign = (name, value, selectors) => {if (!value) return; const el = findFirst(selectors);"
                + "if (!el) return; if (setValue(el, value)) result.filled.push(name); else result.missing.push(name);};"
                + "assign('first', payload.first, ['input[autocomplete=\"given-name\"]','input[name=\"firstname\"]','input[aria-label*=\"First name\" i]','input[id*=\"firstname\" i]']);"
                + "assign('last', payload.last, ['input[autocomplete=\"family-name\"]','input[name=\"lastname\"]','input[aria-label*=\"Last name\" i]','input[id*=\"lastname\" i]']);"
                + "let contact = findFirst(['input[autocomplete=\"email\"]','input[name=\"reg_email__\"]','input[aria-label*=\"Mobile number\" i]','input[aria-label*=\"Email\" i]','input[aria-label*=\"Mobile\" i]']);"
                + "if (!contact) {const listed = [...document.querySelectorAll('input')].filter((e) => {if (!usable(e)) return false; const t = (e.getAttribute('type') || '').toLowerCase(); return t === '' || t === 'text' || t === 'email' || t === 'tel';});"
                + "contact = listed.find((e) => /email|mobile|phone|number/i.test((e.getAttribute('aria-label') || '') + ' ' + (e.getAttribute('placeholder') || '') + ' ' + (e.name || ''))) || null;}"
                + "if (contact) { if (setValue(contact, payload.email)) result.filled.push('email'); else result.missing.push('email'); } else result.missing.push('email');"
                + "const confirm = findFirst(['input[name=\"reg_email_confirmation__\"]','input[aria-label*=\"Confirm\" i]','input[aria-label*=\"Re-enter\" i]']);"
                + "if (confirm) { if (setValue(confirm, payload.email2)) result.filled.push('email2'); else result.missing.push('email2'); }"
                + "let password = findFirst(['input[autocomplete=\"new-password\"]','input[name=\"reg_passwd__\"]','input[type=\"password\"]']);"
                + "if (!password) password = [...document.querySelectorAll('input[type=\"password\"]')].find(usable) || null;"
                + "if (password) { if (setValue(password, payload.password)) result.filled.push('password'); else result.missing.push('password'); } else result.missing.push('password');"
                + "if (result.missing.includes('first') || result.missing.includes('last')) {"
                + "const textish = [...document.querySelectorAll('input')].filter((e) => usable(e) && (e.getAttribute('type') || 'text').toLowerCase() === 'text' && !(e.value || '').trim());"
                + "if (result.missing.includes('first') && textish.length) { if (setValue(textish[0], payload.first)) result.filled.push('first'); }"
                + "if (result.missing.includes('last')) { const rest = textish.filter((e) => !(e.value || '').trim()); if (rest.length) { if (setValue(rest[0], payload.last)) result.filled.push('last'); } }"
                + "}"
                + "return JSON.stringify(result);})()";
    }

    private static String SELECT_DOB_JS(AutoIdentity id) {
        return "(() => {"
                + "const id = {day:" + js(id.day) + ",month:" + js(id.month) + ",year:" + js(id.year) + ",sex:" + js(id.sex) + "};"
                + "const vis = (e) => !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length);"
                + "const fire = (el) => {el.dispatchEvent(new Event('input', {bubbles:true})); el.dispatchEvent(new Event('change', {bubbles:true}));};"
                + "const setter = (el, value) => {const desc = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value');"
                + "if (desc && desc.set) desc.set.call(el, value); else el.value = value; fire(el); return el.value === value;};"
                + "const out = {day:false, month:false, year:false, sex:false};"
                + "const months = ['january','february','march','april','may','june','july','august','september','october','november','december'];"
                + "const female = /female|fem|mujer|mulher|femme|frau|donna|kobieta|жен|kadın|nữ|หญิง|女性|여성|মহিলা|wanita|perempuan|femenino|feminino/i;"
                + "const male = /male|masc|hombre|homen|homme|mann|uomo|mężczy|муж|erkek|nam|ชาย|男性|남성|পুরুষ|pria|laki|masculino/i;"
                + "const pickByText = (el, wanted) => {const opts = [...el.options];"
                + "let hit = opts.find((o) => (o.textContent || '').trim() === wanted);"
                + "if (!hit) hit = opts.find((o) => (o.textContent || '').trim().toLowerCase().startsWith(wanted.toLowerCase()));"
                + "if (hit) return setter(el, hit.value); return false;};"
                + "for (const el of [...document.querySelectorAll('select')].filter(vis)) {"
                + "const opts = [...el.options].map((o) => (o.textContent || '').trim());"
                + "const vals = [...el.options].map((o) => o.value);"
                + "const count = opts.length;"
                + "const yearLike = opts.filter((t) => /^(19|20)\\d{2}$/.test(t)).length;"
                + "if (!out.year && (yearLike > 10 || vals.includes(id.year) || opts.some((t) => t.includes(id.year)))) {out.year = pickByText(el, id.year) || setter(el, id.year); continue;}"
                + "if (!out.month && (count === 12 || count === 13) && !opts.some((t) => /^\\d{1,2}$/.test(t))) {"
                + "const name = months[(parseInt(id.month, 10) || 1) - 1];"
                + "const idx = count - 12 + ((parseInt(id.month, 10) || 1) - 1);"
                + "out.month = pickByText(el, name) || pickByText(el, name.slice(0, 3)) || setter(el, vals[idx]);"
                + "continue;}"
                + "if (!out.day && count >= 28 && count <= 32) {"
                + "const day = parseInt(id.day, 10) || 1;"
                + "out.day = pickByText(el, String(day)) || setter(el, opts.length > 31 ? String(day) : String(day - 1));"
                + "continue;}"
                + "if (!out.sex && count <= 4) {"
                + "const wantF = id.sex === '1';"
                + "let idx = -1;"
                + "opts.forEach((t, i) => {if ((wantF && female.test(t)) || (!wantF && male.test(t))) idx = i;});"
                + "if (idx < 0 && count >= 3) idx = wantF ? 1 : 2;"
                + "if (idx < 0) idx = wantF ? 0 : 1;"
                + "if (opts[idx]) out.sex = setter(el, vals[idx]);"
                + "}}"
                + "const sexValue = id.sex;"
                + "const radio = document.querySelector('input[name=\"sex\"][value=\"' + sexValue + '\"]');"
                + "if (radio && !radio.checked) { radio.click(); out.sex = true; }"
                + "if (!out.sex) {const label = sexValue === '1' ? 'Female' : 'Male';"
                + "const hit = [...document.querySelectorAll('label, span')].find((e) => vis(e) && (e.innerText || '').trim().toLowerCase() === label.toLowerCase());"
                + "if (hit) { hit.click(); out.sex = true; }}"
                + "return JSON.stringify(out);})()";
    }

    private static String CLICK_SEX_JS(String sex) {
        return "(() => {const value = " + js(sex) + ";"
                + "const byValue = document.querySelector('input[name=\"sex\"][value=\"' + value + '\"]');"
                + "if (byValue) { byValue.click(); return true; }"
                + "const label = value === '1' ? 'Female' : 'Male';"
                + "const hit = [...document.querySelectorAll('label, span')].find((e) => (e.offsetWidth || e.offsetHeight || e.getClientRects().length) && (e.innerText || '').trim().toLowerCase() === label.toLowerCase());"
                + "if (hit) { hit.click(); return true; } return false;})()";
    }

    private static final String SUBMIT_JS =
            "(() => {const labels = ['Submit','Sign up','Create account','Next','Continue'].map((s) => s.toLowerCase());"
                    + "const vis = (e) => !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length);"
                    + "const candidates = [...document.querySelectorAll('button, input[type=\"submit\"], [role=\"button\"]')].filter(vis);"
                    + "for (const label of labels) {const hit = candidates.find((e) => ((e.innerText || e.value || '').trim().toLowerCase() === label));"
                    + "if (hit) { hit.scrollIntoView({block:'center'}); hit.click(); return label; }}"
                    + "const named = document.querySelector('button[name=\"websubmit\"], input[name=\"websubmit\"], button[name=\"submit\"], input[name=\"submit\"], button[type=\"submit\"], input[type=\"submit\"]');"
                    + "if (named && vis(named)) { named.scrollIntoView({block:'center'}); named.click(); return 'named'; }"
                    + "const form = document.querySelector('form');"
                    + "if (form) {const btn = form.querySelector('button, input[type=\"submit\"]'); if (btn) { btn.click(); return 'form'; }}"
                    + "return '';})()";

    private static final String PROBE_JS =
            "(() => {const vis = (e) => !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length);"
                    + "const bodyEl = document.body;"
                    + "const body = ((bodyEl && bodyEl.innerText) || '').toLowerCase();"
                    + "const url = location.href;"
                    + "const selectors = ['input[name=\"code\"]','input#code','input[autocomplete=\"one-time-code\"]','input[inputmode=\"numeric\"]','input[placeholder*=\"code\" i]','[contenteditable=\"true\"][aria-label*=\"code\" i]'];"
                    + "let codeField = false;"
                    + "for (const sel of selectors) {try { if ([...document.querySelectorAll(sel)].some(vis)) { codeField = true; break; }} catch (e) {}}"
                    + "if (!codeField) {const split = [...document.querySelectorAll('input[maxlength=\"1\"]')].filter(vis); if (split.length >= 4) codeField = true;}"
                    + "let alertText = '';"
                    + "for (const node of document.querySelectorAll('[role=\"alert\"]')) {if (!vis(node)) continue; alertText += ' ' + ((node.innerText || node.textContent || '').trim());}"
                    + "alertText = alertText.trim().slice(0, 300).toLowerCase();"
                    + "const captcha = !!document.querySelector('iframe[src*=\"recaptcha\"], iframe[src*=\"hcaptcha\"], iframe[src*=\"arkose\"], iframe[src*=\"funcaptcha\"]');"
                    + "const textInputs = [...document.querySelectorAll('input, select, textarea')].filter((e) => vis(e) && !e.disabled && !e.readOnly);"
                    + "const form = textInputs.some((e) => {const t = (e.getAttribute('type') || '').toLowerCase(); return ['','text','email','tel','password','number','date','search'].includes(t) || e.tagName === 'SELECT';});"
                    + "const hasPassword = [...document.querySelectorAll('input[type=\"password\"]')].some(vis);"
                    + "const getStarted = !hasPassword && [...document.querySelectorAll('a, button, [role=\"button\"]')].some((e) => vis(e) && /get started/i.test((e.innerText || '').trim()));"
                    + "return JSON.stringify({url: url, code: codeField, captcha: captcha, form: form, getStarted: getStarted,"
                    + "checkpoint: url.toLowerCase().includes('checkpoint') || body.includes('confirm your identity') || body.includes('upload a photo of yourself'),"
                    + "error: /error|valid|incorrect|wrong/.test(alertText), alert: alertText});})()";

    private static final String CLICK_GET_STARTED_JS =
            "(() => {const vis = (e) => !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length);"
                    + "const hit = [...document.querySelectorAll('a, button, [role=\"button\"]')].find((e) => vis(e) && /get started/i.test((e.innerText || '').trim()));"
                    + "if (!hit) return ''; hit.scrollIntoView({block:'center'});"
                    + "const anchor = hit.closest('a') || hit;"
                    + "if (anchor.tagName === 'A' && anchor.href) return anchor.href;"
                    + "hit.click(); return '';})()";

    private static String FILL_OTP_JS(String code) {
        return "(() => {const digits = String(" + js(code) + ").replace(/\\D/g, '');"
                + "const selectors = ['input[name=\"code\"]','input#code','input[autocomplete=\"one-time-code\"]','input[inputmode=\"numeric\"]'];"
                + "const vis = (e) => !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length);"
                + "const usable = (e) => vis(e) && !e.disabled && !e.readOnly;"
                + "const setValue = (el, value) => {try { el.focus(); } catch (e) {}"
                + "if (el.isContentEditable) {el.textContent = value; el.dispatchEvent(new InputEvent('input', {bubbles:true,inputType:'insertText',data:value})); return el.textContent === value;}"
                + "const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;"
                + "const desc = Object.getOwnPropertyDescriptor(proto, 'value');"
                + "if (desc && desc.set) desc.set.call(el, value); else el.value = value;"
                + "el.dispatchEvent(new InputEvent('input', {bubbles:true,inputType:'insertText',data:value}));"
                + "el.dispatchEvent(new Event('change', {bubbles:true}));"
                + "return el.value === value;};"
                + "let filled = 0;"
                + "const split = [...document.querySelectorAll('input[maxlength=\"1\"]')].filter(usable);"
                + "if (split.length >= 4) {split.forEach((el, i) => { if (i < digits.length && setValue(el, digits[i])) filled += 1; });}"
                + "else {let box = null;"
                + "for (const sel of selectors) {try { box = [...document.querySelectorAll(sel)].find(usable); } catch (e) { box = null; } if (box) break;}"
                + "if (!box) box = [...document.querySelectorAll('input[type=\"text\"], input[type=\"tel\"], input[inputmode], [contenteditable=\"true\"], [role=\"textbox\"]')].find(usable);"
                + "if (box && setValue(box, digits)) filled = 1;}"
                + "let submitted = false;"
                + "const labels = ['Continue','Confirm','Next','Verify','Submit','Done'];"
                + "for (const label of labels) {const hit = [...document.querySelectorAll('button, input[type=\"submit\"], [role=\"button\"]')].find((e) => usable(e) && ((e.innerText || e.value || '').trim().toLowerCase() === label.toLowerCase()));"
                + "if (hit) { hit.scrollIntoView({block:'center'}); hit.click(); submitted = true; break; }}"
                + "if (!submitted) {const named = document.querySelector('button[name=\"confirm\"], button[type=\"submit\"], input[type=\"submit\"], button[name=\"submit\"]');"
                + "if (named && usable(named)) { named.click(); submitted = true; }}"
                + "return JSON.stringify({filled: filled, submitted: submitted});})()";
    }

    // fill script needs the mailbox at injection time
    private String fillWithMail(AutoIdentity id) {
        return FILL_JS(id).replace("__EMAIL__", box == null ? "" : box.email);
    }
}
