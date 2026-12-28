# Mohnish Island — Source Notes (v4.2.82, CORRECTED)

- versionName: 4.2.82
- versionCode: 509
- applicationId: com.mohnish.island
- minSdk: 28 (Android 9+)
- This corrected zip replaces the earlier v4.2.82 source zip.
  The earlier zip was missing `app/build.gradle.kts` (the file that
  carries the version) and its notes said versionCode 508.
  This zip includes `app/build.gradle.kts` with
  versionName 4.2.82 and versionCode 509, matching the APKs.
- No INTERNET permission in the app.
- Sanitized for distribution: no keystore, no local.properties,
  no proxy/truststore settings. `gradle.properties` is a clean
  public version. Release signing is read from environment
  variables only (KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS,
  KEY_PASSWORD); no production key or password is in this zip.
  The only password literal in app/build.gradle.kts is the
  standard throwaway Android debug keystore password ("android")
  for the pettest debug variant; that keystore file is not included.
- Build: ./gradlew :app:assembleRelease
  (add -Pabi=arm64 for the smaller arm64-only APK;
  default build is universal incl. 32-bit armeabi-v7a)
- Licence: MIT (see LICENSE). Third-party notices in NOTICE.
