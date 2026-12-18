# O'Rielly Family

A private Android app for the two of us:

- **Location** – see each other on a map with street address, how long ago it updated, and battery level. Tap ↻ to ask the other phone for a fresh location right now, or tap directions to navigate there.
- **Calendar** – one shared calendar. Type things like `Dentist Tue 3pm`, `Dinner with mom tomorrow at 7` or `Oil change 12/14` in the quick-add box, or tap **+** for the full form. Colour shows who it's for (you, her, or both). You get a notification when the other person adds something.
- **Messages** – a simple chat with one-tap replies ("On my way", "Running late"…) and notifications.
- **Trips** – tap the timeline icon on someone's card to see their routes from the last 24 hours on a map, with times, miles and start/end addresses. Older history is deleted automatically.
- **Games** – played turn by turn from your own phones, with a running win count and a notification when it's your turn:
  - **Mancala (3D)** – a wooden board with a googly-eyed, mustachioed face that watches the stones and heckles you. Falls back to a flat board if 3D can't start.
  - **Marble Drop (3D)** – pull sticks from a clear tube without dropping the marbles. Spin and zoom the tube; you see the other person's pull replayed.
  - **Block Battle (3D)** – each of you has a block castle with 3 googly-eyed buddies. Take turns launching balls, heavy balls and a bomb (with wind) to knock the other's buddies off.

Built for Android (Galaxy S24 FE and S25 Ultra). Data is stored in a free Firebase project that only the two of you can read.

---

## One-time setup (about 15 minutes)

You only do this once. It's easiest on a computer, but works on a phone browser too.

### 1. Create the Firebase project (free)

1. Go to <https://console.firebase.google.com> and sign in with your Google account.
2. **Create a project** → name it `orielly-family` → you can turn off Google Analytics → **Create**.
3. In the project, click the **Android** icon ("Add app"):
   - Android package name: `com.orielly.family`
   - Nickname: anything
   - Skip the SHA-1 field.
   - Click **Register app**, then **Download google-services.json**. Keep this file — you need its contents in step 2. Skip the remaining steps on that page.
4. Left menu → **Build → Authentication** → **Get started** → **Email/Password** → turn on the first switch → **Save**.
5. Left menu → **Build → Firestore Database** → **Create database** → pick a location near you (e.g. `nam5 (United States)`) → **Start in production mode** → **Create**.
6. In Firestore, open the **Rules** tab, delete everything there, paste the contents of [`firestore.rules`](firestore.rules) from this repo, and click **Publish**.

### 2. Give GitHub the Firebase config

1. Open the `google-services.json` you downloaded in a text editor and copy **all** of it.
2. In this GitHub repo go to **Settings → Secrets and variables → Actions → New repository secret**.
   - Name: `GOOGLE_SERVICES_JSON`
   - Secret: paste the file contents
   - **Add secret**
3. Go to the **Actions** tab → **Build app** → **Run workflow**. It takes about 5 minutes.

### 3. Install on both phones

1. On each phone, open <https://github.com/Beefnasty96/ORielly-family-app/releases/latest> and tap **ORielly-Family.apk**.
2. Open the download. Samsung will ask to allow installs from your browser/My Files → **Settings → Allow from this source** → go back → **Install**. (If Play Protect warns about an unknown app, tap **More details → Install anyway** — it's flagged only because it isn't from the Play Store.)
3. Open the app and create an account (each of you uses your own email).
4. **Your phone:** tap **Start our family**. Go to ⚙ Settings to see the 6-letter code.
5. **Her phone:** tap **Join** and type the code.
6. On each phone, tap **Turn on** in the blue banner and allow:
   - Location → **Precise** + **While using the app**
   - Notifications → **Allow**
   - Then **Allow all the time** on the next screen (so location keeps updating when the app is closed)
7. ⚙ Settings → **Stop Samsung pausing the app** → **Allow**. Samsung is aggressive about putting apps to sleep; without this, location may stop updating after a while.
   Also worth doing: phone **Settings → Battery → Background usage limits** and make sure O'Rielly Family is *not* in "Sleeping apps" or "Deep sleeping apps".

### Updating the app

Every change pushed to `main` builds a new version automatically. Install it the same way (step 3.1) — it updates in place and keeps you signed in.

> If an update ever says "App not installed" / "package conflicts", the signing key was reset (GitHub clears its cache after 7 days without a build). Uninstall the old app, install the new one, and sign back in — your data is kept in Firebase. To prevent that permanently, add a `SIGNING_KEYSTORE_BASE64` secret (a base64-encoded keystore with alias `androiddebugkey`, passwords `android`).

---

## How it works (for tinkering)

- Kotlin + Jetpack Compose, minSdk 26, targetSdk 35.
- `service/LocationService.kt` is a foreground service (you'll see a quiet "Sharing your location" notification). It uploads location every ~3 minutes or after moving ~30 m, answers "refresh" pings, and posts notifications for new messages and calendar items.
- Maps use OpenStreetMap (no API key needed).
- Firestore layout: `families/{code}` with `locations/{uid}`, `events/{id}`, `messages/{id}`, `pings/{uid}` underneath. `firestore.rules` restricts all of it to family members.
- Marble Drop's 3D view is a three.js + cannon-es page in `app/src/main/assets/marbles/`, built from `web/marbles/` (`npm install && npm run build`), which also builds the 3D Mancala page (`assets/mancala/`) and Block Battle (`assets/blox/`). The phone that pulls a stick runs the physics and saves the result plus a replay for the other phone.
- The GitHub Actions workflow builds the APK and attaches it to the **Latest build** release.

**Privacy note:** this repo is public, so anyone can see the code and download the APK, but they can't see your data — the database only lets in accounts that joined with your family code. You can make the repo private in **Settings → General → Danger zone** if you prefer; the build still works (you'd then need to be signed in to GitHub to download the APK).
