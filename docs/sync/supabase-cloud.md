# Set up sync with Supabase

mihon3s keeps your library, categories, reading progress, history, tracker links and settings the same on all your
devices. It has no server of its own: your data goes to a [Supabase](https://supabase.com) project that belongs to you.
The free plan is enough. Setting it up takes about ten minutes and is done once, best on a computer.

To run everything on your own server instead, see [Sync with your own Supabase server](supabase-self-hosted.md).

## 1. Create a project

1. Sign up on [supabase.com](https://supabase.com/dashboard).
2. Create a **new project**. Pick the region closest to you and let it generate a database password. The app never
   asks for that password, but keep it somewhere safe.
3. Wait until the project is ready, which can take a minute or two.

## 2. Prepare it

1. Open [supabase.sql](supabase.sql) and copy all of it.
2. In your project, open the **SQL Editor**, paste it in a new query and press **Run**. Supabase may warn that the query
   has destructive operations: it only replaces its own rules and functions.

It creates two tables that each user can only see their own rows of, and turns on the real-time updates between your
devices. If an update of the app says that your project isn't ready, run the latest version of the script again. Your data
stays.

## 3. Let yourself in

New projects send a link to confirm each new email address, and Supabase only sends it to the members of your
organization. The simplest is to do without:

1. Open **Authentication**, then **Sign In / Providers**, then **Email**.
2. Turn off **Confirm email** and save.

## 4. Connect your devices

You need two things from your project, which the **Connect** button at the top of the dashboard shows:

- the **project URL**, such as `https://abcdefgh.supabase.co`;
- the **publishable key**, which starts with `sb_publishable_`. The older `anon` key works too.

Never use the secret key or the `service_role` key. They give access to everything in the project, and the app refuses
them.

On your first device:

1. Open **Settings → Sync → Set up sync**.
2. Enter the URL, the key, your email address and a new password of your choice.
3. Press **Create an account**.

On the others, enter the same and press **Login**. What is on each device is merged with the account, and nothing is lost.

## 5. Close the door

Once your account is made, nobody else needs one. In **Authentication → Sign In / Providers**, turn off **Allow new users
to sign up**. Leave it on if you share the project with people you trust: each of them only sees their own data, but all
of you share the storage.

## Good to know

- **Extensions** have to be installed on each device. **Settings → Sync → Missing extensions** lists those of your other
  devices.
- **Some settings stay on each device**: those about its screen, storage, security and background updates, those that name
  categories, and the settings of extensions, as some of them hold passwords.
- **Tracker accounts** have to be connected on each device.
- **Storage**: the free plan has 500 MB. The app warns you at 70%, and at 90% it stops sending history older than six
  months. It never deletes anything from your devices.
- **Paused project**: Supabase pauses free projects that aren't used for about a week. Open the dashboard and press
  **Resume project** within 90 days. What you read meanwhile is sent afterwards.
- **Leaving**: **Log out** keeps everything on the device. To erase your data from the service, delete the project from its
  settings in the dashboard.

## When it doesn't work

| The app says | What to do |
| --- | --- |
| There is no Supabase project at this address | Check the URL. It ends with `.supabase.co`. |
| The project refused this key | Copy the publishable key again. |
| Wrong email address or password | Make an account first with **Create an account**. |
| Open the link you were sent by email | Do step 3. For an account made before that, confirm it in **Authentication → Users**, or delete it and create it again. |
| Your project isn't ready | Run [supabase.sql](supabase.sql) again, as in step 2. |
| Your project is paused | Resume it from the dashboard. |
| Sync storage is full | Make space in the project or change its plan. Your changes wait on the device. |
