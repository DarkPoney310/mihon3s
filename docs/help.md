# Help

## Sync

Sync is what mihon3s adds to Mihon. It is off until you set it up in **Settings → Sync**.

- **[Set up sync](sync/supabase-cloud.md)**, step by step, with a free project on Supabase.
- **[Use your own server](sync/supabase-self-hosted.md)** instead.

### What to expect

- **When it syncs**: a device sends its changes after a few seconds, and what you read when you leave the reader. The
  others get them at once if the app is open there, otherwise when you open it or from time to time in the background.
  **Settings → Sync → Sync now** does it at once, and says when it last worked.
- **What isn't synced**: downloads, extensions, the settings of extensions, tracker accounts, and the settings that only
  make sense on one device, such as those of its screen.
- **After signing in on a new device**, your library shows up first. The chapters come once you install the extensions
  listed in **Settings → Sync → Missing extensions**.

### Common problems

| What you see | What to do |
| --- | --- |
| A change doesn't show up on another device | Press **Sync now** on the device you made it on, then on the other. Both have to use the same project and the same email address. |
| "No connection to the service" | Check your connection. What you do meanwhile is sent afterwards. |
| "Your project is paused" | Supabase pauses free projects that aren't used for about a week. Open its dashboard and press **Resume project**. |
| "Your project isn't ready" | Run the [setup script](sync/supabase.sql) again in the **SQL Editor** of your project. Your data stays. |
| "You were logged out" | Log in again in **Settings → Sync**. |
| A manga has no chapters | Install its extension from **Missing extensions**. The chapters then come by themselves, or with a library update. |
| It only syncs when the app is open | Let mihon3s run in the background, in the battery settings of Android. |
| One device has the wrong library | **Replace this device's data** keeps only what is in the account. A backup of the device is saved first. |

The [setup guide](sync/supabase-cloud.md#when-it-doesnt-work) goes through the messages you can get while signing in.

## Everything else

The rest works as in Mihon, whose guides apply:

- [Getting started](https://mihon.app/docs/guides/getting-started)
- [Troubleshooting](https://mihon.app/docs/guides/troubleshooting/)
- [Trackers](https://mihon.app/docs/guides/tracking)
- [Backups](https://mihon.app/docs/guides/backups)
- [Reading files of your own](https://mihon.app/docs/guides/local-source/)

A source that doesn't load is up to its extension, which this project doesn't make. Ask those who publish it.

## Report a problem

1. Check that you have the [latest release](https://github.com/DarkPoney310/mihon3s/releases/latest), and that nobody
   has [reported it](https://github.com/DarkPoney310/mihon3s/issues) yet.
2. If the app crashed, press **Share crash logs** on the screen that says so, or in **Settings → Advanced**, and save the
   file.
3. [Open a report](https://github.com/DarkPoney310/mihon3s/issues/new/choose), say how to make it happen, and attach the
   file. Reports are public: never include your password or your Supabase key.

Please don't ask the Mihon team for help with this app.
