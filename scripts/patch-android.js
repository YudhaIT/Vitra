const fs = require('fs');
const path = require('path');

const javaDir = 'android/app/src/main/java/com/vitra/music';
fs.mkdirSync(javaDir, { recursive: true });
for (const f of ['MainActivity.java', 'YTMusicPlugin.java', 'MediaPlaybackService.java']) {
  fs.copyFileSync(path.join('native', f), path.join(javaDir, f));
}

// 1. Tambah JitPack ke android/build.gradle
let rootGradle = fs.readFileSync('android/build.gradle', 'utf8');
if (!rootGradle.includes('jitpack.io')) {
  rootGradle = rootGradle.replace(/mavenCentral\(\)/g, "mavenCentral()\n        maven { url 'https://jitpack.io' }");
  fs.writeFileSync('android/build.gradle', rootGradle);
}

// 2. Tambah NewPipeExtractor + Media3 + Desugaring ke android/app/build.gradle
let appGradle = fs.readFileSync('android/app/build.gradle', 'utf8');
if (!appGradle.includes('NewPipeExtractor')) {
  appGradle = appGradle.replace(
    'android {',
    `android {
    compileOptions {
        coreLibraryDesugaringEnabled true
        sourceCompatibility JavaVersion.VERSION_17
        targetCompatibility JavaVersion.VERSION_17
    }`
  );
  appGradle = appGradle.replace(
    'dependencies {',
    `dependencies {
    coreLibraryDesugaring 'com.android.tools:desugar_jdk_libs:2.0.4'
    implementation 'com.github.TeamNewPipe:NewPipeExtractor:v0.24.5'
    implementation 'androidx.media3:media3-exoplayer:1.4.1'
    implementation 'androidx.media3:media3-session:1.4.1'
    implementation 'androidx.media3:media3-datasource:1.4.1'`
  );
  fs.writeFileSync('android/app/build.gradle', appGradle);
}

// 3. Patch AndroidManifest.xml (izin background + service)
const mfPath = 'android/app/src/main/AndroidManifest.xml';
let mf = fs.readFileSync(mfPath, 'utf8');
if (!mf.includes('FOREGROUND_SERVICE_MEDIA_PLAYBACK')) {
  mf = mf.replace(
    '<application',
    `<uses-permission android:name="android.permission.WAKE_LOCK" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

    <application`
  );
}
if (!mf.includes('MediaPlaybackService')) {
  mf = mf.replace(
    '</application>',
    `        <service android:name=".MediaPlaybackService" android:exported="false" android:foregroundServiceType="mediaPlayback" />
    </application>`
  );
}
fs.writeFileSync(mfPath, mf);
console.log('Android native patch OK');
