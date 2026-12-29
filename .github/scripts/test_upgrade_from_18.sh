#!/usr/bin/env bash
set -euo pipefail

if [[ "${GITHUB_ACTIONS:-}" != "true" ]]; then
  echo "Este teste roda exclusivamente no emulador do GitHub Actions."
  exit 2
fi
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  echo "Emulador não confirmado. Nenhuma instalação foi alterada."
  exit 2
fi

: "${RUNNER_TEMP:?}"
CIDO_UPGRADE_VERSION=$(python3 -c "import tomllib; print(tomllib.load(open('gradle/libs.versions.toml', 'rb'))['versions']['appVersionName'])")
CIDO_UPGRADE_BASELINE_APK="$RUNNER_TEMP/cido-upgrade-18/app/build/outputs/apk/debug/app-debug.apk"
CIDO_UPGRADE_CANDIDATE_APK="app/build/outputs/apk/debug/app-debug.apk"
CIDO_UPGRADE_TEST_APK="app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
test -f "$CIDO_UPGRADE_BASELINE_APK"
test -f "$CIDO_UPGRADE_CANDIDATE_APK"
test -f "$CIDO_UPGRADE_TEST_APK"
mkdir -p build/upgrade-audit

adb install -r "$CIDO_UPGRADE_BASELINE_APK"
adb install -r "$CIDO_UPGRADE_TEST_APK"
adb shell am instrument -w -e class br.com.cido.UpgradeFrom18DeviceTest -e cidoUpgradeStage seed br.com.cido.test/androidx.test.runner.AndroidJUnitRunner | tee build/upgrade-audit/seed-18.txt
grep -qF 'OK (1 test)' build/upgrade-audit/seed-18.txt

# Keep the UID, Android Keystore and all app data. No uninstall/clear between versions.
adb shell am force-stop br.com.cido
adb install -r "$CIDO_UPGRADE_CANDIDATE_APK"
adb shell am instrument -w -e class br.com.cido.UpgradeFrom18DeviceTest -e cidoUpgradeStage verify -e cidoUpgradeVersion "$CIDO_UPGRADE_VERSION" br.com.cido.test/androidx.test.runner.AndroidJUnitRunner | tee build/upgrade-audit/verify-upgrade.txt
adb exec-out run-as br.com.cido cat no_backup/cido-upgrade-verified | tee build/upgrade-audit/upgrade-proof.txt
grep -qF 'CIDO_UPGRADE_VERIFIED' build/upgrade-audit/upgrade-proof.txt
grep -qF 'OK (1 test)' build/upgrade-audit/verify-upgrade.txt

adb shell am instrument -w -e class br.com.cido.DraftProcessDeathDeviceTest -e cidoDraftStage seed br.com.cido.test/androidx.test.runner.AndroidJUnitRunner | tee build/upgrade-audit/seed-drafts.txt
grep -qF 'OK (1 test)' build/upgrade-audit/seed-drafts.txt
adb shell am force-stop br.com.cido
adb shell am instrument -w -e class br.com.cido.DraftProcessDeathDeviceTest -e cidoDraftStage verify br.com.cido.test/androidx.test.runner.AndroidJUnitRunner | tee build/upgrade-audit/verify-process.txt
adb exec-out run-as br.com.cido cat no_backup/cido-draft-process-verified | tee build/upgrade-audit/process-proof.txt
grep -qF 'CIDO_PROCESS_RECOVERY_VERIFIED' build/upgrade-audit/process-proof.txt
grep -qF 'OK (1 test)' build/upgrade-audit/verify-process.txt
