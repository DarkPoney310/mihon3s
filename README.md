<div align="center">

<img src="./.github/assets/logo.png" alt="mihon3s logo" title="mihon3s logo" width="112"/>

# mihon3s

### Your manga, the same on all your devices

A fork of [Mihon](https://github.com/mihonapp/mihon), the open source manga reader for Android, with true multi-device
sync and **no server of ours in between**.

[![Release](https://img.shields.io/github/v/release/DarkPoney310/mihon3s?label=Release&labelColor=10223A&color=4FB3E8)](https://github.com/DarkPoney310/mihon3s/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/DarkPoney310/mihon3s/total?label=Downloads&labelColor=10223A&color=4FB3E8)](https://github.com/DarkPoney310/mihon3s/releases)
[![CI](https://img.shields.io/github/actions/workflow/status/DarkPoney310/mihon3s/build.yml?branch=main&label=CI&labelColor=10223A)](https://github.com/DarkPoney310/mihon3s/actions/workflows/build.yml)
[![License: Apache-2.0](https://img.shields.io/github/license/DarkPoney310/mihon3s?label=License&labelColor=10223A&color=4FB3E8)](/LICENSE)

**[Download](#download)** · **[What it adds](#what-mihon3s-adds)** · **[Set up sync](#set-up-sync)** · **[FAQ](#faq)** ·
**[Help](docs/help.md)** · **[Changelog](CHANGELOG.md)**

<br/>

<img src="./.github/assets/screenshots/library.png" alt="The library" width="24%"/>
<img src="./.github/assets/screenshots/updates.png" alt="Updates, grouped by manga" width="24%"/>
<img src="./.github/assets/screenshots/sync.png" alt="The sync settings" width="24%"/>
<img src="./.github/assets/screenshots/welcome.png" alt="Sync offered on first launch" width="24%"/>

</div>

## Why mihon3s?

Read ten chapters on your phone, pick up your tablet, and be at the right page. Mihon doesn't do that: it can back up a
library, not keep two of them alike. mihon3s does, and your reading list still doesn't belong to anyone but you.

The three S are the yokai's three eyes: **sync, share, social**. The first one is open. The other two are where the
project wants to go.

## Download

Get the app from the **[latest release](https://github.com/DarkPoney310/mihon3s/releases/latest)**. Take the one
named `mihon3s-arm64-v8a-v…apk`, which suits almost every recent phone and tablet. If Android refuses to install it, take
`mihon3s-v…apk`: it is bigger, as it works on every device.

The one that ends with `-foss.apk` has nothing from Google in it, and doesn't send crash reports.

- Requires Android 8.0 or higher.
- Installs next to Mihon, and doesn't touch it.
- Tells you when there is an update.

Coming from Mihon or another fork? Make a backup there and restore it in mihon3s.

## What mihon3s adds

### Sync between your devices

| | |
| --- | --- |
| **What is synced** | Library, categories, read chapters and pages, bookmarks, history, tracker links, settings |
| **Where it goes** | A free [Supabase](https://supabase.com) project of your own, or a server you host |
| **When** | Live between open devices, in the background, and as soon as you are online again |
| **If two devices disagree** | Each change is merged on its own, and the latest wins. A device that was away doesn't undo the others |
| **On a new device** | It lists the extensions and extension stores of the others, to add them in a tap, then completes the chapters |

### And also

- **Grouped updates**: the chapters a manga got on the same day share one row, which shows the next one to read.
- **A restore you can follow**: how far it is, what went wrong, and a button to hide it and keep reading.
- **A three-eyed yokai** on the icon, the launch screen and the empty screens.
- **No tracking**: no analytics and no ads. Crash reports can be turned off. See the [privacy page](docs/privacy.md).

### Next to Mihon

| | Mihon | mihon3s |
| --- | :---: | :---: |
| Reader, extensions, trackers, downloads, backups | ✅ | ✅ |
| Same library on several devices | — | ✅ |
| Updates grouped by manga | — | ✅ |
| Progress window for restores | — | ✅ |
| Made by a large team, for years | ✅ | — |

mihon3s follows Mihon and takes in its changes. If you only read on one device, Mihon is all you need.

## Set up sync

It takes about ten minutes, once:

1. Create a free project on [Supabase](https://supabase.com) and run [one script](docs/sync/supabase.sql) in it.
2. In the app, open **Settings → Sync → Set up sync** and create your account.
3. On your other devices, log in with the same project, email address and password.

The **[step-by-step guide](docs/sync/supabase-cloud.md)** goes through all of it. To run everything yourself, there is one
for [your own server](docs/sync/supabase-self-hosted.md) too.

## FAQ

<details>
<summary><b>Do you see what I read?</b></summary>

No. The app talks to your Supabase project directly, and this project has no server. Whoever manages the Supabase project
can read what is in it, so use one of your own or of someone you trust.
</details>

<details>
<summary><b>Is it really free?</b></summary>

Yes. The free plan of Supabase has 500 MB, and a library of about 950 manga with 66,000 read chapters took 16 MB. A free
project is paused when it isn't used for about a week: the app tells you, and sends your changes once you resume it.
</details>

<details>
<summary><b>Do I have to use sync?</b></summary>

No. Without it, mihon3s works like Mihon.
</details>

<details>
<summary><b>Are downloaded chapters and extensions synced?</b></summary>

No. Downloads stay on each device. Extensions have to be installed on each one, but the app lists those that are missing.
</details>

<details>
<summary><b>Can I use the extensions and guides of Mihon?</b></summary>

Yes to both. The [guides of Mihon](https://mihon.app/docs/guides/getting-started) apply to everything mihon3s has in
common with it. mihon3s doesn't make or fix any extension.
</details>

## Help and contributing

Something doesn't work? See the [help page](docs/help.md), or
[report a problem](https://github.com/DarkPoney310/mihon3s/issues/new/choose).

[Contributing guide](CONTRIBUTING.md) · [Code of conduct](CODE_OF_CONDUCT.md) ·
[Publishing a release](docs/releases.md)

mihon3s isn't affiliated with Mihon. Please don't ask its team for help with this app.

### Credits

mihon3s stands on the work of everyone who made [Mihon](https://github.com/mihonapp/mihon/graphs/contributors), and
Tachiyomi before it. Grouped updates are inspired by [TachiyomiJ2K](https://github.com/Jays2Kings/tachiyomiJ2K). Thank
you!

The series in the screenshots are made up.

### Disclaimer

The developer(s) of this application does not have any affiliation with the content providers available, and this
application hosts zero content.

### License

<pre>
Copyright © 2015 Javier Tomás
Copyright © 2024 Mihon Open Source Project

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
</pre>
