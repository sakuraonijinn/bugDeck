# BugDeck CLI

The detection core recovered from three Android apps (Droidbug SQLi Spyder,
Droidbug Admin Panel Finder, DH HackBar), rewritten to stop producing false
positives, and runnable from a terminal.

No Android SDK needed.

## Build and test

```sh
sh bugdeck/build.sh
```

That compiles everything and runs 292 checks across 4 suites. Any failure aborts
with a non-zero exit.

## Commands

```sh
BugDeck sqli <url>... [-i list.txt] [--crawl] [-t SEC] [-o out.json]
BugDeck admin <baseUrl> -w <list> [-n N] [--threads N] [--follow-redirects]
BugDeck crawl <seedUrl> [-d depth] [--max-pages N] [--cross-host]
BugDeck dork <expr> [-d domain] -p brave|google -k KEY [--pages N] [-cx ID]
BugDeck wordlists
BugDeck payloads [--list] [category]
```

Common flags: `-t SEC` (timeout, default 8), `-ua STRING`, `-o FILE` (JSON out).

### Examples

```sh
# probe specific URLs
BugDeck sqli "http://site/page.php?id=1"

# crawl a site then probe everything it finds
BugDeck sqli http://site --crawl -d 2 --max-pages 50

# find admin panels
BugDeck admin http://site -w mix1 -n 60 --threads 12

# list what a crawl would discover, without probing
BugDeck crawl http://site -d 2

# search via Brave (key via flag or BRAVE_API_KEY)
BugDeck dork 'inurl:admin' -p brave --pages 3

# Google Programmable Search (needs both key and search-engine id)
BugDeck dork 'intext:"sql syntax error"' -p google -k KEY -cx CXR_ID
```

## Verdicts

| Verdict | Meaning |
|---|---|
| `VULNERABLE` | DB error signature in the probe that the clean URL did not have |
| `NOT_VULNERABLE` | probe showed nothing the baseline did not also show |
| `BLOCKED` | 403/429/WAF challenge — inconclusive, **not** a clean result |
| `SKIPPED` | timeout / DNS / TLS — never reported as clean |

The last two exist because the original apps reported both as "Not Vulnerable",
which is the single most misleading thing they did.

## Exit codes

| Code | Meaning |
|---|---|
| 0 | ran, nothing vulnerable |
| 1 | at least one `VULNERABLE` |
| 2 | bad usage or missing configuration |
| 3 | inconclusive (blocked or skipped, no verdict) |

Usable in CI: `BugDeck sqli ... \|\| echo "found something"`.

## What was fixed, and why

The three original apps shared the same failure modes. Each fix below maps to a
verified test.

**SQLi had no baseline.** The original fetched `url + "'"` and grepped the body
for `mysql_fetch_array` / `Query failed` with no clean fetch for comparison. Any
page that legitimately mentions those words scored "Vulnerable!" — a blog post
about MySQL, phpMyAdmin, a WordPress site. BugDeck always fetches the clean URL
first and only reports a hit when the error appears *only* in the probe.

**Admin finder trusted any 200.** The original called a path found purely on
`statusCode == 200`, so any host with a catch-all response reported every
wordlist entry. BugDeck fingerprints random nonexistent paths to learn the
site's catch-all page, then discards any response matching it, and additionally
requires either a login-form marker or the absence of soft-404 wording.

**Status leaked between requests.** The original reused a fragment field for
the verdict and never reset it on exception, so one "Found!" made every
subsequent failure inherit it. Status is now a local variable per request.

**Empty catch blocks.** All three apps swallowed `IOException`, making an
unreachable host indistinguishable from a clean one. Every failure now carries a
reason and lands in `SKIPPED`.

**`==` on strings.** The original compared verdict strings by reference
identity, so results rendered nondeterministically. Everything uses `.equals()`.

**`%EXT%` was never expanded.** The recovered `mix1` wordlist has 96 entries
like `administrator/login.%EXT%` that were requested literally — guaranteed
misses. BugDeck expands them across 10 extensions.

**No timeouts.** Two of the three apps set none, so one slow host hung the whole
scan. Every request has connect and read timeouts.

**"SQLi Scanner" that wasn't.** DH HackBar's Web Tools entry opened a WebView to
`pentest-tools.com`, sending the target URL to a third party. Those are not in
BugDeck; the scanner is local.

## Layout

```
core/src/main/java/com/bugtraqapps/bugdeck/
  core/    Fetcher, Signature, SqlInjector, AdminFinder, Crawler, HtmlLinks, Verdict
  dork/    DorkProvider, DorkProviders, DorkSearch, DorkQuery, JsonLite
app/src/main/java/com/bugtraqapps/bugdeck/
  MainActivity, TabsAdapter          ViewPager2 shell
  ScannerFragment                    SQLi probe + admin finder + crawl
  HackBarFragment                    payload injection into a URL parameter
  DorkFragment                       search across 7 providers
  SettingsDialog, Payloads           credentials, payload index
app/src/main/res/                    Material 3 layouts, themes, crimson palette
assets/
  wordlists/  8 lists, deduped, %EXT% preserved
  payloads.json  309 payloads, 14 categories
notes/           BugDeck.java (the CLI), the test suites, html fixtures
verify/          Android stubs + GUI typecheck, and the icon preview
```

