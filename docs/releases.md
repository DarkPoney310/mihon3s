# Publishing a release

GitHub builds, signs and publishes the app each time a tag starting with `v` is pushed, such as `v1.0.1`. The app
looks at the latest published release of this repository to offer updates, so a release reaches every device by itself.

## Once: the signing key

Every release has to be signed with the same key, or Android refuses to install it over the previous one. Keep the key
and its passwords somewhere safe: without them, no update can reach the devices that have the app.

1. Create the key with the `keytool` that comes with Java or Android Studio. On Windows, in PowerShell:

   ```powershell
   & "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore "$HOME\mihon3s.keystore" -alias mihon3s -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=mihon3s"
   ```

   On Linux or macOS:

   ```sh
   keytool -genkeypair -v -keystore ~/mihon3s.keystore -alias mihon3s -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=mihon3s"
   ```

2. Turn it into text. On Windows, in PowerShell:

   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\mihon3s.keystore")) | Set-Clipboard
   ```

   On Linux or macOS: `base64 < ~/mihon3s.keystore`.

3. In the repository on GitHub, open **Settings → Secrets and variables → Actions** and add these repository secrets:

   | Name | Value |
   | --- | --- |
   | `SIGNING_KEY` | the text of step 2 |
   | `KEY_STORE_PASSWORD` | the password of the keystore |
   | `ALIAS` | `mihon3s`, or the alias you chose |
   | `KEY_PASSWORD` | the password of the key, the same as the keystore's unless you chose another |

Never commit the keystore or its passwords.

## Crash reports

Releases send their crashes to the Firebase project of `app/google-services.json`, under **Crashlytics** in the
[Firebase console](https://console.firebase.google.com). Builds made on a computer and the `-foss` ones don't. The file
isn't a secret: every APK holds what is in it. To use another project, add an Android app named `app.mihon3s` to it and
replace the file.

## Each release

1. Raise `versionName` in `app/build.gradle.kts`, such as `1.0.0` to `1.0.1`. The app only offers a release whose
   number is higher than its own.
2. Move the entries under `[Unreleased]` in `CHANGELOG.md` to a section for that version.
3. Commit, push to `main`, then tag and push the tag:

   ```sh
   git tag v1.0.1
   git push origin v1.0.1
   ```

The **Release** workflow then builds every APK, signs it and publishes the release. It takes about ten minutes.

## Installing it for the first time

A build made on a computer is signed with another key, so Android won't install a release over it. Uninstall that one
first. With sync on, signing in again on the new install brings everything back.
