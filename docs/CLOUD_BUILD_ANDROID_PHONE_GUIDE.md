# Building & Downloading Universal Softphone (UniPhone) APK Using Only an Android Phone

**App Name:** Universal Softphone  
**Short Name:** UniPhone  
**Package Name (`applicationId`):** `com.shawon.universalsoftphone`  
**Developer:** Shawon Ahmed Abhi  
**Tagline:** One App. Every Call.

---

## Step-by-Step Instructions (Android Phone Only — No PC Needed)

### 1. Push This Project to GitHub
- **Option A (Fastest — Direct from AI Studio on your phone browser):**
  1. Open the menu / Export option in Google AI Studio and select **Push to GitHub** (or **Download ZIP**).
  2. Create a new GitHub repository (for example, `universal-softphone`) under your GitHub account.
- **Option B (From exported ZIP via Chrome / Kiwi / GitHub web on Android):**
  1. Extract the downloaded ZIP using your Android file manager.
  2. Push the repository contents (including the `.github/workflows/build-debug-apk.yml` file) to your GitHub repository on the `main` branch.

### 2. Trigger the Cloud APK Build on GitHub
1. Open your repository in **Chrome** (or the **GitHub** Android app) and tap the **Actions** tab.
2. Select **Build Universal Softphone Debug APK** in the left workflow list.
3. If the build did not already start automatically on push, tap **Run workflow** → choose `main` → tap **Run workflow**.
4. Wait ~3–5 minutes for the green checkmark (✅). GitHub's Ubuntu cloud runner automatically:
   - Installs JDK 21 and Gradle 9.3.1
   - Accepts Android SDK licenses
   - Restores/generates `debug.keystore` for `debugConfig`
   - Runs all JVM unit & Robolectric tests (`gradle :app:testDebugUnitTest`)
   - Compiles the debug APK (`gradle :app:assembleDebug`)

### 3. Download & Install the APK on Your Android Phone
1. **Direct from GitHub Releases (Easiest — No ZIP extraction needed):**
   - Open your repository's **Releases** page → tap the latest **`Universal Softphone (UniPhone)`** release → tap **`UniPhone-UniversalSoftphone-debug.apk`** to download directly.
2. **Or from GitHub Actions Artifacts:**
   - Open the completed workflow run → scroll to **Artifacts** → download **`UniPhone-UniversalSoftphone-debug-apk`** and extract the `.apk` file.
3. Tap **`UniPhone-UniversalSoftphone-debug.apk`** in your Android **Files** app to install (allow **Install unknown apps** if prompted).
4. Launch **UniPhone** from your Android home screen and verify real SIM/eSIM discovery and live SIP registration.
