# LIFEOS Monitor (Android) + LIFEOS Digital Wellbeing

Reads the usage statistics Android already keeps (UsageStatsManager, after you grant Usage access), stores them in Room,
and syncs daily/hourly totals to your Supabase project. The LIFEOS web page "Digital Wellbeing" reads the same account.
Nothing is typed by hand; metrics Android does not provide show as "Unavailable".

## 1. Supabase (5 min)
1. Create a project at supabase.com. Authentication > Providers: Email enabled. Create your user (Authentication > Users > Add user, with a password).
2. SQL Editor > paste `supabase/schema.sql` > Run. This creates the tables and Row Level Security (each user sees only their own rows).
3. Project Settings > API: copy **Project URL** and the **anon public** key. Never use or embed the service_role key.
Variables: `SUPABASE_URL`, `SUPABASE_ANON_KEY` (optional build-time defaults in gradle.properties or env; or type them in the app's Settings tab).

## 2. Build the APK
- Android Studio (Koala+): File > Open this folder > let Gradle sync > Build > Build APK(s) (use the `release` variant; it is debug-signed so it installs directly).
- Or push this folder to GitHub: Actions > "Build APK" > download the `lifeos-monitor-apk` artifact. (Runs the unit tests too.)
- Copy the APK to the phone and install (allow "install unknown apps").

## 3. Permission setup on the phone
1. Open LIFEOS Monitor > "Open Usage access settings" > LIFEOS Monitor > Allow usage access. Return to the app.
2. Settings tab: enter Supabase URL, anon key, your email and password > Sign in.
3. Status tab: if "Battery restriction detected", open battery settings and set the app to Unrestricted/Don't optimise (Xiaomi/OPPO/Vivo/Samsung may also need "Autostart"/"Never sleeping apps").

## 4. LIFEOS web
Open `LIFEOS_space3d_wellbeing.html` > sidebar "Digital Wellbeing" > enter the same URL, anon key, email and password > Connect.

## How collection works
- Every ~20 min (WorkManager; Android picks the exact time), on app open/resume, after boot, time/timezone change, and when the network returns.
- Each run re-reads from 3 hours before the last run (or from the start of any still-open session), rebuilds those intervals from events, so late updates are captured and nothing duplicates (primary keys + idempotent upserts).
- App time = per-app foreground sessions from ACTIVITY_RESUMED/PAUSED events; "launches" = foreground sessions (gaps < 3 s merged); "Android aggregate" = queryAndAggregateUsageStats for the same day, shown next to it for cross-checking.
- Screen: SCREEN_INTERACTIVE / NON_INTERACTIVE and KEYGUARD_SHOWN / HIDDEN intervals. Keyguard needs Android 9+.
- Offline: rows stay `dirty` in Room; an UploadWorker with a "network connected" constraint uploads them with backoff.
- Day boundaries use the phone's current time zone; on time-zone change the last 7 days are rebuilt.

## Limits (honest)
- Android keeps detailed events for only ~7-10 days, so history starts at install (7-day backfill). Yearly trends grow over time.
- Android schedules background work; delays of many minutes (or hours under aggressive battery saving) are normal.
- Numbers can differ slightly from the Digital Wellbeing app, which uses its own rules (e.g. it may ignore the launcher).
- Opening the web app cannot wake the phone; it shows the latest uploaded data and its age.
- Per-app hourly data is not uploaded (only per-day per-app and total per-hour).

## Test checklist (run on a device)
Permission grant/revoke; use apps for 5 min then compare with Digital Wellbeing; lock/unlock; reboot; airplane mode then reconnect (Status shows pending then 0); change time zone; change date at midnight; sign in on web and compare numbers; Settings > Pause, Export, Delete cloud.
