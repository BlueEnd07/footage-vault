# Footage Vault for Android

Backs up your phone's videos straight to your own YouTube channel, with no PC and no server. It has a Google
Photos-style gallery on top. It needs Android 11 or newer.

## Install

### 1. Google Cloud: add an Android key (one time)

Use the same Google Cloud project as the PC app, or create one: follow [SETUP.md](../SETUP.md) steps 1 and
2.1–2.6 (channel, project, YouTube Data API, consent screen, your Gmail as a test user). Then:

1. Open **Google Auth Platform → Clients → Create client**.
2. Choose application type **Android**.
3. Enter these values:
   - **Package name:** `com.footagevault.app`
   - **SHA-1 certificate fingerprint:** the fingerprint of the key the app is signed with.
     Releases from 1.13.3 (versionCode 23) use
     `49:AA:78:6F:93:FF:A7:98:DB:F5:B5:04:BF:E8:8D:A2:1D:45:A5:BE`; older releases use
     `A0:47:5F:E8:32:05:AE:9A:F3:47:34:5A:AF:7A:69:86:E2:49:6B:EC`. Add both (a second Android client is fine)
     during the changeover. If you build the app yourself with your own key, use that key's SHA-1
     ([release.md](release.md)).
4. Click **Create**. You don't need to download anything, and the app contains no secret.

### 2. Install the app

1. On the phone, download **`FootageVault.apk`** from the latest release.
2. Open it and tap **Install**. Android asks once to allow installs from your browser; allow it.
3. Open Footage Vault:
   - **Allow access** to videos (choose *Allow all*). Location access is used for the map, and notifications for
     backup updates.
   - **Sign in with Google**: pick the account that owns your channel. At *"Google hasn't verified this app"*,
     tap **Continue**, then allow YouTube access.
   - Choose **Back up everything** or **Only new videos from now on**. Videos already on your channel (for example,
     uploaded by the PC app) are recognised by name and length, and aren't uploaded again.

### Updates

The app checks this repo's Releases. When a new version is out, an **Update available** card appears on the
Videos screen: tap **Update**, then **Install**. The first time, Android asks you to allow Footage Vault to install
apps; switch it on, go back and tap Update again. You can also check by hand in **Settings → App version**.

If you installed a version before 1.13.3, the first update to 1.13.3 (or later) can't be installed over it because it
uses a new signing key: uninstall Footage Vault, install the new APK from Releases, and sign in again. Your videos stay
on YouTube. After signing in, choose **Only new videos** so the ones already backed up aren't uploaded again.

## Backup

- New videos in the folders you picked (**Settings → Folders to back up**, *Camera* by default) are uploaded in the
  background about every 15 minutes, and right away when you open the app.
- **Only on Wi-Fi** is on by default. **Only while charging** and **Pause backup** are in Settings.
- Uploads continue where they stopped, even after the app or phone restarts.
- A progress notification shows while uploading. When videos are safely backed up you get
  **"Free up X GB"**, and if something fails, **"Upload problem"**.
- **Privacy of new uploads:** *Private* (only you) or *Unlisted* (anyone with the link). YouTube makes uploads from
  apps that haven't passed its API audit private. With *Unlisted* chosen, the app asks YouTube to switch each upload
  to unlisted once it's finished, and stops asking if YouTube refuses.
- **Make unlisted:** select videos → **⋮ → Make unlisted**, or **Settings → Privacy → Make N private videos
  unlisted**. Unlisted videos play inside the app. Each change uses about 50 of YouTube's 10,000 daily units. If
  YouTube refuses, the app shows the route that always works: YouTube Studio → Content → select all → Edit →
  Visibility → Unlisted.
- The status pill at the top shows the state: **Backed up**, **N left**, **N waiting** (for Wi-Fi), **N to move**
  (Telegram videos waiting for the night), **Paused**, **Daily limit** or **problems**.
- **GIFs are skipped.** WhatsApp and keyboard "GIFs" are saved as tiny videos (for example in a *WhatsApp Animated
  Gifs* folder). Anything with "GIF" in its folder or file name is not shown and not uploaded. GIFs uploaded by older
  versions stay on YouTube until you delete them.

## Photos and short videos on Telegram

Long videos go to YouTube. **Photos and short videos** can go to a **private channel in your own Telegram
account**, as the original files: no re-encoding, no YouTube daily limit, and one gallery for both.

