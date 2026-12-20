# Grouped updates and yokai branding

Approved by the user on 2026-12-20. Branch `feature/updates-and-branding`, cut from the commit that renames the app, so
it doesn't wait for sync.

## Why

A manga that gets several chapters at once fills the Updates tab. TachiyomiJ2K folds them into one row. The fork also
needs a face of its own: a three-eyed yokai, one eye per S (sync, share, social).

## Updates

- Chapters of one manga fetched on the same day share one row, collapsed by default. A lone chapter doesn't change.
- The row shows the next chapter to read: the oldest unread, or the newest when all are read. It adds "4 more" and an
  arrow that expands and collapses.
- Expanded, every chapter is listed from newest to oldest, the cover and title staying on the first row. The user asked
  for this order after trying the opposite one.
- Opening and downloading from the row act on the chapter it shows.
- Select all takes collapsed chapters too. Long-press ranges take only what is on screen.
- What is expanded is forgotten when the app closes. No "always expanded" setting.

## Branding

- G1 (sparkling eyes) is the launcher icon; its silhouette is the themed icon, the notification icon and the header of
  the More tab.
- G2 (laughing) is the splash, on night blue `#10223A` in both themes, with "sync · share · social" underneath. Android
  only takes one centred image, so the text is drawn in it: never translated, no added launch time.
- G3 (absorbed in its book) replaces the random text faces of every empty screen.

## Approaches

- Grouping in the view model's items (picked): the order on screen is the order selection works with, and SQL doesn't
  change. Grouping in SQL can't keep per-chapter state such as downloads. Grouping only in the UI would make ranges
  select other chapters than those between the two rows.
- Splash text in the image (picked). `windowSplashScreenBrandingImage` needs Android 12 and sits at the bottom of the
  screen; a second Compose splash slows the launch down.

## Tasks

1. `UpdatesGroups.kt`: `UpdatesGroupKey(mangaId, date)`, `List<UpdatesItem>.sortedByGroup()`, with `UpdatesGroupsTest`.
   `State.expandedGroups` and `State.getUiModel()` hide what is collapsed; `UpdatesViewModel.toggleGroup(key)`.
   Row, arrow and `updates_more_chapters` string.
2. Launcher, debug, themed and notification icons.
3. Splash image, colour.
4. `EmptyScreen` image.
5. `./gradlew check`, then try everything on an emulator, in light and dark.

## Check in particular

- Two updates of one manga on one day, with another manga in between, still make one group.
- The same manga on two days makes two groups.
- Reading the shown chapter moves the row on to the next one.
- A filter that leaves one chapter of a group shows a plain row.
- A range across a collapsed group leaves its hidden chapters alone.
