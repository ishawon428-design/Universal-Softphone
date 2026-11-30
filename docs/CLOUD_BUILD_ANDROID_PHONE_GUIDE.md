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
1. Tap the completed **Build Universal Softphone Debug APK** workflow run.
2. Scroll down to the **Artifacts** section.
3. Tap **`UniPhone-UniversalSoftphone-debug-apk`** to download the `.zip` archive to your phone's `Downloads` folder.
4. Open Android **Files** → **Downloads** → tap the downloaded `.zip` to extract **`UniPhone-UniversalSoftphone-debug.apk`**.
5. Tap **`UniPhone-UniversalSoftphone-debug.apk`** to install.
   - If prompted, enable **Install unknown apps** for your Files app.
6. Launch **UniPhone** from your Android home screen and verify real SIM/eSIM discovery and live SIP registration.
