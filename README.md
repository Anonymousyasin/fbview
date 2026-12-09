# fbview

Android WebView wrapper for Facebook with cookie session injection. Paste a
`c_user=...; xs=...; datr=...; sb=...` header (or a cookies JSON array from
fbforge), tap `load session`, and the app stores the cookies in the WebView
cookie jar before loading `mbasic.facebook.com`.

Cookie attributes survive the trip: domain, path, secure flag and expiry are
kept from JSON input, and every cookie is written to the matching
`.facebook.com` or `.messenger.com` domain so subdomains (www, mbasic, m,
accountscenter) all see the session.

## build

The APK is built by GitHub Actions on every push to `main`.

```bash
gh run list --repo Anonymousyasin/fbview --limit 1
gh run download --repo Anonymousyasin/fbview --name fbview-debug
```

Manual build needs JDK 17 and the Android SDK:

```bash
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug APK path: `app/build/outputs/apk/debug/app-debug.apk`.

## use

1. Copy the full cookie header, or the `profiles/*.cookies.json` array.
2. Open the app, tap `session`, paste into the field.
3. Tap `load session`.

If Facebook answers with a login or checkpoint page the cookie is stale or the
account needs verification. A `confirmemail` redirect means the account itself is
unconfirmed — Facebook is asking for the emailed code, not rejecting the app.
`clear` wipes the WebView jar and stored header.

`session` hides the editor to give the page full height; tap it again to reopen.
`reload` refreshes the current page. `export` reads the live cookie jar back into
the field and stores it, so a session you refreshed or verified inside the app
can be copied out again.

## notes

- `c_user` and `xs` are required.
- Works against mbasic, the light server-rendered Facebook site.
- Facebook and Messenger domains stay in the WebView; every other link opens in
  the external browser.
- JavaScript alerts, confirms and prompts are rendered as native dialogs, and
  `window.open` is routed into the main frame so login/checkpoint flows work.
- Cookies are stored in app-private SharedPreferences and the WebView jar only.
- The app has no analytics, no background services, and no network calls of its own.

