# NestSigner

A small Android app that makes `.jks` signing keys, **signs APKs** with them, and **extracts APKs**: from apps installed on the device, or by unzipping an APK to edit it. No terminal, no Android Studio, and no permissions required.

## Download

**[Download NestSigner.apk](https://github.com/Techy-Nature/NestSigner/releases/latest/download/NestSigner.apk)**, then open it on your Android device to install. You may need to allow your browser or file manager to install unknown apps.

This link always points to the newest version. Every version is also listed on the [Releases](https://github.com/Techy-Nature/NestSigner/releases) page, so app stores that read GitHub releases, such as Komi Store and Obtainium, can track updates.

## Make a key

Fill in a file name, a password, an alias and your name, tap **Create keystore**, and pick where to save. NestSigner shows the SHA-1 and SHA-256 fingerprints (handy for Firebase, Google sign-in and similar services) with a copy button.

| Setting | Value |
|---|---|
| Format | JKS (Java KeyStore) |
| Key | RSA 2048-bit |
| Certificate | Self-signed X.509 v3, SHA256withRSA, with a Subject Key Identifier |
| Validity | 30 years by default (Google Play needs 25+) |
| Alias | Saved in lowercase, the same as `keytool` does |

## Sign an APK

1. Switch to **Sign an APK**.
2. Choose the APK, **or** an unzipped APK folder (see below).
3. Choose a keystore and type its password, then tap **Unlock keystore**.
4. Pick the key (if the keystore has more than one) and enter its password if it's different.
5. Tap **Sign APK** and pick where to save the signed copy. The original APK isn't changed.

### Find APKs on this phone

Not sure where an APK ended up? Tap **Find APKs on this phone…** (on the Sign tab, and under Unzip an APK on the Extract tab). NestSigner looks through phone storage and any SD card or USB drive and lists every `.apk` it finds, newest first, with its folder, date and size. Type in the search box to narrow it down by name or folder, then tap one to use it.

- It needs **All files access** (Android 11 or newer), because Android's file picker can't list files across the whole phone. Without it, NestSigner offers to open the setting, and **APK file…** still works as before.
- Hidden folders (names starting with a dot) and `Android/data` and `Android/obb`, which hold other apps' private files, are skipped.
- On phones with a huge number of files, it stops after 2,000 APKs or 50,000 folders and shows what it found.

### Unzipped APK folders

If you unzipped an APK and edited files inside (assets, images, and so on), tap **Unzipped folder…** and pick that folder. NestSigner zips it back up, aligns it and signs it in one step:

- `resources.arsc`, native libraries (`.so`) and media files are stored uncompressed, which Android needs to install and run them.
- Old signature files in `META-INF` are dropped.
- If you pick the folder *containing* the APK folder, NestSigner finds the APK folder inside.
- For big folders (games with thousands of files), tap **Allow All files access**. NestSigner then reads the folder directly, which is much faster and more reliable than going through Android's file picker service. It's optional and can be turned off in Settings at any time.

This is for **unzipped** APKs, which have a binary `AndroidManifest.xml`. A **decompiled** apktool project (readable XML, `smali` folders, `apktool.yml`) needs recompiling with `apktool b` first; NestSigner will tell you if you pick one.

A `.zip` holding a single APK also works: NestSigner signs the APK inside.

Signing uses Google's [apksig](https://android.googlesource.com/platform/tools/apksig/) library, the same engine as the SDK's `apksigner` and Android Studio. APKs are zip-aligned and get v1 (JAR), v2 and v3 signatures, and the result is verified before it's saved.

Keystores it can open: **JKS** (from NestSigner, `keytool`, Android Studio and others), **PKCS12** (`.p12`, `.pfx`, and modern `.keystore` files) and **BKS**. JCEKS isn't supported.

## Extract

The **Extract** tab has two tools.

### From an installed app

Tap **Choose app…**, search or scroll, and pick an app. NestSigner shows its package name, version, size, and whether it's one APK or split into several.

- **One APK:** tap **Save APK** and pick where to save it. When it's saved, **Sign this APK** opens it on the Sign tab.
- **Split app** (a `base.apk` plus `split_*.apk` files, common for apps from Google Play): tap **Save as .apks** for one file that split-APK installers can install, or **Save all to a folder…** to get each APK as its own file in a new folder.

The copies are exact, so they're still signed with the app developer's key. Only apps with a home screen icon are listed; listing every package on the device would need an extra permission.

### Unzip an APK

Choose an APK file and tap **Unzip to a folder…**, then pick where. NestSigner makes a new folder there named after the APK (it never writes into an existing folder) and unzips everything into it. Edit what you need, then tap **Sign this folder**, or later pick the folder with **Unzipped folder…** on the Sign tab.

- Entries whose names would land outside the folder are left out.
- Phone storage can't keep two files whose names differ only in upper and lower case (like `res/hq.xml` and `res/HQ.xml`, common in shrunk apps), or names with characters like `?` or `:`. NestSigner saves such files in a `_renamed_by_nestsigner` folder under safe names, with a `names.txt` listing their real names. Signing the folder puts them back under their real names, so the whole APK is rebuilt. You can edit those files, but don't rename or delete them. Folders unzipped with NestSigner 1.6 or older are missing these files: unzip the APK again.
- With **All files access** on, the folder is written directly, which is much faster for big APKs like games.
- A bundle of split APKs (`.apks`, `.xapk`) isn't one APK: unzip it with a file manager and pick the APK inside.

Everything runs on the device. Nothing is uploaded, and the app has no internet permission. The only permission it can ask for is the optional All files access described above.

## Building the APK

### Option A: Android Studio (easiest)

1. Install Android Studio. On Nobara: `flatpak install flathub com.google.AndroidStudio`
2. Open Android Studio and choose **Open**, then pick the `NestSigner` folder.
3. Wait for the Gradle sync to finish. If it offers to upgrade the Android Gradle Plugin, it's safe to accept.
4. Go to **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
5. When it finishes, click **locate** in the popup. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.
6. Copy the APK to your phone or tablet and open it to install. Allow "install unknown apps" for your file manager if asked.

### Option B: GitHub Actions (no installs on your computer)

The project already contains `.github/workflows/build.yml`.

1. Put the project in any GitHub repo.
2. Open the repo's **Actions** tab. A build starts on every push, or press **Run workflow**.
3. When it's green, the APK is under the run's **Artifacts**. When the build is a new version, it's also published to the repo's **Releases** page as `NestSigner.apk` (see [Publishing a new version](#publishing-a-new-version)).

## Signing NestSigner's own builds

Without signing secrets, GitHub builds a debug APK with a temporary key that changes every build, so each new version has to be uninstalled before installing. To sign builds with your own key instead, add these under **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | Your keystore file as base64 text |
| `KEYSTORE_PASSWORD` | The keystore password |
| `KEY_ALIAS` | The key alias |
| `KEY_PASSWORD` | The key password (can be left out if it's the same as the keystore password) |

To turn a keystore into base64 text:

- **Termux:** `base64 -w 0 ~/storage/shared/Keystores/my-key.jks > ~/storage/shared/key.txt`, then copy the contents of `key.txt`.
- **Linux:** `base64 -w 0 my-key.jks | wl-copy` (or `xclip -sel clip` on X11).

Once the secrets are set, every push builds a signed release APK. Uninstall the old debug build once; after that, updates install over each other.

To build signed locally instead, put the keystore next to `settings.gradle` and create `keystore.properties`:

```properties
storeFile=my-key.jks
storePassword=YOUR_KEYSTORE_PASSWORD
keyAlias=YOUR_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

Then run `./gradlew assembleRelease`. `keystore.properties` and keystores are in `.gitignore`, so they won't be committed.

## Publishing a new version

Releases are numbered from `versionName` in `app/build.gradle`, so version 1.4 is published as release `v1.4`.

1. Open `app/build.gradle`.
2. Raise `versionCode` by 1 (for example 5 to 6). Android uses this number to decide that an APK is an update.
3. Set `versionName` to the new version (for example `"1.5"`).
4. Push to `main`. GitHub Actions builds the APK, signs it with your key and publishes it as release `v1.5`, marked as the latest.

A push that doesn't change `versionName` still builds the APK (download it from the run's **Artifacts**), but doesn't publish a release. Debug builds are never published.

## Project layout

```
app/src/main/java/io/github/techynature/nestsigner/
├── MainActivity.java          Mode switch and the "Make a key" screen
├── SignScreen.java            The "Sign an APK" screen
├── ApkFinderDialog.java       "Find APKs on this phone…" and its searchable list
├── ExtractScreen.java         The "Extract" screen
├── InstalledApps.java         Finds installed apps and their APK files
├── SafFolder.java             Lists files in a folder picked with the system picker
├── TreeWriter.java            Makes a new folder in a picked folder and writes files into it
├── Ui.java                    Shared view helpers
└── core/
    ├── KeystoreFactory.java   Generates the key, certificate and file in one call
    ├── CertInfo.java          Certificate name fields and their validation
    ├── CertBuilder.java       Builds the self-signed X.509 certificate
    ├── JksWriter.java         Writes the JKS file format
    ├── JksReader.java         Reads JKS files (Android can't on its own)
    ├── KeystoreLoader.java    Opens JKS / PKCS12 / BKS and unlocks a key
    ├── KeystoreException.java Friendly errors (wrong password, unsupported file…)
    ├── ApkSigning.java        Aligns, signs and verifies APKs with apksig
    ├── FolderPacker.java      Packs an unzipped APK folder back into an APK
    ├── ApkUnpacker.java       Unzips an APK into a folder, safely
    ├── RenamedFiles.java      Keeps files storage can't name, and their real names
    ├── ApkFinder.java         Walks storage folders looking for .apk files
    ├── ApkBundle.java         Writes a split app's APKs into one .apks file
    └── Der.java               Tiny ASN.1/DER encoder
```

Android has no built-in JKS support, so `JksWriter` and `JksReader` handle the format directly. It matches the JDK's own implementation byte for byte in structure, and was tested by loading the output with the JDK's `KeyStore`, `keytool -list -v`, `keytool -importkeystore`, and by signing and verifying a JAR with `jarsigner`.

The only dependency is Google's `apksig`.

## A word to users

Back up the `.jks` file and write down the keystore password, key password and alias. If any of them is lost, apps signed with that key can't be updated with the same signature.

## License

NestSigner is licensed under the [Apache License 2.0](LICENSE).