`core` is shared with the Android app and is deliberately plain `java.io` +
`java.net` + `java.util.regex`; `ApiTest` fails the build if a desktop-only API
creeps in.

## Android app

`app/` is an ordinary Android module and needs the SDK to package. The
detection core does not, which is why `bash build.sh` can run on a bare JDK.

```sh
./gradlew assembleDebug     # -> app/build/outputs/apk/debug/app-debug.apk
```

On an **aarch64 host** (ARM Chromebook, Proot/Termux) AGP 8.2.2 still pulls an
x86-64-only `aapt2` from Maven. If the build fails with "AAPT2 Daemon startup
failed", wrap that binary in a script that runs it under `qemu-x86_64` with an
amd64 sysroot and pass the wrapper path as
`-Pandroid.aapt2FromMavenOverride=/path/to/aapt2-wrapper`. Everything else in
the toolchain, including the SDK command-line tools, runs natively on aarch64
when using cmdline-tools 13.0 (the newer 23.0 CLI is x86-64 only).

`.github/workflows/build.yml` does both: `core` runs `build.sh` on a plain JDK,
then `apk` builds and uploads the APK. **The repo root is this directory** — the
scripts resolve their own paths and do not expect a parent project.

`verify/check.sh` typechecks the GUI against generated Android stubs, so a
renamed core method or a missing string resource fails without an SDK. It does
**not** replace aapt/gradle: it cannot catch a malformed layout or vector, so
the first real device build is still the honest test.

## Transport, credentials and release signing

- **HTTPS by default.** A server URL typed without a scheme gets `https://`
  added by `UnifiedClient`, the Device tab and the Frida tab, all through the
  same normalizer. `http://127.0.0.1:7080` still works when typed explicitly,
  for a local or legacy bugXhunter server.
- **Visible cleartext warning.** When the effective URL starts with `http://`,
  the Device link status and the Frida status append
  `WARNING: this server uses http:// ...` because the auth token and results
  are sent unencrypted. Cleartext traffic is deliberately left permitted in
  the manifest and `res/xml/network_security_config.xml`; it is an operator
  opt-in, never a silent fallback. Use HTTPS on any shared network.
- **Backup disabled.** `android:allowBackup="false"` keeps the app-private
  preferences (API keys, server token) off cloud backup and device transfer;
  `res/xml/backup_rules.xml` and `data_extraction_rules.xml` exclude that file
  as defence in depth. Credentials are never logged and are trimmed on read
  and write. `EncryptedSharedPreferences` would need minSdk 23 while this app
  supports API 21, so it is not used.
- **Release signing is required.** `./gradlew assembleDebug` keeps using the
  debug keystore. `assembleRelease` / `bundleRelease` fail with an explicit
  message unless `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`,
  `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` are all supplied as Gradle
  properties (`-P...`) or environment variables, and the keystore file exists.
  Keep those values and the keystore out of git.
- **The server side remains HTTP-only in this repo's test setup.** CI starts
  bugXhunter on `http://127.0.0.1:7080`; the server does not enable TLS by
  itself. For real use, put TLS in front of it (reverse proxy or tunnel) and
  configure the app with an `https://` URL.

## Tests

| Suite | Checks | Covers |
|---|---|---|
| `CoreTest` | 35 | signature matching, recaptcha false positives, origin checks, differential SQLi, soft-404, `%EXT%` |
| `WireTest` | 45 | auth headers, credential stripping on cross-origin redirects, redirect chains and loops, dork pagination |
| `DorkTest` | 61 | query building, both API response shapes, malformed JSON |
| `ProviderTest` | 28 | captured Bing/DDG/Mojeek pages and anti-bot detection |
| `CancelTest` | 13 | cancellation stops the sweep early |
| `ApiTest` | 297 | core stays Android-safe |

The CI `contract` job runs `app/src/test/java/com/bugtraqapps/bugdeck/ContractTest.java`
against that local server. It parses the response shapes with the app's own
parsers: `{"findings":[...]}` and a bare array for remote posture, and
`{"devices":[...]}` for the Frida device picker, instead of only looking for
substrings. It also asserts that a wrong token gets HTTP 401 and that
`remoteDiagnose()` fails loudly instead of pretending there are no findings.
`build.yml` is the only build workflow now: the duplicate workflows that
cloned a mutable bugXhunter branch into the build were removed, and the
companion server is pinned to a reviewed commit SHA.

`FixtureSite` serves a site that reproduces the exact false positives from the
originals. Start it with `java -cp bugdeck/bin FixtureSite` (port 8731).

## Known limits

- Only GET, no POST body fuzzing or header injection testing.
- SQLi detection is error-based differential; boolean- and time-based blind
  techniques are in the payload set but not automated.
- No TLS certificate validation override (good).
- Admin finder has no authentication — it detects login panels, not creds.
- Crawler is single-threaded and same-host by default; `--cross-host` exists but
  you should have permission before using it.
