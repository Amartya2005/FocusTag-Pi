# FocusTag

[![CI](https://github.com/Amartya2005/FocusTag-Pi/actions/workflows/ci.yml/badge.svg)](https://github.com/Amartya2005/FocusTag-Pi/actions/workflows/ci.yml)

Local-first campus focus management. Each zone has an NFC reader (ESP32). The
Raspberry Pi hub decides the student's zone and the zone's app policy, and the
student's phone applies it. Source of truth: *FocusTag PRD v1.1*, plus
`docs/adr/` for approved deviations.

```
backend/    FastAPI + SQLite edge hub (Pi): zone engine, policies, commands, admin API
android/    Student app (Kotlin/Compose): classroom-app enforcement, activated by the Pi
tools/      gen_site_ca.py, sim_reader.py, sim_device.py
docs/adr/   ADR-009: Accessibility enforcement on student-owned phones (proposed)
dashboard/  React + Vite admin dashboard, served by the hub at /
supabase/   schema + row level security for the optional hosted dashboard copy
```

## Backend quick start

```bash
cd backend
uv venv -p 3.11 .venv && uv pip install -p .venv -r requirements.txt
.venv/bin/python -m pytest -q                         # state machine, ACKs, auth, cloud sync, pairing checks
export FOCUSTAG_DATA_DIR=$PWD/data
.venv/bin/python ../tools/gen_site_ca.py --out data/tls --ip 127.0.0.1 --dns localhost   # laptop only; on a Pi see below
.venv/bin/python -m app.cli seed-demo                 # Appendix A zones/policies + demo students
.venv/bin/python -m app.cli create-admin admin
.venv/bin/uvicorn app.main:app --host 0.0.0.0 --port 8443 \
    --ssl-keyfile data/tls/server.key --ssl-certfile data/tls/server.pem
```

Reader secrets and demo card UIDs are written to `data/demo-secrets.json` (git-ignored).

Build the dashboard once (`cd dashboard && npm ci && npm run build`) and the hub
serves it at `https://<pi>:8443/`. See `dashboard/README.md` for development mode.

## Pairing phones with the Pi

The app connects only over HTTPS, trusts only the site CA it was built with
(`android/app/src/main/res/raw/focustag_ca.pem`), and checks that the hub's certificate
names the address in the pairing code. So on the Pi:

1. Use the **same CA the app was built with**. Copy its `ca.pem` and `ca.key` into
   `backend/data/tls/` before issuing the certificate (a new CA means rebuilding the app).
2. Issue the certificate for the Pi's LAN IP (give it a fixed IP / DHCP reservation):
   ```bash
   .venv/bin/python ../tools/gen_site_ca.py --out data/tls --ip <pi-lan-ip> --dns focustag-edge.local
   ```
   It prints "Reusing existing CA" when step 1 is right.
3. Run the hub on all interfaces with TLS, and put that address in pairing codes:
   ```bash
   export FOCUSTAG_HUB_URL=https://<pi-lan-ip>:8443
   .venv/bin/uvicorn app.main:app --host 0.0.0.0 --port 8443 \
       --ssl-keyfile data/tls/server.key --ssl-certfile data/tls/server.pem
   ```
4. Check it from the Pi: `.venv/bin/python -m app.cli pairing-check`. It prints the CA
   fingerprint (the app shows the first six bytes on its pairing screen; they must match),
   the names in the certificate, and whether the hub answers over HTTPS at that address.

If a phone still says it cannot connect, the app now says why:

| App says | Fix |
| --- | --- |
| certificate is not valid for "&lt;address&gt;" | step 2 with that IP, restart the hub |
| not issued by the CA built into this app | step 1, or rebuild the app with the Pi's `ca.pem` |
| cannot look up "….local" | use the IP address (step 3) |
| nothing is accepting connections | hub not running, bound to 127.0.0.1, or wrong port |
| no answer from … | phone on mobile data / another Wi-Fi / a guest network, or the Pi's firewall blocks 8443 |

The dashboard also warns next to a new pairing code when its address cannot work
(plain HTTP, `localhost`, `.local`, or not in the certificate).

## Hosted dashboard (Supabase)

Optional. `https://admin.focustriggerautomation.com` shows a copy of the hub that the hub
pushes to Supabase; the hub is never exposed to the internet and keeps working with no
connection at all. How it works: `dashboard/README.md` ("Hosted copy").

On the Pi:

1. In the Supabase project (`focustag`), open **Project Settings > API Keys** and create or
   copy a **secret** key. It bypasses row level security, so it only goes on the Pi:
   ```bash
   install -m 600 /dev/null data/secrets/supabase_secret_key
   nano data/secrets/supabase_secret_key        # paste the sb_secret_... key
   ```
2. Add to the hub's environment (systemd unit or shell):
   ```bash
   export FOCUSTAG_SUPABASE_URL=https://qsvdnljgvxfzyqsdnind.supabase.co
   export FOCUSTAG_HUB_URL=https://<pi-address>:8443   # put in enrollment QR codes made from the cloud
   ```
3. Check the connection and give people sign-ins for the hosted dashboard:
   ```bash
   .venv/bin/python -m app.cli cloud-check
   .venv/bin/python -m app.cli cloud-user add you@campus.edu --role SUPER_ADMIN
   .venv/bin/python -m app.cli cloud-user list | set-role <email> --role OPERATOR | disable <email>
   ```
4. Restart the hub. It logs `cloud sync connected`, pushes a full copy within seconds, then
   only what changes. Taps and the audit log are kept in the cloud for 90 days
   (`FOCUSTAG_CLOUD_EVENT_DAYS`); the hub keeps its own full history.

Writes from the hosted dashboard run on the hub as the local admin `cloud:<email>`, with
the role from Supabase. Deactivating that user under Administration on the hub cuts the
person off at once. Student names, presence, enforcement status and the audit log are
stored in Supabase (region ap-south-1); card UIDs and secrets are not. Unset
`FOCUSTAG_SUPABASE_URL` (or set `FOCUSTAG_CLOUD_SYNC=0`) to stop sending anything.

## Try the full loop without hardware

```bash
# 1. dashboard > Enrollment: create a student, register a card, get a pairing code
# 2. simulated phone
python tools/sim_device.py --server https://127.0.0.1:8443 --ca backend/data/tls/ca.pem enroll <CODE>
python tools/sim_device.py --server https://127.0.0.1:8443 --ca backend/data/tls/ca.pem run
# 3. simulated reader taps
python tools/sim_reader.py --server https://127.0.0.1:8443 --ca backend/data/tls/ca.pem \
    --reader reader-classroom-01 --secret <SECRET> tap 04A1B2C3D4E501
```

## CI

`.github/workflows/ci.yml` runs on every push to `main`, on pull requests, and on demand
(Actions > CI > Run workflow):

| Job | What it checks |
|---|---|
| Hub backend | `pytest` (zone engine, enforcement, cloud sync) on Python 3.11 |
| Dashboard | typecheck + build in hub mode and cloud mode; the hub build must not bundle the Supabase client |
| Android app | unit tests + debug APK, with a throwaway CA (the real site CA never leaves the Pi) |
| Supabase | applies `supabase/migrations` to a local Supabase database and runs `supabase/tests/rls_check.sql` |

Artifacts: the hub's `dashboard/dist`, the Android test report, and a CI debug APK. That APK
carries the throwaway CA, so it can't connect to a real hub; build phones' APKs with your site CA.

## API surface

| Caller | Endpoints |
|---|---|
| Reader (ESP32) | `POST /api/v1/readers/events` (alias `/readers/{id}/tap`), `POST /readers/heartbeat`, `GET /readers/{id}/config` |
| Phone | `POST /api/v1/devices/enroll/claim`, `WSS /devices/{id}/commands`, `GET /devices/{id}/commands`, `POST /devices/{id}/ack`, `/heartbeat`, `/inventory` |
| Admin UI | `/api/v1/admin/*` (cookie session + CSRF + roles), `WS /api/v1/admin/live` |

## Status vs PRD build phases (§18)

- Phases 1–4 software side: implemented and tested against simulators.
- Hardware gates still open: G-01 (NFC module identity), G-03/G-05 (phone
  model certification), plus the ESP32 firmware.
- Android app: builds with `./gradlew assembleDebug` (SDK 35); not yet run on a physical phone (see `android/README.md`).
- Dashboard: all PRD §12 pages; smoke-tested end to end against the hub with the simulators (see `dashboard/README.md`).
