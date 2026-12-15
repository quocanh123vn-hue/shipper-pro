'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const SRC_DIR = path.join(ROOT, 'native', 'banknotify');
const ANDROID_JAVA_DIR = path.join(ROOT, 'android', 'app', 'src', 'main', 'java', 'com', 'shipper', 'pro');
const MANIFEST_PATH = path.join(ROOT, 'android', 'app', 'src', 'main', 'AndroidManifest.xml');
const MAIN_ACTIVITY_PATH = path.join(ANDROID_JAVA_DIR, 'MainActivity.java');
const BUILD_GRADLE_PATH = path.join(ROOT, 'android', 'app', 'build.gradle');

const JAVA_FILES = [
  'BankNotifyStore.java',
  'BankNotifyListenerService.java',
  'BankNotifyPlugin.java'
];

function assertExists(targetPath, label) {
  if (!fs.existsSync(targetPath)) {
    throw new Error(`Missing ${label}: ${targetPath}`);
  }
}

function copyNativeSources() {
  assertExists(SRC_DIR, 'native source directory');
  assertExists(ANDROID_JAVA_DIR, 'Android Java package directory');
  for (const file of JAVA_FILES) {
    const src = path.join(SRC_DIR, file);
    const dst = path.join(ANDROID_JAVA_DIR, file);
    assertExists(src, file);
    fs.copyFileSync(src, dst);
    console.log(`Copied ${file} -> ${path.relative(ROOT, dst)}`);
  }
}

function patchMainActivity() {
  assertExists(MAIN_ACTIVITY_PATH, 'MainActivity.java');
  let content = fs.readFileSync(MAIN_ACTIVITY_PATH, 'utf8');

  if (!/import\s+android\.os\.Bundle\s*;/.test(content)) {
    content = content.replace(
      /(package\s+com\.shipper\.pro\s*;\s*\r?\n)/,
      '$1\nimport android.os.Bundle;\n'
    );
  }

  if (!content.includes('registerPlugin(BankNotifyPlugin.class)')) {
    if (/super\.onCreate\s*\(/.test(content)) {
      content = content.replace(
        /([ \t]*)super\.onCreate\s*\(/,
        '$1registerPlugin(BankNotifyPlugin.class);\n$1super.onCreate('
      );
    } else if (/public\s+class\s+MainActivity\s+extends\s+BridgeActivity\s*\{\s*\}/.test(content)) {
      content = content.replace(
        /public\s+class\s+MainActivity\s+extends\s+BridgeActivity\s*\{\s*\}/,
        [
          'public class MainActivity extends BridgeActivity {',
          '    @Override',
          '    public void onCreate(Bundle savedInstanceState) {',
          '        registerPlugin(BankNotifyPlugin.class);',
          '        super.onCreate(savedInstanceState);',
          '    }',
          '}'
        ].join('\n')
      );
    } else {
      throw new Error('Unexpected MainActivity.java format; cannot safely inject registerPlugin(BankNotifyPlugin.class)');
    }
  }

  const regIdx = content.indexOf('registerPlugin(BankNotifyPlugin.class)');
  const superIdx = content.indexOf('super.onCreate(');
  if (regIdx === -1 || superIdx === -1 || regIdx > superIdx) {
    throw new Error('Verification failed: registerPlugin(BankNotifyPlugin.class) must appear before super.onCreate(');
  }

  fs.writeFileSync(MAIN_ACTIVITY_PATH, content, 'utf8');
  console.log('Verified MainActivity.java');
}

function patchManifest() {
  assertExists(MANIFEST_PATH, 'AndroidManifest.xml');
  let xml = fs.readFileSync(MANIFEST_PATH, 'utf8');

  const serviceBlock = [
    '        <service',
    '            android:name=".BankNotifyListenerService"',
    '            android:label="Shipper Pro Bank Notify"',
    '            android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"',
    '            android:exported="true">',
    '            <intent-filter>',
    '                <action android:name="android.service.notification.NotificationListenerService" />',
    '            </intent-filter>',
    '        </service>'
  ].join('\n');

  if (!xml.includes('BankNotifyListenerService')) {
    if (!xml.includes('</application>')) {
      throw new Error('AndroidManifest.xml missing </application> tag');
    }
    xml = xml.replace('</application>', `${serviceBlock}\n    </application>`);
  }

  if (/QUERY_ALL_PACKAGES|READ_SMS|RECEIVE_SMS/.test(xml)) {
    throw new Error('AndroidManifest.xml must not contain QUERY_ALL_PACKAGES or SMS permissions');
  }
  if (!xml.includes('BankNotifyListenerService') || !xml.includes('android.permission.BIND_NOTIFICATION_LISTENER_SERVICE')) {
    throw new Error('Verification failed: BankNotifyListenerService missing from AndroidManifest.xml');
  }

  fs.writeFileSync(MANIFEST_PATH, xml, 'utf8');
  console.log('Verified AndroidManifest.xml');
}

function patchBuildGradle() {
  if (!process.env.CI || !fs.existsSync(BUILD_GRADLE_PATH)) return;
  let gradle = fs.readFileSync(BUILD_GRADLE_PATH, 'utf8');
  if (!gradle.includes('signingConfigs')) {
    if (!/^[ \t]*buildTypes\s*\{/m.test(gradle)) {
      throw new Error('Unexpected build.gradle format; missing buildTypes block');
    }
    const block = [
      '    signingConfigs {',
      '        debug {',
      '            storeFile file("${System.getProperty(\'user.home\')}/.android/debug.keystore")',
      '            storePassword "android"',
      '            keyAlias "androiddebugkey"',
      '            keyPassword "android"',
      '        }',
      '    }',
      '    buildTypes {',
      '        debug {',
      '            signingConfig signingConfigs.debug',
      '        }'
    ].join('\n');
    gradle = gradle.replace(/^[ \t]*buildTypes\s*\{/m, block);
    fs.writeFileSync(BUILD_GRADLE_PATH, gradle, 'utf8');
  }
  if (!gradle.includes('signingConfig signingConfigs.debug')) {
    throw new Error('Verification failed: signingConfig signingConfigs.debug missing from build.gradle');
  }
  console.log('Verified build.gradle debug signingConfig');
}

function main() {
  copyNativeSources();
  patchMainActivity();
  patchManifest();
  patchBuildGradle();
  console.log('BankNotify native injection complete.');
}

main();
