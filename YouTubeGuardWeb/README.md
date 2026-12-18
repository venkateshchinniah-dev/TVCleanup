# YouTube Guard WebApp (TrueNAS)

Remote approval portal for the **YouTube Guard** Android TV app (`YouTubeGuard/`).  
When the 30-minute YouTube timer expires on the TV, you can approve more time (`+30m`, `+15m`, `+60m`), deny/close YouTube, lock it immediately, or pause protection right from your phone or laptop browser — without typing a PIN on the TV.

## Features

- **Zero external dependencies**: pure Python 3 standard library (`server.py` + `static/index.html`).
- **Parent-protected WebApp**: first-visit password setup (or `YTG_PASSWORD` env var), PBKDF2-HMAC-SHA256 hashing, `HttpOnly` session cookies, brute-force rate limiting.
- **Easy TV pairing**: LAN UDP auto-discovery (`8766/udp`) or manual IP entry (`8765/tcp`), approved via a 6-digit pairing code in the WebApp.
- **Fast remote unlock**: TV polls every 1.5s while the prompt is visible and every 3s while locked, so clicking **Approve** unlocks YouTube within ~1–2 seconds.
- **Fallback safe**: Local TV PIN still works anytime if TrueNAS is offline.

---

## Deploying on Vercel (Access From Anywhere)

Deploy `YouTubeGuardWeb` to Vercel so you can approve/lock YouTube from any network (phone cellular data, work, etc.):

1. Import this GitHub repository in **Vercel -> Add New -> Project**.
2. Set **Root Directory** to `YouTubeGuardWeb`.
3. In the Vercel project's **Storage** tab, add **Upstash Redis** (or Vercel KV) so paired TVs, sessions, and passwords persist across serverless requests (`KV_REST_API_URL` & `KV_REST_API_TOKEN` or `UPSTASH_REDIS_REST_URL` & `UPSTASH_REDIS_REST_TOKEN` are detected automatically).
4. Optional environment variables: `YTG_SERVER_NAME` (default `YouTube Guard Cloud`), `YTG_PASSWORD`.
5. Deploy! On your Android TV in **YouTube Guard -> Connect TrueNAS WebApp**, enter your `https://<your-project>.vercel.app` URL directly (no LAN discovery needed).

### Automatic CI/CD Deployment (GitHub Actions -> Vercel)

This repository includes `.github/workflows/deploy-youtube-guard-web.yml`, which automatically runs the Python tests and deploys `YouTubeGuardWeb/` to Vercel Production whenever you push changes to `main`:

1. Create your Vercel project (with **Root Directory** set to `YouTubeGuardWeb`, or run `npx vercel link` inside `YouTubeGuardWeb/`).
2. Add these 3 secrets in **GitHub -> Settings -> Secrets and variables -> Actions**:
   - `VERCEL_TOKEN` — created at https://vercel.com/account/tokens
   - `VERCEL_ORG_ID` — from Vercel Team/Account Settings (or `YouTubeGuardWeb/.vercel/project.json`)
   - `VERCEL_PROJECT_ID` — from Vercel Project **Settings -> General** (or `YouTubeGuardWeb/.vercel/project.json`)
3. Push to `main` (or trigger **Actions -> Deploy YouTubeGuardWeb to Vercel -> Run workflow**).

---

## Deploying on TrueNAS

### Option A: TrueNAS SCALE (Docker Compose / Custom App)

1. Copy the `YouTubeGuardWeb` folder to your TrueNAS dataset, e.g.:
   ```bash
   /mnt/tank/apps/youtube-guard-web
   ```
   and create a persistent data directory:
   ```bash
   mkdir -p /mnt/tank/apps/youtube-guard-web/data
   ```
2. **Using Docker Compose / Dockge / Portainer / CLI**:
   ```bash
   cd /mnt/tank/apps/youtube-guard-web
   docker compose up -d --build
   ```
   - Or in **TrueNAS SCALE Apps -> Discover Apps -> Custom App** (or **Install via YAML**): paste `docker-compose.yml` (pointing `build: .` to your built image or running `docker build -t youtube-guard-web:latest .` first and using `image: youtube-guard-web:latest`).
3. Open `http://<truenas-ip>:8765` in your phone/PC browser and create your parent password.

### Option B: TrueNAS CORE (Jail) or Any Linux/Mac/Windows Host

Python 3.10+ is all you need (no `pip install` required):

```bash
cd YouTubeGuardWeb
YTG_DATA_DIR=/var/db/youtube-guard-web python3 server.py
```

Environment variables:
| Variable | Default | Purpose |
|---|---|---|
| `YTG_PORT` | `8765` | WebApp HTTP port |
| `YTG_DISCOVERY_PORT` | `8766` | LAN UDP discovery port (`0` to disable) |
| `YTG_DATA_DIR` | `./data` | Where `state.json` (paired TVs, password hash, history) is stored |
| `YTG_SERVER_NAME` | `TrueNAS YouTube Guard` | Title shown in WebApp and TV discovery |
| `YTG_PASSWORD` | *(unset)* | Optional initial parent password (if unset, you set it in browser on first visit) |
| `YTG_SESSION_DAYS` | `30` | How many days your browser stays signed in |

---

## Connecting Your Android TV

1. Build & install the updated **YouTube Guard** APK (`YouTubeGuard/app/build/outputs/apk/release/app-release.apk`):
   ```bash
   adb install -r YouTubeGuard/app/build/outputs/apk/release/app-release.apk
   ```
2. Open **YouTube Guard** on the TV and enter your TV PIN.
3. Click **Connect TrueNAS WebApp (Remote Approve)**.
4. Click **Find TrueNAS Server on Wi-Fi (Auto-Discover)** (or enter your TrueNAS IP, e.g. `192.168.1.50`).
5. A **6-digit Pair Code** appears on the TV.
6. Open `http://<truenas-ip>:8765` on your phone/PC and click **Pair TV**.
7. Done! Next time the 30-minute timer triggers, tap **Approve +30m** from the WebApp.
