# FocusTag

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
```

## Backend quick start

```bash
cd backend
uv venv -p 3.11 .venv && uv pip install -p .venv -r requirements.txt
.venv/bin/python -m pytest -q                         # 19 tests: state machine, ACKs, auth
export FOCUSTAG_DATA_DIR=$PWD/data
.venv/bin/python ../tools/gen_site_ca.py --out data/tls --ip 127.0.0.1 --dns localhost
.venv/bin/python -m app.cli seed-demo                 # Appendix A zones/policies + demo students
.venv/bin/python -m app.cli create-admin admin
.venv/bin/uvicorn app.main:app --host 0.0.0.0 --port 8443 \
    --ssl-keyfile data/tls/server.key --ssl-certfile data/tls/server.pem
```

Reader secrets and demo card UIDs are written to `data/demo-secrets.json` (git-ignored).

Build the dashboard once (`cd dashboard && npm ci && npm run build`) and the hub
serves it at `https://<pi>:8443/`. See `dashboard/README.md` for development mode.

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
