# Sync with your own Supabase server

This is for those who already run a server and know their way around Docker. If you don't,
[a free Supabase project](supabase-cloud.md) does the same with much less work.

## 1. Run Supabase

Follow [Self-Hosting with Docker](https://supabase.com/docs/guides/self-hosting/docker). Generate your own keys and
passwords as it says, as the ones in the example are public.

The app needs the database, the authentication, the REST API, the real-time service and the gateway in front of them. The
others, such as storage and functions, can be left out.

In `.env`, before you start it:

- set `SUPABASE_PUBLIC_URL` to the address your phone will use;
- set `ENABLE_EMAIL_AUTOCONFIRM=true`, unless you have set up a mail server.

## 2. Prepare it

Open the dashboard of your server, then the **SQL Editor**. Paste all of [supabase.sql](supabase.sql) and press **Run**.

## 3. Make it reachable from your phone

- **From everywhere**: put a [reverse proxy with HTTPS](https://supabase.com/docs/guides/self-hosting/self-hosted-proxy-https)
  in front of the gateway. It has to let WebSocket connections through, or changes only arrive when the app syncs by
  itself.
- **At home only**: `http://` followed by a local address, such as `http://192.168.1.10:8000`, works too. The connection
  isn't encrypted, so the app warns you. Away from home, changes wait on the device until you are back.

The app refuses `http://` for any address outside of the local network, as your password would be sent in clear.

## 4. Connect your devices

1. Open **Settings → Sync → Set up sync**.
2. Enter the address, the key, your email address and a new password of your choice. The key is
   `SUPABASE_PUBLISHABLE_KEY` in `.env`, or `ANON_KEY` on older versions. Never use the secret or `SERVICE_ROLE_KEY`.
3. Press **Create an account** on the first device and **Login** on the others.

Then set `DISABLE_SIGNUP=true` in `.env` and start the authentication service again, so that nobody else can make an
account.

## Good to know

- The app doesn't know how much space your server has, so it shows what your data takes and never warns you.
- Back up the database as you would any other. Each device also keeps everything, and can fill an empty server again: change
  the project in **Settings → Sync**, or log in to a new account.
- What [the other guide](supabase-cloud.md#good-to-know) says about extensions, settings and trackers applies here too.