Set it up once in **Settings → Telegram · photos and short videos**:
1. Open **my.telegram.org**, sign in with your phone number, tap **API development tools** and create an app (any
   name and short name). Copy **App api_id** and **App api_hash** into the card, then tap **Connect**. They're
   stored only on the phone.
2. Enter your phone number, then the login code Telegram sends you (and your two-step verification password, if
   you have one).
3. The app finds or makes a private channel called **Footage Vault**, owned by you. Tap **Allow photos** so it can
   read your photos.
4. Choose which videos go to Telegram: none, or up to 1, 3 (default), 5 or 10 minutes long.

- Photos and short videos from your backup folders upload in the background, under the same Wi-Fi / charging rules.
  Each one is posted to the channel as a file, with its name, date and GPS in the caption.
- In the gallery they sit with your videos. A small paper-plane mark means "on Telegram"; photos open full size with
  pinch-to-zoom. Info says *Backed up to Telegram (original file)*.
- **Delete everywhere** removes the Telegram post too.
- **Free up space** includes Telegram items: each post is checked first (still there, whole file). Afterwards
  the gallery keeps a preview, and opening one downloads the original from Telegram (it's cached, so the second
  time is instant). **Open in Telegram** is there if loading fails.
- Other devices and the PC app don't show Telegram items yet.
- **Move to YouTube:** if you'd rather have your videos on YouTube, **Settings → Telegram → Videos on Telegram →
  Move to YouTube** sends every video that's only on Telegram to your channel, and switches *Videos to Telegram* to
  **None**, so new videos go to YouTube too. Photos stay on Telegram (YouTube can't hold photos).
  - It runs in the background with the normal backup, after anything new that's waiting. Videos still on the phone
    upload from there; the others are fetched back from Telegram a few at a time, and each fetched copy is removed
    once YouTube has the video. **Library → Uploading** shows them as *Moving here from Telegram*.
  - So a big move doesn't use up YouTube's daily limit before your new videos get a turn, it goes at a set pace:
    **Videos to move a day** (10 by default; 5, 20, 50 or no limit) and **Only at night** (on by default: moves start
    between 10 PM and 6 AM). Both are under **Videos on Telegram**. New videos still upload any time, and before the
    moving ones. The day is YouTube's, which starts at midnight Pacific time (12:30 or 1:30 PM in India), so one night
    never takes two days' worth. A video that's half uploaded in the morning still finishes.
  - A big move takes several days. It picks up again by itself; **Library → Uploading → Moving from Telegram later**
    lists what's still to come and when it starts.
  - **Delete them from Telegram afterwards** is off by default: the original files stay in your channel as well.
    With it on, each Telegram post is deleted only after YouTube has finished processing the video and reports the
    same length. You can also do it later with **Delete from Telegram** in the same place. YouTube keeps its own
    re-encoded copy and doesn't give videos back to apps, so **Download to phone** needs the Telegram file.
  - **Stop moving** leaves the videos that haven't gone up yet on Telegram.
- **Disconnect Telegram** signs out on this phone. The channel and its files stay in your Telegram account.
- Telegram's rules don't promise to keep files forever, so don't treat it as the only copy of anything irreplaceable.

## From Google Photos

Photos and videos that are in Google Photos can be backed up too:

1. **Library → Add from Google Photos.** Your phone's photo picker opens. It lists what's on the phone and, when
   the picker is linked to Google Photos, your Google Photos library and albums.
2. Tick what you want and confirm (the picker takes up to 100 at a time).
3. Tap **Back up**. The app opens **Uploading**, which shows how it's going.

That's all. What happens next, by itself:

- Everything is first **copied into the app**, three at a time. A card at the top of **Videos** and **Uploading**
  shows "Copying from Google Photos · 3 of 12", and there's a notification. You can close the app.
- **Uploads start when everything is copied**, so the two don't share the connection. Then they back up like the
  phone's own, under the same Wi-Fi / charging rules, with their **file name, recording date and GPS** from the files.
- The app's copies are deleted once the backup is done.
- **Stop** (on the copying card) cancels the import: what was copied so far is removed and nothing of it is backed
  up. Your Google Photos are not touched.

Good to know:

- **Can't see your Google Photos in the picker?** In the picker, tap **⋮ → Cloud media app → Google Photos**.
  **Settings → Add from Google Photos → Picker settings** opens the same setting. The app explains this the first
  time you tap Add from Google Photos.
- **Album:** on the Back up screen, **Add to an album** lets you type a name or tap one of your albums. They go into
  that album (a YouTube playlist, made if it doesn't exist).
- **A whole album at once:** in Google Photos, open the album, select everything, tap **Share → Footage Vault**.
  You land on the same Back up screen.
- Things already in your library (same file name and size or length) are skipped, and the app checks your channel
  before uploading, so nothing goes up twice.
- Photos go to Telegram, so connect it first (Settings → Telegram); otherwise they wait. GIFs are left out.
- Google Photos downloads cloud-only videos while they're copied, so you need free space for the batch. Big batches
  are best done on Wi-Fi.
- Pasting an album link isn't possible: Google no longer lets apps read Google Photos albums or share links.
  For a whole library, use the PC app's [Takeout import](pc-guide.md).

## Gallery

- **Videos** tab: everything on your phone and on your channel, newest first, under Today / Yesterday / day headers.
- **Pinch** with two fingers to change the tile size. Zoom all the way out for the **month view**.
- **Big tiles:** at the two roomiest sizes, a busy day shows some tiles big (2×2), like Google Photos. Videos and
  favourites are picked first. A big video that's on the phone plays by itself, silently and on a loop, after a
  moment.
- **Date scroller:** while scrolling, grab the handle on the right edge to jump through months.
- **Badges on tiles:**
  - **red cloud**: not backed up yet
  - **red !**: backup failed
  - **ring**: uploading
  - **♥**: favourite
- **Select:** long-press a video, or tap a day's circle to select the whole day. The top bar then offers
  **Favourite**, **Share**, **Add to album** and **Delete**, and **⋮** has **Download to phone**, **Change date** and
  **Make unlisted**.
- **Download to phone:** saves the selected photos and videos back into the phone's gallery, in a **Footage Vault**
  folder (under Movies and Pictures), as the original files. A card at the top shows how far it is, with **Stop**.
  They count as "on the phone" again, so **Free up space** can remove them later.
  - This works for everything that's on **Telegram**. A video that lives **only on YouTube** can't be downloaded by
    the app, because YouTube doesn't give videos back to apps. The app says how many those are and opens YouTube
    Studio, where you can download your own videos (Content → ⋮ next to the video → Download).
- **Pull down** to refresh from YouTube.

## Watching

- **Tap** a video to open it. It grows out of its tile.
  - **On the phone:** plays right there.
  - **Unlisted / public, only on YouTube:** plays straight away in YouTube's player inside the app.
  - **Private, only on YouTube:** YouTube only plays these in its own app, so you get **Play on YouTube**.
    Make videos unlisted in YouTube Studio to play them inside Footage Vault.
- **Delete** from the viewer: the photo or video shrinks away and the next one takes its place.
- **Swipe left/right** for the next or previous video (also inside the YouTube player). **Swipe down** to close.
- **Double-tap** the left or right side to skip 10 seconds.
- Long videos **resume** where you stopped.
- The bottom bar has **Share**, **Favourite**, **Edit** (photos), **Info** (date, place, size, backup status),
  **Add to** (album) and **Delete**.
- **Sharing several videos** from the selection bar asks: **One playlist link** (a new unlisted YouTube playlist of
  them, in the order they were shot; private ones are made unlisted so others can watch) or **Send the files**.
- **Share** sends the files themselves: photos as images, videos as video files. Ones that are only in your backup
  are fetched first. A video that lives only on YouTube is shared as its link.
- **Photos:** pinch or double-tap to zoom. A photo that's only on Telegram shows its preview at once and sharpens when
  the original has loaded; the photos next to it load ahead, so swiping is instant.
- **Edit** (photos): **Crop** (free, original, 1:1, 4:5, 16:9, 9:16) and **Rotate**, **Adjust** (brightness,
  contrast, saturation, warmth) and **Filters** (Vivid, Warm, Cool, B&W, Fade, Punch). **Save copy** saves a new
  photo in the Camera folder with the same date and place, so it sits next to the original and is backed up too.
  The original is never changed.
- In the **YouTube player**, touch the screen to show ← back, **♡ Favourite** and **🗑 Delete** at the top.

## Deleting

**Delete** (selection bar, viewer, or the YouTube player) asks what you want:
- **Delete from phone:** frees space and keeps the YouTube copy. Videos still processing on YouTube are kept
  until they're done.
- **Delete everywhere** (or **Delete from YouTube**): removes the video from your channel permanently, and from
  the phone too. Android asks to confirm the phone part.

A phone video whose YouTube copy you deleted is marked **don't back up**, so it isn't uploaded again by itself.

## Library

- **Favourites, Uploading, Free up space, Problems:** quick lists.
  When some videos didn't back up, a card at the top offers **Retry all**.
- **Uploading** shows each video uploading right now with its speed and time left, then what didn't back up
  (**Retry all**), what's next and what YouTube is still processing. **Pause** stops after the piece being sent;
  **Resume** continues from there.
- **Duplicates:** copies of the same video side by side, so you can delete the extras one by one, or tap
  **Delete all duplicates** to keep one copy of each set (backed up on YouTube first, then on the phone) and delete the
  rest. Extra YouTube copies are only deleted when the kept copy is safely on YouTube; copies still uploading are left.
  - **Copies** means the same length, plus the same file name, recording time or size.
  - **Delete on phone:** removes that phone copy. Android asks first.
  - **Delete on YouTube:** permanently deletes that copy from your channel.
- **Events:** clips recorded less than 3 hours apart, grouped automatically. Tap one, then **Save as album**.
- **Albums:** these are your channel's playlists. Changes go both ways.
  - **New album:** pick a name. It's created as a private playlist.
  - **Add to album:** select videos (or open one), then tap **Add to**. A video can be added once it's backed up.
  - **Share:** opens the album and sends its YouTube playlist link. A private album is made **unlisted** first,
    after asking. Private videos inside it won't play for others, and the app tells you how many there are.
  - **Rename / Delete album:** deleting an album deletes the playlist, never the videos.
- **Map** tab: clips where they were shot. This needs the camera's location setting (Camera → Settings →
  Location / Geotag), so older clips without it aren't on the map.

## Free up space

**Free up space** (the card on the Videos screen, the Library list, or **Free up** in the viewer) does this:
1. It re-checks every video against YouTube: processed, and the same length.
2. Only those that pass are offered.
3. Android shows its own **"Delete N videos?"** prompt. Nothing is deleted without it.

Afterwards the videos stay in your gallery and play from YouTube.

## Dates

Each video is dated by when it was really shot, from (in order):
1. Footage Vault's own saved details
2. The time in the file name (`VID_20261017_175541984`, `PXL_…`, `NC_…`, DJI / `dji_mimo_…`, `IMG_…`, screen recordings)
3. YouTube's recording time
4. A date-only name such as WhatsApp's `VID-20261017-WA0012`, placed at midday
5. The upload date, as a last resort

### Change date

Clips that arrive later (say, trip videos sent on WhatsApp on the 19th from a trip on the 17th) can be moved to the
right day:
- Long-press to select the videos, tap **Change date** (calendar icon) and pick the day. Or open a video, tap
  **Info**, then the calendar icon next to its date.
- **Keep their times** keeps each video's own time of day, so they stay in order. **Set a time…** gives them all one
  time (a second apart, in their current order).
- The new date is saved on YouTube (in the video's details and its recording date), so it shows on every phone and
  in the PC app. Automatic date fixing never changes a date you set; Info shows it as *set by you*.

## Settings

| Setting | |
|---|---|
| YouTube | Sign in / out |
| Theme | Same as phone, Light, Dark, **Pure black** (OLED) |
| Backup | Only on Wi-Fi, Only while charging, Pause backup, Back up older videos too, Back up now |
| Privacy of new uploads | Private / Unlisted |
| Folders to back up | Any gallery folder with videos (Camera, DJI, Screen recordings, …) |
| App version | Check for updates / Update |

## Troubleshooting

| Problem | Fix |
|---|---|
| Sign-in fails straight away | The Android key is missing or has the wrong package / SHA-1 (Install, step 1). |
| "Access blocked" at sign-in | Your Gmail isn't a **Test user** in the Google project. |
| "Backup paused, sign in again" notification | Testing-mode sign-in expired (every 7 days). Open the app and sign in, or publish the Google project. |
| Nothing uploads | Check the pill: *waiting* means no Wi-Fi (or not charging, if that's on). Also check **Folders to back up**. |
| YouTube video shows a black screen or won't play | Private videos only play in the YouTube app. Make it unlisted in YouTube Studio, then pull to refresh. |
| A video is on the wrong day | It has no time in its name or details. It's placed by the best date available (see Dates). |
| Same clip uploaded twice | You're backing up the same folder from two places (e.g. the PC app's Syncthing and this app). Use one. Clean up in **Library → Duplicates**. |
