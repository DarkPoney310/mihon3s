# Privacy

mihon3s has no server, no analytics and no advertising. The only thing its developer gets is crash reports, and you can
turn them off.

## Crash reports

When the app crashes, or runs into an error it didn't expect, a report goes to
[Firebase Crashlytics](https://firebase.google.com/support/privacy), a service of Google. It is only used to find and fix
the problem, and holds:

- the error and where it happened in the app. The message of an error can name what the app was working on, such as the
  address of a page;
- the model of your device, its Android version, its free memory and storage, and the version of the app;
- a random number for this installation, which tells whether a crash happens to one person or many. It isn't linked to
  your name, email address or accounts.

Your library, history and sync account aren't part of it. Firebase also counts how often the app is opened, with that same
random number, to tell how many times it goes well.

To stop all of this, turn off **Send crash logs** on the first launch or in **Settings → Security and privacy**. The
version whose name ends with `-foss` doesn't have Firebase at all.

## Everything else

What you do stays on your device, except for what these parts of the app need. Each one talks directly to its service,
under the privacy policy of that service:

- **Extensions and sources**: the sites you browse and read from see your requests, as with a web browser. Extensions
  aren't made by this project.
- **Extension stores**: the ones you add are contacted to list and update extensions.
- **Trackers**: the ones you log in to receive your progress on the entries you track.
- **Sync**: if you set it up, your library, progress, history and settings go to the Supabase project you gave, which
  belongs to you. Whoever manages that project can read them. Your sources' settings and tracker accounts aren't sent.
- **App updates**: GitHub is asked for the latest release of this repository.
- **DNS over HTTPS**: if you turn it on in the settings, the provider you pick sees the names of the sites you visit.

To erase everything, uninstall the app, and delete your Supabase project if you made one.
